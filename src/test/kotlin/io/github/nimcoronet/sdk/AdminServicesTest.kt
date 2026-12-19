package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AdminServicesTest {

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

    private fun enqueue(code: Int = 200, body: String? = null) {
        val response = MockResponse().setResponseCode(code)
        if (body != null) response.setBody(body) else if (code != 204) response.setBody("{}")
        server.enqueue(response)
    }

    private fun parseSent(req: RecordedRequest): JsonObject =
        defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject

    // ------------------------------------------------------------------
    // CollectionService

    @Test
    fun `collection getList builds query and decodes ResultList`() = runBlocking {
        enqueue(
            body = """{"page":2,"perPage":10,"totalItems":3,"totalPages":1,"items":[
                {"id":"c1","name":"posts","type":"base","system":false,"fields":[{"name":"title"}],"indexes":[]},
                {"id":"c2","name":"users","type":"auth","system":true}
            ]}""",
        )
        val result = client.collections.getList(
            2,
            10,
            ListOptions(
                filter = "type = 'base'",
                sort = "-created",
                fields = "id,name,type",
                skipTotal = true,
                query = mapOf("extra" to "yes"),
                headers = mapOf("X-Test" to "1"),
            ),
        )
        assertEquals(2, result.page)
        assertEquals(10, result.perPage)
        assertEquals(3, result.totalItems)
        assertEquals(1, result.totalPages)
        assertEquals(listOf("posts", "users"), result.items.map { it.name })
        assertEquals("base", result.items[0].type)
        assertFalse(result.items[0].system)
        assertEquals(1, result.items[0].fields.size)
        assertTrue(result.items[1].system)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/collections", req.requestUrl!!.encodedPath)
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("10", req.requestUrl!!.queryParameter("perPage"))
        assertEquals("type = 'base'", req.requestUrl!!.queryParameter("filter"))
        assertEquals("-created", req.requestUrl!!.queryParameter("sort"))
        assertEquals("id,name,type", req.requestUrl!!.queryParameter("fields"))
        assertEquals("1", req.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("yes", req.requestUrl!!.queryParameter("extra"))
        assertEquals("1", req.getHeader("X-Test"))
    }

    @Test
    fun `collection getFullList paginates with skipTotal`() = runBlocking {
        enqueue(body = """{"page":1,"perPage":2,"items":[{"id":"a","name":"a"},{"id":"b","name":"b"}]}""")
        enqueue(body = """{"page":2,"perPage":2,"items":[{"id":"c","name":"c"}]}""")
        val items = client.collections.getFullList(batch = 2, options = ListOptions(filter = "system=false"))
        assertEquals(listOf("a", "b", "c"), items.map { it.name })
        val first = server.takeRequest()
        val second = server.takeRequest()
        assertEquals("/api/collections", first.requestUrl!!.encodedPath)
        assertEquals("1", first.requestUrl!!.queryParameter("page"))
        assertEquals("2", first.requestUrl!!.queryParameter("perPage"))
        assertEquals("1", first.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("system=false", first.requestUrl!!.queryParameter("filter"))
        assertEquals("2", second.requestUrl!!.queryParameter("page"))
    }

    @Test
    fun `collection getOne encodes id and rejects empty id`() = runBlocking {
        val error = assertThrows<ClientException> {
            client.collections.getOne("")
        }
        assertEquals(404, error.status)
        assertEquals("Missing required record id.", error.message)
        assertEquals(0, server.requestCount)

        enqueue(body = """{"id":"pbc_1","name":"posts","type":"base","listRule":"","viewRule":null}""")
        val collection = client.collections.getOne(
            "a b",
            RecordOptions(fields = "id,name", query = mapOf("q" to "1")),
        )
        assertEquals("pbc_1", collection.id)
        assertEquals("posts", collection.name)
        assertEquals("", collection.listRule)
        assertNull(collection.viewRule)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/collections/a%20b", req.requestUrl!!.encodedPath)
        assertEquals("id,name", req.requestUrl!!.queryParameter("fields"))
        assertEquals("1", req.requestUrl!!.queryParameter("q"))
    }

    @Test
    fun `collection create and update send JSON body`() = runBlocking {
        enqueue(body = """{"id":"c1","name":"notes","type":"base"}""")
        val created = client.collections.create(
            body = mapOf("name" to "notes", "type" to "base", "fields" to listOf(mapOf("name" to "title", "type" to "text"))),
            options = RecordOptions(fields = "id,name,type", query = mapOf("x" to "y")),
        )
        assertEquals("c1", created.id)
        val createReq = server.takeRequest()
        assertEquals("POST", createReq.method)
        assertEquals("/api/collections", createReq.requestUrl!!.encodedPath)
        assertEquals("id,name,type", createReq.requestUrl!!.queryParameter("fields"))
        assertEquals("y", createReq.requestUrl!!.queryParameter("x"))
        val createBody = parseSent(createReq)
        assertEquals("notes", createBody["name"]!!.jsonPrimitive.content)
        assertEquals("text", (createBody["fields"] as JsonArray)[0].jsonObject["type"]!!.jsonPrimitive.content)

        enqueue(body = """{"id":"c1","name":"notes","type":"base","listRule":""}""")
        val updated = client.collections.update(
            "c1",
            mapOf("listRule" to ""),
            RecordOptions(headers = mapOf("X-Update" to "1")),
        )
        assertEquals("", updated.listRule)
        val updateReq = server.takeRequest()
        assertEquals("PATCH", updateReq.method)
        assertEquals("/api/collections/c1", updateReq.requestUrl!!.encodedPath)
        assertEquals("1", updateReq.getHeader("X-Update"))
        assertEquals("", parseSent(updateReq)["listRule"]!!.jsonPrimitive.content)
    }

    @Test
    fun `collection delete truncate import and scaffolds`() = runBlocking {
        enqueue(code = 204)
        assertTrue(client.collections.delete("c1"))
        enqueue(code = 204)
        assertTrue(client.collections.truncate("posts"))
        enqueue(code = 204)
        val imported = client.collections.`import`(
            collections = listOf(
                CollectionModel(JsonObject(mapOf("name" to JsonPrimitive("imported"), "type" to JsonPrimitive("base")))),
                mapOf("name" to "imported_map", "type" to "base"),
            ),
            deleteMissing = true,
        )
        assertTrue(imported)
        enqueue(
            body = """{
                "base":{"id":"","name":"","type":"base","fields":[]},
                "auth":{"id":"","name":"","type":"auth","fields":[]},
                "view":{"id":"","name":"","type":"view","fields":[]}
            }""",
        )
        val scaffolds = client.collections.getScaffolds()
        assertEquals(setOf("base", "auth", "view"), scaffolds.keys)
        assertEquals("auth", scaffolds["auth"]!!.type)

        val deleteReq = server.takeRequest()
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/collections/c1", deleteReq.requestUrl!!.encodedPath)
        val truncateReq = server.takeRequest()
        assertEquals("DELETE", truncateReq.method)
        assertEquals("/api/collections/posts/truncate", truncateReq.requestUrl!!.encodedPath)
        val importReq = server.takeRequest()
        assertEquals("PUT", importReq.method)
        assertEquals("/api/collections/import", importReq.requestUrl!!.encodedPath)
        val importBody = parseSent(importReq)
        val collections = importBody["collections"] as JsonArray
        assertEquals(2, collections.size)
        assertEquals("imported", collections[0].jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("imported_map", collections[1].jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("true", importBody["deleteMissing"]!!.jsonPrimitive.content)
        val scaffoldReq = server.takeRequest()
        assertEquals("GET", scaffoldReq.method)
        assertEquals("/api/collections/meta/scaffolds", scaffoldReq.requestUrl!!.encodedPath)
    }

    // ------------------------------------------------------------------
    // SettingsService

    @Test
    fun `settings getAll update and testS3`() = runBlocking {
        val token = futureJwt(type = "auth")
        client.authStore.save(token, null)
        enqueue(body = """{"meta":{"appName":"Acme"},"batch":{"enabled":false}}""")
        val all = client.settings.getAll(RecordOptions(fields = "meta,batch", query = mapOf("x" to "1")))
        assertEquals("Acme", all["meta"]!!.jsonObject["appName"]!!.jsonPrimitive.content)
        val getReq = server.takeRequest()
        assertEquals("GET", getReq.method)
        assertEquals("/api/settings", getReq.requestUrl!!.encodedPath)
        assertEquals("meta,batch", getReq.requestUrl!!.queryParameter("fields"))
        assertEquals("1", getReq.requestUrl!!.queryParameter("x"))
        assertEquals(token, getReq.getHeader("Authorization"))

        enqueue(body = """{"meta":{"appName":"Renamed"}}""")
        val updated = client.settings.update(
            body = mapOf("meta" to mapOf("appName" to "Renamed")),
            options = RecordOptions(headers = mapOf("X-Test" to "1")),
        )
        assertEquals("Renamed", updated["meta"]!!.jsonObject["appName"]!!.jsonPrimitive.content)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/settings", patchReq.requestUrl!!.encodedPath)
        assertEquals("1", patchReq.getHeader("X-Test"))
        assertEquals("Renamed", parseSent(patchReq)["meta"]!!.jsonObject["appName"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(client.settings.testS3())
        val s3Req = server.takeRequest()
        assertEquals("POST", s3Req.method)
        assertEquals("/api/settings/test/s3", s3Req.requestUrl!!.encodedPath)
        assertEquals("storage", parseSent(s3Req)["filesystem"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(client.settings.testS3("backups", RecordOptions(query = mapOf("q" to "2"))))
        val s3BackupsReq = server.takeRequest()
        assertEquals("backups", parseSent(s3BackupsReq)["filesystem"]!!.jsonPrimitive.content)
        assertEquals("2", s3BackupsReq.requestUrl!!.queryParameter("q"))
    }

    @Test
    fun `settings testEmail and apple client secret`() = runBlocking {
        enqueue(code = 204)
        assertTrue(
            client.settings.testEmail(
                "users",
                "test@example.com",
                "verification",
                RecordOptions(query = mapOf("x" to "1")),
            ),
        )
        val emailReq = server.takeRequest()
        assertEquals("POST", emailReq.method)
        assertEquals("/api/settings/test/email", emailReq.requestUrl!!.encodedPath)
        assertEquals("1", emailReq.requestUrl!!.queryParameter("x"))
        val emailBody = parseSent(emailReq)
        assertEquals("users", emailBody["collection"]!!.jsonPrimitive.content)
        assertEquals("test@example.com", emailBody["email"]!!.jsonPrimitive.content)
        assertEquals("verification", emailBody["template"]!!.jsonPrimitive.content)

        enqueue(body = """{"secret":"generated.jwt.value"}""")
        val secret = client.settings.generateAppleClientSecret(
            clientId = "com.example.web",
            teamId = "1234567890",
            keyId = "1234567891",
            privateKey = "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----",
            duration = 3600,
        )
        assertEquals("generated.jwt.value", secret.secret)
        val appleReq = server.takeRequest()
        assertEquals("POST", appleReq.method)
        assertEquals("/api/settings/apple/generate-client-secret", appleReq.requestUrl!!.encodedPath)
        val appleBody = parseSent(appleReq)
        assertEquals("com.example.web", appleBody["clientId"]!!.jsonPrimitive.content)
        assertEquals("1234567890", appleBody["teamId"]!!.jsonPrimitive.content)
        assertEquals("1234567891", appleBody["keyId"]!!.jsonPrimitive.content)
        assertEquals("3600", appleBody["duration"]!!.jsonPrimitive.content)
    }

    @Test
    fun `settings testS3 error maps to ClientException`() = runBlocking {
        enqueue(
            code = 400,
            body = """{"status":400,"message":"Failed to test the S3 filesystem. Raw error: S3 storage filesystem is not enabled","data":{}}""",
        )
        val error = assertThrows<ClientException> {
            client.settings.testS3("storage")
        }
        assertEquals(400, error.status)
        assertEquals("Failed to test the S3 filesystem. Raw error: S3 storage filesystem is not enabled", error.message)
    }

    // ------------------------------------------------------------------
    // LogService

    @Test
    fun `logs getList decodes ResultList and sends query options`() = runBlocking {
        enqueue(
            body = """{"page":1,"perPage":30,"totalItems":1,"totalPages":1,"items":[{
                "id":"log1","created":"2024-01-02 03:04:05.000Z","level":8,
                "message":"GET /api/health","data":{"status":500}
            }]}""",
        )
        val result = client.logs.getList(
            1,
            30,
            ListOptions(
                filter = "data.status>200",
                sort = "-created",
                fields = "id,message",
                skipTotal = false,
                query = mapOf("extra" to "1"),
                headers = mapOf("X-Log" to "yes"),
            ),
        )
        assertEquals(1, result.totalItems)
        assertEquals("log1", result.items[0].id)
        assertEquals("2024-01-02 03:04:05.000Z", result.items[0].created)
        assertEquals("", result.items[0].updated)
        assertEquals(8, result.items[0].level)
        assertEquals("GET /api/health", result.items[0].message)
        assertEquals("500", result.items[0].data["status"]!!.jsonPrimitive.content)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/logs", req.requestUrl!!.encodedPath)
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
        assertEquals("30", req.requestUrl!!.queryParameter("perPage"))
        assertEquals("data.status>200", req.requestUrl!!.queryParameter("filter"))
        assertEquals("-created", req.requestUrl!!.queryParameter("sort"))
        assertEquals("id,message", req.requestUrl!!.queryParameter("fields"))
        assertEquals("0", req.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("1", req.requestUrl!!.queryParameter("extra"))
        assertEquals("yes", req.getHeader("X-Log"))
    }

    @Test
    fun `logs getOne encodes id and rejects empty id`() = runBlocking {
        val error = assertThrows<ClientException> {
            client.logs.getOne("")
        }
        assertEquals(404, error.status)
        assertEquals("Missing required log id.", error.message)
        assertEquals(0, server.requestCount)

        enqueue(
            body = """{"id":"a b","created":"2024-01-02 03:04:05.000Z","level":0,
                "message":"GET /api/health","data":{"status":200}}""",
        )
        val log = client.logs.getOne("a b", RecordOptions(fields = "id,message"))
        assertEquals("a b", log.id)
        assertEquals(0, log.level)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/logs/a%20b", req.requestUrl!!.encodedPath)
        assertEquals("id,message", req.requestUrl!!.queryParameter("fields"))
    }

    @Test
    fun `logs getStats decodes hourly stats and supports filter`() = runBlocking {
        enqueue(body = """[{"date":"2022-05-01 10:00:00.000Z","total":1},{"date":"2022-05-02 10:00:00.000Z","total":2}]""")
        val stats = client.logs.getStats()
        assertEquals(2, stats.size)
        assertEquals(1, stats[0].total)
        assertEquals("2022-05-01 10:00:00.000Z", stats[0].date)
        assertEquals(2, stats[1].total)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/logs/stats", req.requestUrl!!.encodedPath)

        enqueue(body = """[{"date":"2022-05-03 10:00:00.000Z","total":5}]""")
        val filtered = client.logs.getStats(
            filter = "level>=8",
            options = RecordOptions(query = mapOf("x" to "1"), fields = "date,total"),
        )
        assertEquals(5, filtered.single().total)
        val filteredReq = server.takeRequest()
        assertEquals("level>=8", filteredReq.requestUrl!!.queryParameter("filter"))
        assertEquals("date,total", filteredReq.requestUrl!!.queryParameter("fields"))
        assertEquals("1", filteredReq.requestUrl!!.queryParameter("x"))
    }

    // ------------------------------------------------------------------
    // BackupService

    @Test
    fun `backups getFullList create upload delete restore and download url`() = runBlocking {
        enqueue(
            body = """[{"key":"pb_backup_1.zip","size":123,"modified":"2024-01-02 03:04:05.000Z"}]""",
        )
        val backups = client.backups.getFullList(RecordOptions(query = mapOf("q" to "1")))
        assertEquals(1, backups.size)
        assertEquals("pb_backup_1.zip", backups[0].key)
        assertEquals(123L, backups[0].size)
        assertEquals("2024-01-02 03:04:05.000Z", backups[0].modified)
        val listReq = server.takeRequest()
        assertEquals("GET", listReq.method)
        assertEquals("/api/backups", listReq.requestUrl!!.encodedPath)
        assertEquals("1", listReq.requestUrl!!.queryParameter("q"))

        enqueue(code = 204)
        assertTrue(client.backups.create("my_backup.zip"))
        val createReq = server.takeRequest()
        assertEquals("POST", createReq.method)
        assertEquals("/api/backups", createReq.requestUrl!!.encodedPath)
        assertEquals("my_backup.zip", parseSent(createReq)["name"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(
            client.backups.upload(
                FileUpload("file", "upload.zip", byteArrayOf(1, 2, 3), "application/zip"),
            ),
        )
        val uploadReq = server.takeRequest()
        assertEquals("POST", uploadReq.method)
        assertEquals("/api/backups/upload", uploadReq.requestUrl!!.encodedPath)
        assertTrue(uploadReq.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
        val uploadBody = uploadReq.body.readUtf8()
        assertTrue(uploadBody.contains("name=\"file\"; filename=\"upload.zip\""), uploadBody)

        enqueue(code = 204)
        assertTrue(client.backups.delete("a b.zip"))
        val deleteReq = server.takeRequest()
        assertEquals("DELETE", deleteReq.method)
        assertEquals("/api/backups/a%20b.zip", deleteReq.requestUrl!!.encodedPath)

        enqueue(code = 204)
        assertTrue(client.backups.restore("my backup.zip", RecordOptions(query = mapOf("x" to "1"))))
        val restoreReq = server.takeRequest()
        assertEquals("POST", restoreReq.method)
        assertEquals("/api/backups/my%20backup.zip/restore", restoreReq.requestUrl!!.encodedPath)
        assertEquals("1", restoreReq.requestUrl!!.queryParameter("x"))

        val url = client.backups.getDownloadURL("tok en", "my backup.zip")
        assertEquals(
            "${client.baseUrl}/api/backups/my%20backup.zip?token=tok%20en",
            url,
        )
    }

    // ------------------------------------------------------------------
    // CronService

    @Test
    fun `crons getFullList and run`() = runBlocking {
        enqueue(
            body = """[{"id":"__pbLogsCleanup__","expression":"0 */6 * * *"},{"id":"custom","expression":"* * * * *"}]""",
        )
        val jobs = client.crons.getFullList(RecordOptions(query = mapOf("q" to "1")))
        assertEquals(2, jobs.size)
        assertEquals("__pbLogsCleanup__", jobs[0].id)
        assertEquals("0 */6 * * *", jobs[0].expression)
        assertEquals("custom", jobs[1].id)
        val listReq = server.takeRequest()
        assertEquals("GET", listReq.method)
        assertEquals("/api/crons", listReq.requestUrl!!.encodedPath)
        assertEquals("1", listReq.requestUrl!!.queryParameter("q"))

        enqueue(code = 204)
        assertTrue(client.crons.run("job/id"))
        val runReq = server.takeRequest()
        assertEquals("POST", runReq.method)
        assertEquals("/api/crons/job%2Fid", runReq.requestUrl!!.encodedPath)
    }

    // ------------------------------------------------------------------
    // HealthService

    @Test
    fun `health check decodes payload`() = runBlocking {
        enqueue(
            body = """{"code":200,"message":"API is healthy.","data":{"canBackup":true,"realIP":"127.0.0.1"}}""",
        )
        val health = client.health.check()
        assertEquals(200, health.code)
        assertEquals("API is healthy.", health.message)
        assertEquals("true", health.data["canBackup"]!!.jsonPrimitive.content)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/health", req.requestUrl!!.encodedPath)
    }

    // ------------------------------------------------------------------
    // SqlService

    @Test
    fun `sql run posts query and decodes result`() = runBlocking {
        enqueue(
            body = """{
                "execTime":3,"affectedRows":0,
                "columns":[{"name":"value","type":"TEXT","nullable":true}],
                "rows":[["1",null,2]]
            }""",
        )
        val result = client.sql.run(
            "SELECT 1 AS value",
            RecordOptions(query = mapOf("x" to "1"), headers = mapOf("X-SQL" to "yes")),
        )
        assertEquals(3, result.execTime)
        assertEquals(0, result.affectedRows)
        assertEquals(1, result.columns.size)
        assertEquals(SqlColumn(name = "value", type = "TEXT", nullable = true), result.columns[0])
        assertEquals(listOf(listOf("1", null, "2")), result.rows)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/sql", req.requestUrl!!.encodedPath)
        assertEquals("1", req.requestUrl!!.queryParameter("x"))
        assertEquals("yes", req.getHeader("X-SQL"))
        assertEquals("SELECT 1 AS value", parseSent(req)["query"]!!.jsonPrimitive.content)
    }

    @Test
    fun `sql run decodes write result and maps errors`() = runBlocking {
        enqueue(body = """{"execTime":1,"affectedRows":2,"columns":[],"rows":[]}""")
        val result = client.sql.run("DELETE FROM demo")
        assertEquals(1, result.execTime)
        assertEquals(2, result.affectedRows)
        assertTrue(result.columns.isEmpty())
        assertTrue(result.rows.isEmpty())

        enqueue(
            code = 400,
            body = """{"status":400,"message":"Failed to execute query. Raw error:\nSQL logic error","data":{}}""",
        )
        val error = assertThrows<ClientException> {
            client.sql.run("SELECT * FROM missing")
        }
        assertEquals(400, error.status)
        assertTrue(error.message!!.contains("SQL logic error"))
    }
}
