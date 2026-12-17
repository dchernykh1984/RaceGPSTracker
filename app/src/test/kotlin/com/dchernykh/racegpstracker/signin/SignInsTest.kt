package com.dchernykh.racegpstracker.signin

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
class SignInsTest {
    private val server = MockWebServer()
    private lateinit var db: TrackerDatabase
    private lateinit var settings: Settings
    private lateinit var signIns: SignIns
    private lateinit var site: String

    @Before
    fun setUp() {
        server.start()
        site = server.url("/").toString().trimEnd('/')
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = TrackerDatabase.open(context, name = null)
        settings = Settings(context)
        signIns = SignIns(db, settings, TrackerClient(site) { "ru" }, site)
    }

    @After
    fun tearDown() {
        db.close()
        server.close()
    }

    private fun key(
        entry: Long = 5678,
        key: String = "key-1",
    ) = MockResponse(
        code = 200,
        body =
            JSONObject()
                .put("key", key)
                .put(
                    "event",
                    JSONObject()
                        .put("id", 1234)
                        .put("title", JSONObject().put("ru", "Gonka").put("en", "Race"))
                        .put("first_day", "2026-12-20")
                        .put("ends_at", 1_797_379_200_000)
                        .put("who_sees", "The judges"),
                ).put("rider", JSONObject().put("name", "A").put("bib", "15").put("entry", entry))
                .toString(),
    )

    private fun sent(request: RecordedRequest): JSONObject =
        JSONObject(GZIPInputStream(request.body!!.toByteArray().inputStream()).readBytes().decodeToString())

    private fun link(query: String) = Uri.parse("$site/ru/tracker/open/?$query")

    @Test
    fun theAppsSignInKeepsItsPairAndAsksWithTheChallenge() =
        runBlocking {
            val address = signIns.begin("ru", now = 1)
            val kept = db.signIn().get()!!
            assertEquals("$site/ru/tracker/sign-in/", address.toString().substringBefore("?"))
            assertEquals(SignIns.challenge(kept.verifier), address.getQueryParameter("challenge"))
            assertEquals(kept.state, address.getQueryParameter("state"))
            assertEquals(settings.installation, address.getQueryParameter("installation"))
            assertTrue(kept.state.length in 16..128 && kept.state.all { it.isLetterOrDigit() || it in "_-" })
        }

    @Test
    fun theVerifierGoesOnlyWithTheStateKeptAndTheExchangeClearsThePair() =
        runBlocking {
            signIns.begin("ru", 1)
            val kept = db.signIn().get()!!
            server.enqueue(key())
            val opened = signIns.open(link("code=c1&state=${kept.state}"))
            assertTrue(opened is Opened.Ride && opened.agree)
            val body = sent(server.takeRequest())
            assertEquals(kept.verifier, body.getString("verifier"))
            assertEquals(settings.installation, body.getString("installation"))
            assertNull(db.signIn().get())
        }

    @Test
    fun aCodeWithoutTheStateGoesWithoutAVerifier() =
        runBlocking {
            signIns.begin("ru", 1)
            server.enqueue(key())
            server.enqueue(key())
            signIns.open(link("code=c1")) // the event page's button
            signIns.open(link("code=c2&state=someone-elses-word"))
            assertFalse(sent(server.takeRequest()).has("verifier"))
            assertFalse(sent(server.takeRequest()).has("verifier"))
        }

    @Test
    fun aNewKeyForTheSameEntryReplacesTheOldAndLiftsAGoneKey() =
        runBlocking {
            val id = db.rides().insert(ride().copy(blocked = Blocked.KEY_GONE, agreed = true))
            server.enqueue(key(key = "key-2"))
            val opened = signIns.open(link("code=c1")) as Opened.Ride
            val ride = db.rides().get(id)!!
            assertEquals(id, opened.rideId)
            assertFalse(opened.agree) // agreed before, for this entry
            assertEquals("key-2", ride.key)
            assertNull(ride.blocked)
            assertEquals(1_797_379_200_000, ride.endsAt)
            assertEquals("A", ride.riderName) // whose entry the agreement is for
            assertEquals("15", ride.bib)
            assertFalse(ride.endsKnown) // an end counts only once given since a Start (R2)
        }

    @Test
    fun aScreenTurnedWhileTheSiteAnswersKeepsTheKey() =
        runBlocking {
            server.enqueue(key().newBuilder().headersDelay(300, TimeUnit.MILLISECONDS).build())
            val asking = launch(Dispatchers.IO) { signIns.open(link("code=c1")) }
            server.takeRequest() // the code is on the site, spent
            asking.cancel() // the activity's scope ends with the turned screen
            asking.join()
            assertEquals("key-1", db.rides().byEntry(1234, 5678)?.key)
        }

    @Test
    fun aRefusedCodeAndNoAnswerAreToldApart() =
        runBlocking {
            server.enqueue(MockResponse(code = 400, body = """{"detail": "used"}"""))
            assertEquals(Opened.Refused, signIns.open(link("code=c1")))
            server.close()
            assertEquals(Opened.NoAnswer, signIns.open(link("code=c2")))
        }

    @Test
    fun anotherSitesLinkIsNotOurs() =
        runBlocking {
            assertEquals(Opened.NotOurs, signIns.open(Uri.parse("https://example.org/ru/tracker/open/?code=c")))
            assertEquals(Opened.NotOurs, signIns.open(link("nocode=1")))
            val host = Uri.parse(site).authority
            // Not the open path, then not the site's scheme.
            assertEquals(Opened.NotOurs, signIns.open(Uri.parse("$site/ru/accounts/login/?code=c")))
            assertEquals(Opened.NotOurs, signIns.open(Uri.parse("ftp://$host/ru/tracker/open/?code=c")))
            assertEquals(0, server.requestCount) // no code of those went to the site
        }
}
