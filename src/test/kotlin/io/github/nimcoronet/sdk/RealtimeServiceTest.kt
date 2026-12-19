package io.github.nimcoronet.sdk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

class RealtimeServiceTest {
    private lateinit var server: MockWebServer
    private lateinit var client: Coronet

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = Coronet(server.url("/").toString().removeSuffix("/"))
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun sseFrame(id: String, event: String, data: String): String =
        "id:$id\nevent:$event\ndata:$data\n\n"

    private fun pbConnectFrame(clientId: String): String =
        sseFrame(clientId, "PB_CONNECT", """{"clientId":"$clientId"}""")

    private fun closingSse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setBody(body)

    /**
     * A MockWebServer response that writes [body] immediately and then keeps
     * the stream open for [lingerMs] before sending trailing padding.
     */
    private fun lingeringSse(body: String, lingerMs: Long = 2000L): MockResponse {
        val response = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream")
            .setBody(body + " ".repeat(512))
        response.throttleBody(body.length.toLong(), lingerMs, TimeUnit.MILLISECONDS)
        return response
    }

    private fun enqueue204() {
        server.enqueue(MockResponse().setResponseCode(204))
    }

    @Test
    fun `subscribe connects via SSE posts subscriptions with options and dispatches events`() = runBlocking {
        val authToken = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(authToken, null)

        val expectedOptions = """{"query":{"filter":"title = 'a'","fields":"id,title"},"headers":{"X-Role":"admin"}}"""
        val expectedKey = "posts/*?options=" + encodeURIComponent(expectedOptions)
        val eventDeferred = CompletableDeferred<JsonElement>()
        val body = pbConnectFrame("cid123") +
            sseFrame("cid123", expectedKey, """{"action":"create","record":{"id":"r1","title":"hello"}}""")
        server.enqueue(closingSse(body))
        enqueue204()

        val unsubscribe = client.realtime.subscribe(
            "posts/*",
            SendOptions(
                query = mapOf("filter" to "title = 'a'", "fields" to "id,title"),
                headers = mapOf("X-Role" to "admin"),
            ),
        ) { event ->
            eventDeferred.complete(event)
        }

        val getReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", getReq.method)
        assertEquals("/api/realtime", getReq.requestUrl!!.encodedPath)
        assertEquals("text/event-stream", getReq.getHeader("Accept"))

        val postReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", postReq.method)
        assertEquals("/api/realtime", postReq.requestUrl!!.encodedPath)
        assertEquals(authToken, postReq.getHeader("Authorization"))
        val postBody = defaultJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals("cid123", postBody["clientId"]!!.jsonPrimitive.content)
        val subscriptions = postBody["subscriptions"] as JsonArray
        assertEquals(1, subscriptions.size)
        val key = subscriptions[0].jsonPrimitive.content
        assertTrue(key.startsWith("posts/*?options="), key)
        assertEquals(expectedKey, key)
        val decoded = URLDecoder.decode(key.substringAfter("options="), "UTF-8")
        val options = defaultJson.parseToJsonElement(decoded).jsonObject
        val query = options["query"]!!.jsonObject
        assertEquals("title = 'a'", query["filter"]!!.jsonPrimitive.content)
        assertEquals("id,title", query["fields"]!!.jsonPrimitive.content)
        assertEquals("admin", options["headers"]!!.jsonObject["X-Role"]!!.jsonPrimitive.content)

        val event = withTimeout(5000) { eventDeferred.await() }
        val eventObj = event.jsonObject
        assertEquals("create", eventObj["action"]!!.jsonPrimitive.content)
        assertEquals("r1", eventObj["record"]!!.jsonObject["id"]!!.jsonPrimitive.content)

        unsubscribe()
        val deadline = System.currentTimeMillis() + 2000
        while (client.realtime.isConnected && System.currentTimeMillis() < deadline) {
            delay(20)
        }
        assertFalse(client.realtime.isConnected)
    }

    @Test
    fun `subscribe without options uses raw topic and multiple listeners share one subscription`() = runBlocking {
        server.enqueue(lingeringSse(pbConnectFrame("cid1")))
        enqueue204()

        var firstEvents = 0
        val unsubscribe1 = client.realtime.subscribe("posts/*") { firstEvents++ }
        assertTrue(client.realtime.isConnected)
        assertEquals("cid1", client.realtime.clientId)

        var secondEvents = 0
        val unsubscribe2 = client.realtime.subscribe("posts/*") { secondEvents++ }
        assertEquals(2, server.requestCount)

        val getReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", getReq.method)
        assertEquals("/api/realtime", getReq.requestUrl!!.encodedPath)
        val postReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        val postBody = defaultJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals("cid1", postBody["clientId"]!!.jsonPrimitive.content)
        val subscriptions = postBody["subscriptions"] as JsonArray
        assertEquals(listOf("posts/*"), subscriptions.map { it.jsonPrimitive.content })

        // Unsubscribing one listener keeps the other subscription alive.
        unsubscribe1()
        assertTrue(client.realtime.isConnected)
        assertEquals(2, server.requestCount)

        unsubscribe2()
        assertFalse(client.realtime.isConnected)
    }

    @Test
    fun `unsubscribeByPrefix removes matching topics and all unsubscribes disconnect with callback`() = runBlocking {
        server.enqueue(lingeringSse(pbConnectFrame("cid1")))
        enqueue204()
        enqueue204()
        enqueue204()

        val disconnectedWith = ArrayList<List<String>>()
        client.realtime.onDisconnect = { active -> disconnectedWith.add(active) }

        val unsubscribePosts = client.realtime.subscribe("posts/*") {}
        val unsubscribeUsers = client.realtime.subscribe("users/1") {}
        assertTrue(client.realtime.isConnected)

        var getReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", getReq.method)
        var postReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        var postBody = defaultJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals(
            listOf("posts/*"),
            (postBody["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )
        postReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        postBody = defaultJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals(
            listOf("posts/*", "users/1"),
            (postBody["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )

        // Prefix must leave "users/1" alone.
        client.realtime.unsubscribeByPrefix("posts")
        assertTrue(client.realtime.isConnected)
        postReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        postBody = defaultJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals(
            listOf("users/1"),
            (postBody["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )

        // Explicit listener unsubscribe removes the last subscription and disconnects.
        unsubscribePosts()
        unsubscribeUsers()
        assertFalse(client.realtime.isConnected)
        assertTrue(disconnectedWith.isNotEmpty())
        assertEquals(emptyList<String>(), disconnectedWith.last())
    }

    @Test
    fun `reconnect uses backoff resubscribes and reports active subscriptions`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(token, null)

        // First connection: PB_CONNECT then EOF.
        server.enqueue(closingSse(pbConnectFrame("cid1")))
        enqueue204()
        // Reconnect after 200ms: PB_CONNECT for a new client id then EOF.
        server.enqueue(closingSse(pbConnectFrame("cid2")))
        enqueue204()

        val disconnectedWith = ArrayList<List<String>>()
        client.realtime.onDisconnect = { active -> disconnectedWith.add(active) }

        val unsubscribe = client.realtime.subscribe("posts/*") {}

        // Initial GET + POST.
        val get1 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", get1.method)
        val post1 = server.takeRequest(5, TimeUnit.SECONDS)!!
        var body = defaultJson.parseToJsonElement(post1.body.readUtf8()).jsonObject
        assertEquals("cid1", body["clientId"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("posts/*"),
            (body["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )

        // Stream closed -> reconnect GET + resubscribe POST.
        val get2 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", get2.method)
        val post2 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", post2.method)
        assertEquals(token, post2.getHeader("Authorization"))
        body = defaultJson.parseToJsonElement(post2.body.readUtf8()).jsonObject
        assertEquals("cid2", body["clientId"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("posts/*"),
            (body["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )

        assertTrue(disconnectedWith.any { it == listOf("posts/*") }, disconnectedWith.toString())

        unsubscribe()
        delay(300)
        assertFalse(client.realtime.isConnected)
    }

    @Test
    fun `auth token change while connected re-posts subscriptions`() = runBlocking {
        val token1 = futureJwt(id = "u1", collectionId = "users")
        val token2 = futureJwt(id = "u2", collectionId = "users")
        client.authStore.save(token1, null)

        server.enqueue(lingeringSse(pbConnectFrame("cid1")))
        enqueue204()
        enqueue204()

        val unsubscribe = client.realtime.subscribe("posts/*") {}
        assertTrue(client.realtime.isConnected)

        server.takeRequest(5, TimeUnit.SECONDS)!! // GET
        val post1 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals(token1, post1.getHeader("Authorization"))
        val body1 = defaultJson.parseToJsonElement(post1.body.readUtf8()).jsonObject
        assertEquals("cid1", body1["clientId"]!!.jsonPrimitive.content)

        client.authStore.save(token2, null)

        val post2 = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", post2.method)
        assertEquals("/api/realtime", post2.requestUrl!!.encodedPath)
        assertEquals(token2, post2.getHeader("Authorization"))
        val body2 = defaultJson.parseToJsonElement(post2.body.readUtf8()).jsonObject
        assertEquals("cid1", body2["clientId"]!!.jsonPrimitive.content)
        assertEquals(
            listOf("posts/*"),
            (body2["subscriptions"] as JsonArray).map { it.jsonPrimitive.content },
        )

        unsubscribe()
        assertFalse(client.realtime.isConnected)
    }

    @Test
    fun `initial connection failure rejects subscribe`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"message":"boom"}"""))

        val error = assertThrows<ClientException> {
            client.realtime.subscribe("posts/*") {}
        }
        assertFalse(error.message.isNullOrBlank())
        assertFalse(client.realtime.isConnected)
    }
}
