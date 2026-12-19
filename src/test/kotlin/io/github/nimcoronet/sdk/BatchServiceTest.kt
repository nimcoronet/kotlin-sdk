package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BatchServiceTest {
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

    private fun enqueue(code: Int = 200, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    @Test
    fun `send posts requests array and parses results`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(token, null)
        enqueue(
            body = """[
                {"status":200,"body":{"id":"r1","title":"created"}},
                {"status":200,"body":{"id":"r2","title":"updated"}},
                {"status":200,"body":{"id":"r3","title":"upserted"}},
                {"status":204,"body":null}
            ]""",
        )

        val batch = client.createBatch()
        val posts = batch.collection("posts")
        assertSame(posts, batch.collection("posts"))
        posts.create(
            body = mapOf("title" to "created", "count" to 2),
            options = RecordOptions(
                expand = "owner",
                query = mapOf("x" to "a b"),
                headers = mapOf("X-Sub" to "1"),
            ),
        )
        posts.update(
            "r 1",
            body = mapOf("title" to "updated"),
            options = RecordOptions(fields = "id,title"),
        )
        posts.upsert(mapOf("id" to "r3", "title" to "upserted"))
        batch.collection("other").delete("r4", RecordOptions(query = mapOf("q" to "x")))

        val results = batch.send(
            SendOptions(
                query = mapOf("batchQuery" to "yes"),
                headers = mapOf("X-Batch" to "1"),
            ),
        )

        assertEquals(4, results.size)
        assertEquals(200, results[0].status)
        assertEquals("r1", results[0].body.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("created", results[0].body.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(200, results[1].status)
        assertEquals("updated", results[1].body.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(200, results[2].status)
        assertEquals("upserted", results[2].body.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(204, results[3].status)
        assertEquals(JsonNull, results[3].body)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/batch", req.requestUrl!!.encodedPath)
        assertEquals("yes", req.requestUrl!!.queryParameter("batchQuery"))
        assertEquals("1", req.getHeader("X-Batch"))
        assertEquals(token, req.getHeader("Authorization"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))

        val payload = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        val requests = payload["requests"] as JsonArray
        assertEquals(4, requests.size)

        val create = requests[0].jsonObject
        assertEquals("POST", create["method"]!!.jsonPrimitive.content)
        val createUrl = create["url"]!!.jsonPrimitive.content
        assertTrue(createUrl.startsWith("/api/collections/posts/records?"), createUrl)
        assertTrue(createUrl.contains("x=a%20b"), createUrl)
        assertTrue(createUrl.contains("expand=owner"), createUrl)
        assertEquals(
            "1",
            create["headers"]!!.jsonObject["X-Sub"]!!.jsonPrimitive.content,
        )
        val createBody = create["body"]!!.jsonObject
        assertEquals("created", createBody["title"]!!.jsonPrimitive.content)
        assertEquals("2", createBody["count"]!!.jsonPrimitive.content)

        val update = requests[1].jsonObject
        assertEquals("PATCH", update["method"]!!.jsonPrimitive.content)
        assertEquals(
            "/api/collections/posts/records/r%201?fields=id%2Ctitle",
            update["url"]!!.jsonPrimitive.content,
        )
        assertEquals("updated", update["body"]!!.jsonObject["title"]!!.jsonPrimitive.content)

        val upsert = requests[2].jsonObject
        assertEquals("PUT", upsert["method"]!!.jsonPrimitive.content)
        assertEquals("/api/collections/posts/records", upsert["url"]!!.jsonPrimitive.content)
        assertEquals("r3", upsert["body"]!!.jsonObject["id"]!!.jsonPrimitive.content)

        val delete = requests[3].jsonObject
        assertEquals("DELETE", delete["method"]!!.jsonPrimitive.content)
        assertEquals(
            "/api/collections/other/records/r4?q=x",
            delete["url"]!!.jsonPrimitive.content,
        )
        assertTrue(delete["headers"]!!.jsonObject.isEmpty())
        assertTrue(delete["body"]!!.jsonObject.isEmpty())
    }

    @Test
    fun `send uses multipart jsonPayload and per-request file keys when files present`() = runBlocking {
        enqueue(
            body = """[
                {"status":200,"body":{"id":"r1","doc":"hello_abc.txt"}},
                {"status":200,"body":{"id":"r2","doc":"second_def.txt"}}
            ]""",
        )

        val batch = client.createBatch()
        batch.collection("posts").create(
            body = mapOf(
                "title" to "with file",
                "meta" to mapOf("tags" to listOf("a", "b")),
            ),
            files = listOf(FileUpload("doc", "hello.txt", "hello bytes".toByteArray(), "text/plain")),
        )
        batch.collection("posts").create(
            body = mapOf(
                "title" to "embedded file",
                "doc" to FileUpload("doc", "second.txt", "second bytes".toByteArray(), "text/plain"),
            ),
        )

        val results = batch.send()
        assertEquals(2, results.size)
        assertEquals("r1", results[0].body.jsonObject["id"]!!.jsonPrimitive.content)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/batch", req.requestUrl!!.encodedPath)
        val contentType = req.getHeader("Content-Type")!!
        assertTrue(contentType.startsWith("multipart/form-data; boundary="), contentType)
        val raw = req.body.readUtf8()

        assertTrue(raw.contains("name=\"@jsonPayload\""), raw)
        val marker = "name=\"@jsonPayload\""
        val afterHeader = raw.substring(raw.indexOf(marker))
        val contentStart = afterHeader.indexOf("\r\n\r\n") + 4
        val payloadEnd = afterHeader.indexOf("\r\n--", contentStart)
        val payloadJson = defaultJson.parseToJsonElement(afterHeader.substring(contentStart, payloadEnd)).jsonObject
        val requests = payloadJson["requests"] as JsonArray
        assertEquals(2, requests.size)

        val first = requests[0].jsonObject
        val firstBody = first["body"]!!.jsonObject
        assertEquals("with file", firstBody["title"]!!.jsonPrimitive.content)
        assertFalse(firstBody.containsKey("doc"))
        val tags = firstBody["meta"]!!.jsonObject["tags"] as JsonArray
        assertEquals(listOf("a", "b"), tags.map { it.jsonPrimitive.content })

        val second = requests[1].jsonObject
        val secondBody = second["body"]!!.jsonObject
        assertEquals("embedded file", secondBody["title"]!!.jsonPrimitive.content)
        assertFalse(secondBody.containsKey("doc"))

        assertTrue(raw.contains("name=\"requests.0.doc\"; filename=\"hello.txt\""), raw)
        assertTrue(raw.contains("hello bytes"))
        assertTrue(raw.contains("name=\"requests.1.doc\"; filename=\"second.txt\""), raw)
        assertTrue(raw.contains("second bytes"))
    }

    @Test
    fun `send maps batch errors to ClientException`() = runBlocking {
        enqueue(
            code = 400,
            body = """{"status":400,"message":"Batch transaction failed.",
                "data":{"requests":{"0":{"code":"batch_request_failed","message":"Batch request failed."}}}}""",
        )
        val batch = client.createBatch()
        batch.collection("posts").create(mapOf("title" to ""))
        val error = assertThrows<ClientException> {
            batch.send()
        }
        assertEquals(400, error.status)
        assertEquals("Batch transaction failed.", error.message)
        assertTrue(error.data.containsKey("requests"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `send handles empty results and non-object bodies`() = runBlocking {
        enqueue(body = "[]")
        val empty = client.createBatch().send()
        assertTrue(empty.isEmpty())

        enqueue(body = """[{"status":201,"body":[1,2,3]}]""")
        val results = client.createBatch().send()
        assertEquals(1, results.size)
        assertEquals(201, results[0].status)
        assertEquals(3, (results[0].body as JsonArray).size)
        assertNull((results[0].body as? JsonObject))
    }
}
