package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FileServiceTest {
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

    private fun record(
        id: String = "r1",
        collectionId: String = "c1",
        collectionName: String = "posts",
    ): RecordModel = RecordModel(
        buildJsonObject {
            put("id", id)
            put("collectionId", collectionId)
            put("collectionName", collectionName)
        },
    )

    @Test
    fun `getURL builds encoded absolute URL and query parameters`() {
        val rec = record()
        val base = client.baseUrl
        assertEquals(
            "$base/api/files/c1/r1/my%20file.txt",
            client.files.getURL(rec, "my file.txt"),
        )
        assertEquals(
            "$base/api/files/c1/r1/my%20file.txt?thumb=100x100&download=true&token=tok%2B1",
            client.files.getURL(rec, "my file.txt", "100x100", true, "tok+1"),
        )
        assertEquals(
            "$base/api/files/c1/r1/f.txt?thumb=50x50",
            client.files.getURL(rec, "f.txt", "50x50", false, null),
        )
        assertEquals(
            "$base/api/files/c1/r1/f.txt",
            client.files.getUrl(rec, "f.txt", download = false),
        )
    }

    @Test
    fun `getURL falls back to collectionName and returns empty when data missing`() {
        val base = client.baseUrl
        assertEquals(
            "$base/api/files/posts/r1/f.txt",
            client.files.getURL(record(collectionId = ""), "f.txt"),
        )
        assertEquals("", client.files.getURL(record(id = ""), "f.txt"))
        assertEquals("", client.files.getURL(record(), ""))
        assertEquals("", client.files.getURL(record(collectionId = "", collectionName = ""), "f.txt"))
    }

    @Test
    fun `getURL respects path prefix base URLs`() {
        val prefixed = Coronet("https://example.com/t/acme/")
        val url = prefixed.files.getURL(record(), "a b.png", thumb = "10x10")
        assertEquals(
            "https://example.com/t/acme/api/files/c1/r1/a%20b.png?thumb=10x10",
            url,
        )
    }

    @Test
    fun `getToken posts to files token endpoint with auth and options`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(token, null)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"token":"file-token-1"}"""))

        val result = client.files.getToken(
            SendOptions(
                query = mapOf("q" to "a b"),
                headers = mapOf("X-Custom" to "1"),
            ),
        )
        assertEquals("file-token-1", result)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/files/token", req.requestUrl!!.encodedPath)
        assertEquals("a b", req.requestUrl!!.queryParameter("q"))
        assertEquals("1", req.getHeader("X-Custom"))
        assertEquals(token, req.getHeader("Authorization"))
    }

    @Test
    fun `getToken returns empty string when response has no token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        assertEquals("", client.files.getToken())
    }

    @Test
    fun `getToken maps errors to ClientException`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody(
                """{"status":401,"message":"The request requires valid record authorization token.","data":{}}""",
            ),
        )
        val error = assertThrows<ClientException> {
            client.files.getToken()
        }
        assertEquals(401, error.status)
        assertEquals("The request requires valid record authorization token.", error.message)
        assertFalse(error.isAbort)
        assertTrue(error.data.isEmpty())
    }
}
