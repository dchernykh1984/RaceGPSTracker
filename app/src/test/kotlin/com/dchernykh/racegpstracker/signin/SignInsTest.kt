package com.dchernykh.racegpstracker.signin

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dchernykh.racegpstracker.data.Blocked
import com.dchernykh.racegpstracker.data.Ride
import com.dchernykh.racegpstracker.data.Settings
import com.dchernykh.racegpstracker.data.TrackerDatabase
import com.dchernykh.racegpstracker.data.ride
import com.dchernykh.racegpstracker.data.storageFull
import com.dchernykh.racegpstracker.net.TrackerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    private lateinit var accounts: Accounts
    private lateinit var site: String

    @Before
    fun setUp() {
        server.start()
        site = server.url("/").toString().trimEnd('/')
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = TrackerDatabase.open(context, name = null)
        settings = Settings(context)
        signIns = SignIns(db, settings, TrackerClient(site) { "ru" }, site)
        accounts = Accounts(db, settings, TrackerClient(site) { "ru" })
    }

    @After
    fun tearDown() {
        db.close()
        server.close()
    }

    private fun key(
        entry: Long = 5678,
        key: String = "key-1",
        title: String = "Gonka",
    ) = MockResponse(
        code = 200,
        body =
            JSONObject()
                .put("key", key)
                .put(
                    "event",
                    JSONObject()
                        .put("id", 1234)
                        .put("title", JSONObject().put("ru", title).put("en", "Race"))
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
            assertEquals("1", address.getQueryParameter("account")) // to the account, entries or none
            assertTrue(kept.state.length in 16..128 && kept.state.all { it.isLetterOrDigit() || it in "_-" })
        }

    @Test
    fun theSignInsCodeGetsTheAccountsTokenWithTheVerifierAndClearsThePair() =
        runBlocking {
            signIns.begin("ru", 1)
            val kept = db.signIn().get()!!
            server.enqueue(MockResponse(code = 200, body = """{"token": "t-1", "name": "Ivan Petrov"}"""))
            val opened = signIns.open(link("code=c1&state=${kept.state}"))
            assertEquals(Opened.SignedIn("Ivan Petrov"), opened)
            val request = server.takeRequest()
            assertEquals("/api/v1/tracker/accounts", request.url.encodedPath)
            val body = sent(request)
            assertEquals(kept.verifier, body.getString("verifier"))
            assertEquals(settings.installation, body.getString("installation"))
            assertEquals("t-1", settings.account?.token)
            assertNull(db.signIn().get())
        }

    @Test
    fun aRefusedSignInKeepsNoTokenAndNoAnswerIsToldApart() =
        runBlocking {
            signIns.begin("ru", 1)
            server.enqueue(MockResponse(code = 400, body = "{}"))
            assertEquals(Opened.Refused, signIns.open(link("code=c1&state=${db.signIn().get()!!.state}")))
            assertNull(db.signIn().get()) // spent, right or wrong
            signIns.begin("ru", 1)
            server.enqueue(MockResponse(code = 503, body = ""))
            assertEquals(Opened.NoAnswer, signIns.open(link("code=c2&state=${db.signIn().get()!!.state}")))
            assertNull(settings.account)
        }

    private fun listed(
        pick: Long?,
        vararg entries: Long,
        title: String = "Gonka",
        endsAt: Long? = null,
    ) = MockResponse(
        code = 200,
        body =
            JSONObject()
                .put(
                    "entries",
                    org.json.JSONArray(
                        entries.map { entry ->
                            JSONObject()
                                .put(
                                    "event",
                                    JSONObject()
                                        .put(
                                            "id",
                                            1234,
                                        ).put("title", JSONObject().put("ru", title))
                                        .put("first_day", "2026-12-20")
                                        .put("ends_at", endsAt ?: JSONObject.NULL),
                                ).put("rider", JSONObject().put("name", "A").put("bib", "").put("entry", entry))
                        },
                    ),
                ).put("pick", pick ?: JSONObject.NULL)
                .toString(),
    )

    @Test
    fun theEntryTheSitePicksIsTakenByItselfAsARide() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(listed(5678, 5678, 9999))
            server.enqueue(key(entry = 5678))
            val listed = accounts.entries() as Listed.Got
            assertTrue(listed.choices.isEmpty()) // the nearest taken, nothing to choose
            val ride = db.rides().get(listed.picked!!.rideId)!!
            assertEquals(5678, ride.entryId)
            assertEquals("key-1", ride.key)
            val asked = server.takeRequest()
            assertEquals("/api/v1/tracker/entries", asked.url.encodedPath)
            assertEquals("Bearer t-1", asked.headers["Authorization"])
            assertEquals("/api/v1/tracker/entries/5678/key", server.takeRequest().url.encodedPath)
        }

    @Test
    fun aPickedEntryAlreadyOnThisPhoneIsNotTakenAgain() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            db.rides().insert(ride())
            server.enqueue(listed(5678, 5678))
            val listed = accounts.entries() as Listed.Got
            assertNull(listed.picked)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun theCardOfAnEntryOnThisPhoneIsBroughtUpToDate() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            val old =
                ride(endsAt = 1).copy(titles = """{"ru": "Old"}""", firstDay = "2026-12-01", riderName = "B", bib = "7")
            val id = db.rides().insert(old)
            server.enqueue(listed(null, 5678, endsAt = 2)) // put off: its end with its day
            accounts.entries()
            val named = old.copy(titles = """{"ru":"Gonka"}""", firstDay = "2026-12-20", riderName = "A", bib = "")
            assertEquals(named.copy(id = id, endsAt = 2), db.rides().get(id))
            server.enqueue(listed(null, 5678)) // an event with no end the site can say
            accounts.entries()
            assertEquals(named.copy(id = id, endsAt = 2), db.rides().get(id))
        }

    @Test
    fun theStorageFullTheEntriesAreOfferedAndTheCardStaysAsItWas() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            val old = ride()
            val id = db.rides().insert(old)
            db.openHelper.writableDatabase.setMaximumSize(1) // not a page more than it has
            server.enqueue(listed(null, 5678, 9999, title = "Gonka ".repeat(10_000)))
            assertEquals(listOf(9999L), (accounts.entries() as Listed.Got).choices.map { it.entryId })
            assertEquals(old.copy(id = id), db.rides().get(id))
        }

    /** Not "the site did not answer": the rider would look for a connection (review). */
    @Test
    fun theStorageFullAnEntryTakenAndALinkOpenedSaySo() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            db.openHelper.writableDatabase.setMaximumSize(1) // not a page more than it has
            repeat(2) { server.enqueue(key(title = "Gonka ".repeat(10_000))) }
            val taken = runCatching { accounts.take(entry(5678)) }.exceptionOrNull()
            assertTrue("$taken", taken != null && storageFull(taken))
            val opened = runCatching { signIns.open(link("code=c1")) }.exceptionOrNull()
            assertTrue("$opened", opened != null && storageFull(opened))
            assertEquals(emptyList<Ride>(), db.rides().all())
        }

    @Test
    fun withNoPickTheEntriesNotOnThisPhoneAreOffered() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            db.rides().insert(ride())
            server.enqueue(listed(null, 5678, 9999))
            val listed = accounts.entries() as Listed.Got
            assertEquals(listOf(9999L), listed.choices.map { it.entryId })
            assertEquals("A", listed.choices.single().rider)
            assertNull(listed.picked)
        }

    @Test
    fun aTokenTakenBackOnTheSiteSignsTheAppOut() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(MockResponse(code = 401, body = ""))
            assertEquals(Listed.SignedOut, accounts.entries())
            assertNull(settings.account)
            assertEquals(Listed.SignedOut, accounts.entries()) // signed out: nothing asked
            assertEquals(1, server.requestCount)
        }

    @Test
    fun aNewSignInMadeWhileAnOldTokenIsRefusedStays() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-old", "Ivan")
            server.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        // signed in anew while the old token's request was on its way
                        settings.account =
                            com.dchernykh.racegpstracker.data
                                .Account("t-new", "Ivan")
                        return MockResponse(code = 401, body = "")
                    }
                }
            assertEquals(Listed.NoAnswer, accounts.entries())
            assertEquals("t-new", settings.account?.token)
        }

    @Test
    fun anEntryChosenIsTakenAndOneThatMayNotSendIsRefused() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(key(entry = 9999))
            assertTrue(accounts.take(entry(9999)) is Opened.Ride)
            assertEquals("key-1", db.rides().byEntry(1234, 9999)?.key)
            server.enqueue(MockResponse(code = 409, body = "{}"))
            assertEquals(Opened.Refused, accounts.take(entry(7777)))
            assertEquals("t-1", settings.account?.token) // a refusal of one entry signs nobody out
        }

    private fun entry(id: Long) = Entry(id, 1234, """{"ru": "Gonka"}""", "2026-12-20", "A", "")

    @Test
    fun anEntryTakenIsNotTakenAgainWhileItsKeyWorks() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(key(entry = 9999))
            assertTrue(accounts.take(entry(9999)) is Opened.Ride)
            assertEquals(Opened.Here, accounts.take(entry(9999))) // a second tap, a link meanwhile: nothing asked
            assertEquals(1, server.requestCount)
        }

    @Test
    fun aPickedEntryWhoseKeyIsGoneIsTakenAgain() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            db.rides().insert(ride().copy(blocked = Blocked.KEY_GONE))
            server.enqueue(listed(5678, 5678))
            server.enqueue(key(entry = 5678, key = "key-2"))
            val listed = accounts.entries() as Listed.Got
            assertTrue(listed.picked != null)
            assertEquals("key-2", db.rides().byEntry(1234, 5678)?.key)
        }

    @Test
    fun anEntryNotTheMembersIsRefusedAndATokenTakenBackSignsOut() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(MockResponse(code = 404, body = "{}"))
            assertEquals(Opened.Refused, accounts.take(entry(7777)))
            server.enqueue(MockResponse(code = 401, body = ""))
            assertEquals(Opened.SignedOut, accounts.take(entry(7777)))
            assertNull(settings.account)
        }

    @Test
    fun anAnswerOffTheContractIsNoAnswerNotTheAppsEnd() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(MockResponse(code = 200, body = """{"entries": [{"event": {}}], "pick": null}"""))
            assertEquals(Listed.NoAnswer, accounts.entries())
            server.enqueue(MockResponse(code = 200, body = "{}"))
            assertEquals(Opened.NoAnswer, accounts.take(entry(9999)))
            assertEquals("t-1", settings.account?.token)
        }

    @Test
    fun aPickWhoseKeyDidNotComeIsNotNoEntries() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(listed(5678, 5678, 9999))
            server.enqueue(MockResponse(code = 503, body = ""))
            assertEquals(Listed.NoAnswer, accounts.entries()) // said as no answer, not as no entries
            server.enqueue(listed(5678, 5678, 9999))
            server.enqueue(MockResponse(code = 409, body = "{}"))
            assertEquals(listOf(9999L), (accounts.entries() as Listed.Got).choices.map { it.entryId }) // the rest
            server.enqueue(listed(5678, 5678))
            server.enqueue(MockResponse(code = 401, body = ""))
            assertEquals(Listed.SignedOut, accounts.entries())
        }

    @Test
    fun twoKeysAskedAtOnceForOneEntryGoOneAtATime() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.dispatcher =
                object : mockwebserver3.Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        Thread.sleep(300) // a slow link: the second ask comes while the first is on its way
                        return key(entry = 9999)
                    }
                }
            val both =
                listOf(
                    async(Dispatchers.IO) { accounts.take(entry(9999)) },
                    async(Dispatchers.IO) { accounts.take(entry(9999)) },
                ).awaitAll()
            assertEquals(1, server.requestCount)
            assertTrue(both.any { it is Opened.Ride } && both.contains(Opened.Here))
        }

    @Test
    fun tooManyAsksIsLaterNotARefusal() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            server.enqueue(MockResponse(code = 429, body = ""))
            assertEquals(Opened.NoAnswer, accounts.take(entry(9999)))
            server.enqueue(listed(5678, 5678))
            server.enqueue(MockResponse(code = 429, body = ""))
            assertEquals(Listed.NoAnswer, accounts.entries()) // not "no entries": the contract's "later"
        }

    @Test
    fun signingOutTellsTheSiteAndForgetsTheTokenTheRidesStay() =
        runBlocking {
            settings.account =
                com.dchernykh.racegpstracker.data
                    .Account("t-1", "Ivan")
            db.rides().insert(ride())
            server.enqueue(MockResponse(code = 204, body = ""))
            accounts.signOut()
            val request = server.takeRequest()
            assertEquals("DELETE", request.method)
            assertEquals("/api/v1/tracker/accounts/current", request.url.encodedPath)
            assertEquals("Bearer t-1", request.headers["Authorization"])
            assertNull(settings.account)
            assertEquals(1, db.rides().all().size)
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
    fun aLinksAnswerOffTheContractIsNoAnswerNotTheAppsEnd() =
        runBlocking {
            server.enqueue(MockResponse(code = 200, body = "{}"))
            assertEquals(Opened.NoAnswer, signIns.open(link("code=c1")))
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
