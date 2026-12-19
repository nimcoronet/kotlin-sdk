package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Date

class CoreClientTest {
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

    @Test
    fun `buildUrl handles base urls path prefixes and slashes`() {
        assertEquals("http://example.com/api/health", Coronet("http://example.com").buildUrl("/api/health"))
        assertEquals("http://example.com/api/health", Coronet("http://example.com/").buildUrl("/api/health"))
        assertEquals("http://example.com/t/acme/api/health", Coronet("http://example.com/t/acme").buildUrl("/api/health"))
        assertEquals("http://example.com/t/acme/api/health", Coronet("http://example.com/t/acme/").buildUrl("api/health"))
        assertEquals("http://example.com/t/acme/", Coronet("http://example.com/t/acme/").buildUrl(""))
        assertEquals("http://example.com", Coronet("http://example.com").baseURL)
        assertEquals("http://example.com/api/health", Coronet("http://example.com").buildURL("/api/health"))
    }

    @Test
    fun `buildUrl serializes query params`() {
        val url = Coronet("http://example.com/t/acme").buildUrl(
            "/api/items",
            mapOf(
                "page" to 2,
                "q" to "hello world",
                "tag" to listOf("a", "b"),
                "skip" to null,
                "ok" to true,
                "obj" to mapOf("a" to 1),
            ),
        )
        assertEquals(
            "http://example.com/t/acme/api/items?page=2&q=hello%20world&tag=a&tag=b&ok=true&obj=%7B%22a%22%3A1%7D",
            url,
        )
    }

    @Test
    fun `send GET encodes query and default headers`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        val result = client.send(
            "/api/test",
            SendOptions(
                query = mapOf(
                    "q" to "hello world",
                    "tag" to listOf("a", "b"),
                    "skip" to null,
                    "flag" to false,
                    "obj" to mapOf("n" to 1),
                    "date" to Date(0),
                ),
            ),
        )
        assertEquals(true, result.jsonObject["ok"]!!.jsonPrimitive.content.toBoolean())
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/test", request.requestUrl!!.encodedPath)
        assertEquals("hello world", request.requestUrl!!.queryParameter("q"))
        assertEquals(listOf("a", "b"), request.requestUrl!!.queryParameterValues("tag"))
        assertNull(request.requestUrl!!.queryParameter("skip"))
        assertEquals("false", request.requestUrl!!.queryParameter("flag"))
        assertEquals("""{"n":1}""", request.requestUrl!!.queryParameter("obj"))
        assertEquals("1970-01-01 00:00:00.000Z", request.requestUrl!!.queryParameter("date"))
        assertEquals("application/json", request.getHeader("Content-Type"))
        assertEquals("en-US", request.getHeader("Accept-Language"))
        assertNull(request.getHeader("Authorization"))
    }

    @Test
    fun `send uses auth token lang and preserves custom headers`() = runBlocking {
        val token = futureJwt()
        client.authStore.save(token, null)
        client.lang = "de-DE"
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        client.send(
            "/api/test",
            SendOptions(
                headers = mapOf(
                    "x-custom" to "1",
                    "authorization" to "custom-token",
                    "accept-language" to "fr-FR",
                ),
            ),
        )
        val request = server.takeRequest()
        assertEquals("custom-token", request.getHeader("Authorization"))
        assertEquals("fr-FR", request.getHeader("Accept-Language"))
        assertEquals("1", request.getHeader("x-custom"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        client.send("/api/test")
        val second = server.takeRequest()
        assertEquals(token, second.getHeader("Authorization"))
        assertEquals("de-DE", second.getHeader("Accept-Language"))
    }

    @Test
    fun `send serializes JSON body and parses response`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"rec1","count":3}"""))
        val data = client.send(
            "/api/items",
            SendOptions(
                method = "POST",
                body = mapOf(
                    "title" to "hello",
                    "count" to 2,
                    "ok" to true,
                    "tags" to listOf("a", "b"),
                    "nested" to mapOf("x" to null),
                ),
            ),
        )
        assertTrue(data is JsonObject)
        assertEquals("rec1", data.jsonObject["id"]!!.jsonPrimitive.content)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("application/json", request.getHeader("Content-Type"))
        val sent = defaultJson.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("hello", sent["title"]!!.jsonPrimitive.content)
        assertEquals("2", sent["count"]!!.jsonPrimitive.content)
        assertEquals("true", sent["ok"]!!.jsonPrimitive.content)
    }

    @Test
    fun `send handles empty and non-json responses`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val empty = client.send("/api/delete", SendOptions(method = "DELETE"))
        assertEquals(JsonObject(emptyMap()), empty)

        server.enqueue(MockResponse().setResponseCode(200).setBody("plain text"))
        val text = client.send("/api/text")
        assertEquals("plain text", (text as JsonPrimitive).content)
    }

    @Test
    fun `send accepts raw string and byte array bodies`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        client.send(
            "/api/raw",
            SendOptions(
                method = "POST",
                body = "raw-body",
                headers = mapOf("Content-Type" to "text/plain"),
            ),
        )
        val r1 = server.takeRequest()
        assertEquals("raw-body", r1.body.readUtf8())
        assertEquals("text/plain", r1.getHeader("Content-Type"))

        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        client.send(
            "/api/raw",
            SendOptions(
                method = "PUT",
                body = byteArrayOf(1, 2, 3),
                headers = mapOf("Content-Type" to "application/octet-stream"),
            ),
        )
        val r2 = server.takeRequest()
        assertEquals(listOf<Byte>(1, 2, 3), r2.body.readByteArray().toList())
    }

    @Test
    fun `send maps API errors to ClientException`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody(
                """{"code":400,"message":"Validation failed.","data":{"title":{"code":"validation_required","message":"Cannot be blank."}}}""",
            ),
        )
        val error = assertThrows<ClientException> {
            client.send("/api/items", SendOptions(method = "POST", body = mapOf("title" to "")))
        }
        assertEquals(400, error.status)
        assertEquals("Validation failed.", error.message)
        assertFalse(error.isAbort)
        assertNull(error.originalError)
        assertTrue(error.url.endsWith("/api/items"))
        assertEquals(
            "validation_required",
            error.data["title"]!!.jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertEquals(400, error.response["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `send maps transport failures to ClientException`() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val error = assertThrows<ClientException> {
            client.send("/api/items")
        }
        assertEquals(0, error.status)
        assertNotNull(error.originalError)
    }

    @Test
    fun `beforeSend and afterSend hooks run`() = runBlocking {
        var beforeCalled = false
        client.beforeSend = { url, options ->
            beforeCalled = true
            BeforeSendResult(
                url = url + "?fromHook=1",
                options = options.copy(
                    method = "POST",
                    headers = options.headers + ("X-Hook" to "yes"),
                    query = mapOf("q" to "hook"),
                ),
            )
        }
        client.afterSend = { _, status, data, _ ->
            assertEquals(200, status)
            defaultJson.parseToJsonElement(
                """{"wrapped":${defaultJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), data)}}""",
            )
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"a":1}"""))
        val data = client.send("/api/hook", SendOptions(method = "GET"))
        assertTrue(beforeCalled)
        assertEquals(1, data.jsonObject["wrapped"]!!.jsonObject["a"]!!.jsonPrimitive.content.toInt())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("yes", request.getHeader("X-Hook"))
        assertEquals("1", request.requestUrl!!.queryParameter("fromHook"))
        assertEquals("hook", request.requestUrl!!.queryParameter("q"))
        assertEquals("", request.body.readUtf8())
    }

    @Test
    fun `collection services are cached and per path prefix`() = runBlocking {
        val prefixed = Coronet("${server.url("/")}t/acme")
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[],"page":1,"perPage":30,"totalItems":0,"totalPages":0}"""))
        prefixed.collection("posts").getList()
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/t/acme/api/collections/posts/records?"))
        assertTrue(prefixed.collection("posts") === prefixed.collection("posts"))
    }
}
