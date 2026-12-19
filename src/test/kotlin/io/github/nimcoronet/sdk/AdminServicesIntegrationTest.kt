package io.github.nimcoronet.sdk

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64

@Tag("integration")
class AdminServicesIntegrationTest {

    private val adminEmail = System.getenv("CORONET_ADMIN_EMAIL")?.takeIf { it.isNotBlank() } ?: "admin@example.com"
    private val adminPassword = System.getenv("CORONET_ADMIN_PASSWORD")?.takeIf { it.isNotBlank() } ?: "1234567890"

    @Test
    fun `admin services work against Coronet`() {
        val url = System.getenv("CORONET_URL")
        assumeTrue(!url.isNullOrBlank(), "CORONET_URL is not set")
        runBlocking { runAdminScenario(url!!) }
    }

    @Test
    fun `admin services work against PocketBase`() {
        val url = System.getenv("POCKETBASE_URL")
        assumeTrue(!url.isNullOrBlank(), "POCKETBASE_URL is not set")
        runBlocking { runAdminScenario(url!!) }
    }

    private suspend fun loginSuperuser(url: String): Coronet {
        val client = Coronet(url)
        val auth = client.collection("_superusers").authWithPassword(adminEmail, adminPassword)
        assertTrue(auth.token.isNotEmpty(), "superuser token should not be empty")
        assertEquals("_superusers", auth.record.collectionName)
        assertTrue(client.authStore.isSuperuser, "authStore should report superuser")
        return client
    }

    private suspend fun runAdminScenario(baseUrl: String) {
        val admin = loginSuperuser(baseUrl)
        val suffix = System.nanoTime().toString().takeLast(8)

        // --------------------------------------------------------------
        // Health (guest + superuser)
        val guest = Coronet(baseUrl)
        val guestHealth = guest.health.check()
        assertEquals(200, guestHealth.code)
        assertTrue(guestHealth.message.isNotEmpty())
        val adminHealth = admin.health.check()
        assertEquals(200, adminHealth.code)
        assertTrue(adminHealth.message.isNotEmpty())

        // --------------------------------------------------------------
        // Collections: scaffolds, list, CRUD, truncate, import
        val scaffolds = admin.collections.getScaffolds()
        assertTrue(scaffolds.containsKey("base"), "scaffolds should contain base")
        assertTrue(scaffolds.containsKey("auth"), "scaffolds should contain auth")
        assertTrue(scaffolds.containsKey("view"), "scaffolds should contain view")
        assertEquals("base", scaffolds["base"]!!.type)

        val collectionPage = admin.collections.getList(1, 100, ListOptions(sort = "name"))
        assertTrue(collectionPage.perPage > 0)
        assertTrue(collectionPage.items.any { it.name == "_superusers" }, "default collections should include _superusers")
        val allCollections = admin.collections.getFullList(batch = 100)
        assertTrue(allCollections.any { it.name == "_superusers" })

        val collectionName = "sdk_it_col_$suffix"
        val importName = "sdk_it_import_$suffix"
        val createdCollection = admin.collections.create(
            body = mapOf(
                "name" to collectionName,
                "type" to "base",
                "fields" to listOf(mapOf("name" to "title", "type" to "text")),
            ),
        )
        try {
            assertEquals(collectionName, createdCollection.name)
            assertEquals("base", createdCollection.type)
            assertTrue(createdCollection.id.isNotEmpty())
            assertEquals(collectionName, admin.collections.getOne(createdCollection.id).name)

            val updatedCollection = admin.collections.update(
                createdCollection.id,
                mapOf("listRule" to ""),
            )
            assertEquals("", updatedCollection.listRule)

            // Exercise truncate via the records service.
            val recordService = admin.collection(collectionName)
            val record = recordService.create(mapOf("title" to "to truncate"))
            assertTrue(record.id.isNotEmpty())
            assertEquals(1, recordService.getList().totalItems)
            assertTrue(admin.collections.truncate(collectionName))
            assertEquals(0, recordService.getList().totalItems)
        } finally {
            try {
                admin.collections.delete(createdCollection.id)
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }
        try {
            val imported = admin.collections.`import`(
                collections = listOf(
                    mapOf(
                        "name" to importName,
                        "type" to "base",
                        "fields" to listOf(mapOf("name" to "title", "type" to "text")),
                    ),
                ),
                deleteMissing = false,
            )
            assertTrue(imported)
            assertEquals(importName, admin.collections.getOne(importName).name)
        } finally {
            try {
                admin.collections.delete(importName)
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }

        // --------------------------------------------------------------
        // Settings: get, partial update, generate Apple client secret, testS3
        val allSettings = admin.settings.getAll()
        val meta = allSettings["meta"] as? JsonObject
        assertNotNull(meta, "settings should contain meta")
        val originalAppName = (meta!!["appName"] as? JsonPrimitive)?.content ?: "Acme"
        val newAppName = "SDK IT $suffix"
        try {
            val updatedSettings = admin.settings.update(mapOf("meta" to mapOf("appName" to newAppName)))
            assertEquals(
                newAppName,
                updatedSettings["meta"]!!.jsonObject["appName"]!!.jsonPrimitive.content,
            )
            assertEquals(
                newAppName,
                admin.settings.getAll()["meta"]!!.jsonObject["appName"]!!.jsonPrimitive.content,
            )
        } finally {
            try {
                admin.settings.update(mapOf("meta" to mapOf("appName" to originalAppName)))
            } catch (_: Throwable) {
                // best-effort restore
            }
        }

        val keyPairGenerator = KeyPairGenerator.getInstance("EC")
        keyPairGenerator.initialize(ECGenParameterSpec("secp256r1"))
        val privateKey = keyPairGenerator.generateKeyPair().private
        val privateKeyPem = "-----BEGIN PRIVATE KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(privateKey.encoded) +
            "\n-----END PRIVATE KEY-----"
        val appleSecret = admin.settings.generateAppleClientSecret(
            clientId = "com.example.sdk",
            teamId = "1234567890",
            keyId = "1234567891",
            privateKey = privateKeyPem,
            duration = 3600,
        )
        assertTrue(appleSecret.secret.isNotEmpty(), "Apple client secret should not be empty")
        assertEquals(3, appleSecret.secret.split('.').size, "Apple client secret should be a JWT")

        try {
            admin.settings.testS3("storage")
            fail("testS3 should fail when S3 is not enabled in fresh settings")
        } catch (e: ClientException) {
            assertEquals(400, e.status)
        }

        // --------------------------------------------------------------
        // Logs: list, getOne, stats
        var logs = admin.logs.getList(1, 10, ListOptions(sort = "-created"))
        val logDeadline = System.currentTimeMillis() + 10_000
        while (logs.items.isEmpty() && System.currentTimeMillis() < logDeadline) {
            delay(250)
            logs = admin.logs.getList(1, 10, ListOptions(sort = "-created"))
        }
        assertTrue(logs.items.isNotEmpty(), "expected request logs to be recorded")
        val firstLog = logs.items.first()
        val fetchedLog = admin.logs.getOne(firstLog.id)
        assertEquals(firstLog.id, fetchedLog.id)
        assertTrue(fetchedLog.message.isNotEmpty())
        val stats = admin.logs.getStats()
        assertTrue(stats.isNotEmpty(), "log stats should not be empty when logs exist")
        assertTrue(stats.sumOf { it.total } >= 1)

        // --------------------------------------------------------------
        // Backups: upload, list, download url, create, delete, missing restore
        val uploadName = "sdk_it_upload_$suffix.zip"
        val backupName = "sdk_it_backup_$suffix.zip"
        val emptyZip = byteArrayOf(0x50, 0x4B, 0x05, 0x06, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        try {
            assertTrue(
                admin.backups.upload(FileUpload("file", uploadName, emptyZip, "application/zip")),
            )
            val afterUpload = admin.backups.getFullList()
            assertTrue(afterUpload.any { it.key == uploadName }, "uploaded backup should be listed")
            val uploaded = afterUpload.first { it.key == uploadName }
            assertTrue(uploaded.size > 0)
            assertTrue(uploaded.modified.isNotEmpty())
            assertTrue(admin.backups.delete(uploadName))
        } finally {
            try {
                admin.backups.delete(uploadName)
            } catch (_: Throwable) {
            }
        }

        try {
            assertTrue(admin.backups.create(backupName))
            val list = admin.backups.getFullList()
            assertTrue(list.any { it.key == backupName }, "created backup should be listed")

            val tokenResponse = admin.send("/api/files/token", SendOptions(method = "POST")) as? JsonObject
            val fileToken = (tokenResponse?.get("token") as? JsonPrimitive)?.content ?: ""
            assertTrue(fileToken.isNotEmpty(), "file token should not be empty")
            val downloadUrl = admin.backups.getDownloadURL(fileToken, backupName)
            assertTrue(downloadUrl.contains("token="), "download URL should include token")
            val response = admin.httpClient.newCall(Request.Builder().url(downloadUrl).get().build()).execute()
            response.use {
                assertEquals(200, it.code)
                val bytes = it.body?.bytes() ?: ByteArray(0)
                assertTrue(bytes.isNotEmpty(), "downloaded backup should not be empty")
            }

            try {
                admin.backups.restore("sdk_missing_$suffix.zip")
                fail("restoring a missing backup should fail")
            } catch (e: ClientException) {
                assertEquals(400, e.status)
            }
        } finally {
            try {
                admin.backups.delete(backupName)
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }

        // --------------------------------------------------------------
        // Crons: list + run a safe built-in job
        val jobs = admin.crons.getFullList()
        assertTrue(jobs.isNotEmpty(), "cron jobs list should not be empty")
        val logsCleanup = jobs.firstOrNull { it.id == "__pbLogsCleanup__" }
        assertNotNull(logsCleanup, "default cron jobs should include __pbLogsCleanup__")
        assertTrue(logsCleanup!!.expression.isNotEmpty())
        assertTrue(admin.crons.run(logsCleanup.id))

        // --------------------------------------------------------------
        // SQL: read and write queries
        val tableName = "sdk_it_sql_$suffix"
        val selectResult = admin.sql.run("SELECT 1 AS one")
        assertEquals(0, selectResult.affectedRows)
        assertTrue(selectResult.columns.isNotEmpty())
        assertEquals(listOf(listOf("1")), selectResult.rows)

        try {
            admin.sql.run("CREATE TABLE $tableName (id INTEGER, name TEXT)")
            val insertResult = admin.sql.run("INSERT INTO $tableName (id, name) VALUES (1, 'alpha')")
            assertEquals(1, insertResult.affectedRows)
            assertTrue(insertResult.columns.isEmpty())
            val readResult = admin.sql.run("SELECT id, name FROM $tableName ORDER BY id")
            assertEquals(listOf(listOf("1", "alpha")), readResult.rows)
            assertEquals(listOf("id", "name"), readResult.columns.map { it.name })
        } finally {
            try {
                admin.sql.run("DROP TABLE IF EXISTS $tableName")
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }

        // Non-superusers are rejected by the SQL API.
        try {
            guest.sql.run("SELECT 1")
            fail("guest SQL execution should be rejected")
        } catch (e: ClientException) {
            assertTrue(e.status == 401 || e.status == 403, "expected auth error, got ${e.status}")
        }
    }
}
