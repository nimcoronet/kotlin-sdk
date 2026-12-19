package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.File

class MultipartTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `multipart sends primitives as fields and objects as jsonPayload`() = runBlocking {
        val client = Coronet(server.url("/").toString().removeSuffix("/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"r1"}"""))
        val fileBytes = "hello file".toByteArray()
        val result = client.collection("items").create(
            body = mapOf(
                "title" to "My post",
                "count" to 5,
                "active" to true,
                "owner" to "user1",
                "missing" to null,
                "nested" to mapOf("a" to 1, "b" to "two"),
                "tags" to listOf("x", "y"),
            ),
            files = listOf(
                FileUpload("doc", "hello.txt", fileBytes, "text/plain"),
                FileUpload("other", "second.txt", "second".toByteArray(), "text/plain"),
            ),
        )
        assertEquals("r1", result.id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        val contentType = request.getHeader("Content-Type")!!
        assertTrue(contentType.startsWith("multipart/form-data; boundary="), contentType)
        val boundary = contentType.substringAfter("boundary=")
        val bodyText = request.body.readUtf8()

        assertTrue(bodyText.contains("--$boundary\r\n"))
        assertTrue(bodyText.contains("name=\"title\"") && bodyText.contains("\r\n\r\nMy post\r\n"), bodyText)
        assertTrue(bodyText.contains("name=\"count\"") && bodyText.contains("\r\n\r\n5\r\n"), bodyText)
        assertTrue(bodyText.contains("name=\"active\"") && bodyText.contains("\r\n\r\ntrue\r\n"), bodyText)
        assertTrue(bodyText.contains("name=\"owner\"") && bodyText.contains("\r\n\r\nuser1\r\n"), bodyText)
        assertFalse(bodyText.contains("name=\"nested\""))
        assertFalse(bodyText.contains("name=\"tags\""))
        assertFalse(bodyText.contains("name=\"missing\""))

        // Extract @jsonPayload part
        val payloadMarker = "name=\"@jsonPayload\""
        val markerIndex = bodyText.indexOf(payloadMarker)
        assertTrue(markerIndex >= 0, "expected @jsonPayload part")
        val dataStart = bodyText.indexOf("\r\n\r\n", markerIndex) + 4
        val dataEnd = bodyText.indexOf("\r\n--$boundary", dataStart)
        val jsonPayload = bodyText.substring(dataStart, dataEnd)
        val parsed = parseJsonPayload(jsonPayload)
        assertEquals(mapOf("a" to 1L, "b" to "two"), parsed["nested"])
        assertEquals(listOf("x", "y"), parsed["tags"])
        assertTrue(parsed.containsKey("missing"))
        assertEquals(null, parsed["missing"])

        // File parts
        assertTrue(bodyText.contains("name=\"doc\"; filename=\"hello.txt\""))
        assertTrue(bodyText.contains("Content-Type: text/plain"))
        assertTrue(bodyText.contains("hello file"))
        assertTrue(bodyText.contains("name=\"other\"; filename=\"second.txt\""))
        assertTrue(bodyText.contains("second"))
        assertNotNull(fileBytes)
    }

    @Test
    fun `multipart without non-string values omits jsonPayload`() = runBlocking {
        val client = Coronet(server.url("/").toString().removeSuffix("/"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        client.collection("items").create(
            body = mapOf("title" to "plain"),
            files = listOf(FileUpload("doc", "a.bin", byteArrayOf(1, 2, 3))),
        )
        val bodyText = server.takeRequest().body.readUtf8()
        assertFalse(bodyText.contains("@jsonPayload"))
        assertTrue(bodyText.contains("name=\"title\"") && bodyText.contains("\r\n\r\nplain\r\n"), bodyText)
        assertTrue(bodyText.contains("Content-Type: application/octet-stream"))
    }

    @Test
    fun `file upload supports File and InputStream constructors`() {
        val file = File.createTempFile("coronet-upload", ".txt")
        try {
            file.writeText("from-file")
            val fromFile = FileUpload("doc", file)
            assertEquals(file.name, fromFile.filename)
            assertEquals("from-file", String(fromFile.bytes))
            assertEquals("application/octet-stream", fromFile.contentType)
        } finally {
            file.delete()
        }
        val fromStream = FileUpload(
            "doc",
            "stream.txt",
            ByteArrayInputStream("from-stream".toByteArray()),
            "text/plain",
        )
        assertEquals("stream.txt", fromStream.filename)
        assertEquals("from-stream", String(fromStream.bytes))
        assertEquals("text/plain", fromStream.contentType)
    }
}
