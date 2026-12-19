package io.github.nimcoronet.sdk

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("integration")
class RealtimeFilesBatchIntegrationTest {

    private val adminEmail = System.getenv("CORONET_ADMIN_EMAIL")?.takeIf { it.isNotBlank() } ?: "admin@example.com"
    private val adminPassword = System.getenv("CORONET_ADMIN_PASSWORD")?.takeIf { it.isNotBlank() } ?: "1234567890"

    @Test
    fun `files realtime and batch work against Coronet`() {
        val url = System.getenv("CORONET_URL")
        assumeTrue(!url.isNullOrBlank(), "CORONET_URL is not set")
        runBlocking { runScenario(url!!) }
    }

    @Test
    fun `files realtime and batch work against PocketBase`() {
        val url = System.getenv("POCKETBASE_URL")
        assumeTrue(!url.isNullOrBlank(), "POCKETBASE_URL is not set")
        runBlocking { runScenario(url!!) }
    }

    private suspend fun loginSuperuser(url: String): Coronet {
        val client = Coronet(url)
        val auth = client.collection("_superusers").authWithPassword(adminEmail, adminPassword)
        assertTrue(auth.token.isNotEmpty(), "superuser token should not be empty")
        assertTrue(client.authStore.isSuperuser)
        return client
    }

    private suspend fun runScenario(baseUrl: String) {
        val admin = loginSuperuser(baseUrl)
        val suffix = System.nanoTime().toString().takeLast(8)
        val collectionName = "sdk_it_rt_files_batch_$suffix"

        try {
            val body = mapOf(
                "name" to collectionName,
                "type" to "base",
                "listRule" to "",
                "viewRule" to "@request.auth.id != ''",
                "createRule" to "",
                "updateRule" to "",
                "deleteRule" to "",
                "fields" to listOf(
                    mapOf("name" to "title", "type" to "text", "required" to true),
                    mapOf("name" to "count", "type" to "number"),
                    mapOf(
                        "name" to "doc",
                        "type" to "file",
                        "maxSelect" to 1,
                        "maxSize" to 100000,
                    ),
                    mapOf(
                        "name" to "secret",
                        "type" to "file",
                        "maxSelect" to 1,
                        "maxSize" to 100000,
                        "protected" to true,
                    ),
                ),
            )
            val response = admin.send(
                "/api/collections",
                SendOptions(method = "POST", body = body),
            )
            assertTrue(response is JsonObject, "collection create should return an object")
            val obj = response as JsonObject
            assertEquals(collectionName, obj["name"]!!.jsonPrimitive.content)

            val service = admin.collection(collectionName)

            runFilesScenario(admin, service)
            runBatchScenario(admin, service, collectionName)
            runRealtimeScenario(admin, service)
        } finally {
            try {
                admin.send("/api/collections/$collectionName", SendOptions(method = "DELETE"))
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }
    }

    private suspend fun runFilesScenario(admin: Coronet, service: RecordService) {
        val record = service.create(
            body = mapOf("title" to "files record", "count" to 1),
            files = listOf(
                FileUpload("doc", "hello.txt", "hello file".toByteArray(), "text/plain"),
                FileUpload("secret", "secret.txt", "top secret".toByteArray(), "text/plain"),
            ),
        )
        val docFilename = record.getString("doc")
        val secretFilename = record.getString("secret")
        assertTrue(docFilename.isNotEmpty() && docFilename.endsWith(".txt"), docFilename)
        assertTrue(secretFilename.isNotEmpty() && secretFilename.endsWith(".txt"), secretFilename)

        val publicUrl = admin.files.getURL(record, docFilename)
        assertTrue(publicUrl.startsWith(admin.baseUrl), publicUrl)
        assertEquals("hello file", fetchText(admin, publicUrl))

        val thumbUrl = admin.files.getURL(record, docFilename, thumb = "100x100", download = true)
        assertTrue(thumbUrl.contains("thumb=100x100"), thumbUrl)
        assertTrue(thumbUrl.contains("download=true"), thumbUrl)

        val fileToken = admin.files.getToken()
        assertTrue(fileToken.isNotEmpty(), "file token should not be empty")
        val protectedUrl = admin.files.getURL(record, secretFilename, token = fileToken)
        assertTrue(protectedUrl.contains("token="), protectedUrl)
        assertEquals("top secret", fetchText(admin, protectedUrl))

        try {
            fetchText(admin, admin.files.getURL(record, secretFilename))
            fail("protected file without token should fail")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("404"), e.message)
        }
    }

    private fun fetchText(client: Coronet, url: String): String {
        val response = client.httpClient.newCall(Request.Builder().url(url).build()).execute()
        response.use {
            if (it.code != 200) {
                throw IllegalStateException("Unexpected HTTP ${it.code} for $url")
            }
            return it.body?.string() ?: ""
        }
    }

    private suspend fun runBatchScenario(admin: Coronet, service: RecordService, collectionName: String) {
        admin.send(
            "/api/settings",
            SendOptions(
                method = "PATCH",
                body = mapOf("batch" to mapOf("enabled" to true)),
            ),
        )

        val toUpdate = service.create(mapOf("title" to "before batch", "count" to 1))
        val toUpsert = service.create(mapOf("title" to "upsert before", "count" to 2))
        val toDelete = service.create(mapOf("title" to "delete me", "count" to 3))

        val batch = admin.createBatch()
        batch.collection(collectionName).create(mapOf("title" to "batch created", "count" to 10))
        batch.collection(collectionName).create(
            body = mapOf("title" to "batch file", "count" to 11),
            files = listOf(FileUpload("doc", "batch.txt", "batch bytes".toByteArray(), "text/plain")),
        )
        batch.collection(collectionName).update(toUpdate.id, mapOf("title" to "batch updated", "count" to 7))
        batch.collection(collectionName).upsert(mapOf("id" to toUpsert.id, "title" to "batch upserted", "count" to 8))
        batch.collection(collectionName).delete(toDelete.id)

        val results = batch.send()
        assertEquals(5, results.size)
        assertEquals(200, results[0].status)
        val createdBody = results[0].body as JsonObject
        assertEquals("batch created", createdBody["title"]!!.jsonPrimitive.content)
        val createdId = createdBody["id"]!!.jsonPrimitive.content
        assertTrue(createdId.isNotEmpty())

        assertEquals(200, results[1].status)
        val fileBody = results[1].body as JsonObject
        assertEquals("batch file", fileBody["title"]!!.jsonPrimitive.content)
        val batchFileDoc = fileBody["doc"]!!.jsonPrimitive.content
        assertTrue(batchFileDoc.endsWith(".txt") && batchFileDoc.contains("batch"), batchFileDoc)

        assertEquals(200, results[2].status)
        val updatedBody = results[2].body as JsonObject
        assertEquals(toUpdate.id, updatedBody["id"]!!.jsonPrimitive.content)
        assertEquals("batch updated", updatedBody["title"]!!.jsonPrimitive.content)
        assertEquals("7", updatedBody["count"]!!.jsonPrimitive.content)

        assertEquals(200, results[3].status)
        val upsertedBody = results[3].body as JsonObject
        assertEquals(toUpsert.id, upsertedBody["id"]!!.jsonPrimitive.content)
        assertEquals("batch upserted", upsertedBody["title"]!!.jsonPrimitive.content)

        assertEquals(204, results[4].status)
        assertEquals(JsonNull, results[4].body)

        // Verify persisted state.
        val fetchedCreated = service.getOne(createdId)
        assertEquals("batch created", fetchedCreated.getString("title"))
        assertEquals(10, fetchedCreated.getInt("count"))
        val fetchedUpdated = service.getOne(toUpdate.id)
        assertEquals("batch updated", fetchedUpdated.getString("title"))
        assertEquals(7, fetchedUpdated.getInt("count"))
        val fetchedUpserted = service.getOne(toUpsert.id)
        assertEquals("batch upserted", fetchedUpserted.getString("title"))
        assertEquals(8, fetchedUpserted.getInt("count"))
        try {
            service.getOne(toDelete.id)
            fail("batch delete should have removed the record")
        } catch (e: ClientException) {
            assertEquals(404, e.status)
        }

        // Failed sub-request rolls back the whole transaction.
        val failingBatch = admin.createBatch()
        failingBatch.collection(collectionName).create(mapOf("title" to "will rollback", "count" to 99))
        failingBatch.collection(collectionName).create(mapOf("count" to 100))
        try {
            failingBatch.send()
            fail("expected batch error")
        } catch (e: ClientException) {
            assertEquals(400, e.status)
            assertEquals("Batch transaction failed.", e.message)
        }
        val afterRollback = service.getFullList(
            batch = 100,
            options = ListOptions(filter = admin.filter("title = {:t}", mapOf("t" to "will rollback"))),
        )
        assertTrue(afterRollback.isEmpty(), "rolled back batch create should not exist")
    }

    private suspend fun runRealtimeScenario(admin: Coronet, service: RecordService) {
        val events = Channel<RecordSubscriptionEvent>(Channel.UNLIMITED)
        val disconnected = Channel<List<String>>(Channel.UNLIMITED)
        admin.realtime.onDisconnect = { active -> disconnected.trySend(active) }

        val unsubscribe = service.subscribe("*") { event ->
            events.trySend(event)
        }
        try {
            assertTrue(admin.realtime.isConnected, "realtime should be connected after subscribe")
            assertTrue(admin.realtime.clientId.isNotEmpty(), "realtime clientId should be set")

            val created = service.create(mapOf("title" to "realtime create", "count" to 1))
            val createEvent = withTimeout(10_000) {
                awaitEvent(events) { it.action == "create" && it.record.id == created.id }
            }
            assertEquals("realtime create", createEvent.record.getString("title"))

            service.update(created.id, mapOf("title" to "realtime update", "count" to 2))
            val updateEvent = withTimeout(10_000) {
                awaitEvent(events) { it.action == "update" && it.record.id == created.id }
            }
            assertEquals("realtime update", updateEvent.record.getString("title"))

            service.delete(created.id)
            withTimeout(10_000) {
                awaitEvent(events) { it.action == "delete" && it.record.id == created.id }
            }
        } finally {
            unsubscribe()
        }

        val deadline = System.currentTimeMillis() + 5000
        while (admin.realtime.isConnected && System.currentTimeMillis() < deadline) {
            delay(20)
        }
        assertFalse(admin.realtime.isConnected, "realtime should disconnect after unsubscribe")
        val active = withTimeout(2000) { disconnected.receive() }
        assertTrue(active.isEmpty(), "active subscriptions at disconnect should be empty: $active")
    }

    private suspend fun awaitEvent(
        events: Channel<RecordSubscriptionEvent>,
        predicate: (RecordSubscriptionEvent) -> Boolean,
    ): RecordSubscriptionEvent {
        while (true) {
            val event = events.receive()
            if (predicate(event)) return event
        }
    }
}
