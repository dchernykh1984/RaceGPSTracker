package com.dchernykh.racegpstracker.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.zip.GZIPInputStream

@RunWith(RobolectricTestRunner::class)
class TrackerClientTest {
    private val server = MockWebServer()
    private lateinit var client: TrackerClient

    @Before
    fun setUp() {
        server.start()
        client = TrackerClient(server.url("/").toString()) { "kk" }
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun anExchangeGoesGzippedWithTheKeyAndTheAppsLanguage() {
        server.enqueue(MockResponse(code = 200, body = """{"held": []}"""))
        val reply = client.exchange("k-1", JSONObject().put("v", 1))
        assertEquals(200, reply.status)
        val request = server.takeRequest()
        assertEquals("/api/v1/tracker/exchange", request.url.encodedPath)
        assertEquals("Bearer k-1", request.headers["Authorization"])
        assertEquals("kk", request.headers["Accept-Language"])
        assertEquals("gzip", request.headers["Content-Encoding"])
        val body = GZIPInputStream(request.body!!.toByteArray().inputStream()).readBytes().decodeToString()
        assertEquals(1, JSONObject(body).getInt("v"))
    }

    @Test
    fun aRedirectIsNotFollowedAndARefusalKeepsItsStatusAndBody() {
        server.enqueue(MockResponse(code = 302, headers = okhttp3.Headers.headersOf("Location", "/elsewhere")))
        assertEquals(302, client.state("k-1").status)
        server.enqueue(MockResponse(code = 403, body = """{"detail": "rejected"}"""))
        val refused = client.state("k-1")
        assertEquals(403, refused.status)
        assertEquals("rejected", refused.json()!!.getString("detail"))
        assertEquals(2, server.requestCount) // nothing went to the redirect's address
    }

    @Test
    fun noAnswerIsStatusZero() {
        server.close()
        assertEquals(0, client.exchange("k-1", JSONObject().put("v", 1)).status)
    }
}
