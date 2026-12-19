package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("integration")
class RecordsAuthIntegrationTest {

    private val adminEmail = System.getenv("CORONET_ADMIN_EMAIL")?.takeIf { it.isNotBlank() } ?: "admin@example.com"
    private val adminPassword = System.getenv("CORONET_ADMIN_PASSWORD")?.takeIf { it.isNotBlank() } ?: "1234567890"

    @Test
    fun `records and auth work against Coronet`() {
        val url = System.getenv("CORONET_URL")
        assumeTrue(!url.isNullOrBlank(), "CORONET_URL is not set")
        runBlocking { runRecordsAuthScenario(url!!) }
    }

    @Test
    fun `records and auth work against PocketBase`() {
        val url = System.getenv("POCKETBASE_URL")
        assumeTrue(!url.isNullOrBlank(), "POCKETBASE_URL is not set")
        runBlocking { runRecordsAuthScenario(url!!) }
    }

    @Test
    fun `anonymous auth works against Coronet`() {
        val url = System.getenv("CORONET_URL")
        assumeTrue(!url.isNullOrBlank(), "CORONET_URL is not set")
        runBlocking { runAnonymousScenario(url!!) }
    }

    private suspend fun loginSuperuser(url: String): Coronet {
        val client = Coronet(url)
        val auth = client.collection("_superusers").authWithPassword(adminEmail, adminPassword)
        assertTrue(auth.token.isNotEmpty(), "superuser token should not be empty")
        assertEquals("_superusers", auth.record.collectionName)
        assertEquals(auth.token, client.authStore.token)
        assertTrue(client.authStore.isSuperuser, "authStore should report superuser")
        assertTrue(client.authStore.isValid, "superuser token should be valid")
        return client
    }

    private suspend fun runRecordsAuthScenario(baseUrl: String) {
        val admin = loginSuperuser(baseUrl)
        val suffix = System.nanoTime().toString().takeLast(8)
        val collectionName = "sdk_it_items_$suffix"
        val userEmail = "sdk_it_user_$suffix@example.com"
        val userPassword = "sdk-password-123"

        val collection = try {
            val body = mapOf(
                "name" to collectionName,
                "type" to "base",
                "listRule" to "",
                "viewRule" to "",
                "createRule" to "",
                "updateRule" to "",
                "deleteRule" to "",
                "fields" to listOf(
                    mapOf("name" to "title", "type" to "text", "required" to true),
                    mapOf("name" to "count", "type" to "number"),
                    mapOf("name" to "active", "type" to "bool"),
                    mapOf("name" to "meta", "type" to "json"),
                    mapOf(
                        "name" to "doc",
                        "type" to "file",
                        "maxSelect" to 1,
                        "maxSize" to 100000,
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
            assertTrue((obj["fields"] as JsonArray).isNotEmpty(), "created collection should have fields")

            val service = admin.collection(collectionName)

            // CRUD + filter/sort/fields
            val alpha = service.create(mapOf("title" to "alpha", "count" to 1, "active" to true))
            val beta = service.create(mapOf("title" to "beta", "count" to 2, "active" to false))
            val gamma = service.create(mapOf("title" to "gamma", "count" to 3, "active" to true))
            assertTrue(alpha.id.isNotEmpty() && beta.id.isNotEmpty() && gamma.id.isNotEmpty())
            assertEquals("alpha", alpha.getString("title"))
            assertEquals(1, alpha.getInt("count"))
            assertTrue(alpha.getBoolean("active"))

            val filter = admin.filter("count >= {:n} && title ~ {:q}", mapOf("n" to 2, "q" to "a"))
            val list = service.getList(
                1,
                2,
                ListOptions(
                    filter = filter,
                    sort = "-count",
                    fields = "id,title,count",
                ),
            )
            assertEquals(2, list.totalItems)
            assertEquals(1, list.totalPages)
            assertEquals(2, list.items.size)
            assertEquals(listOf("gamma", "beta"), list.items.map { it.getString("title") })
            assertFalse(list.items[0].data.containsKey("active"), "fields picker should exclude active")

            val full = service.getFullList(batch = 2, options = ListOptions(sort = "count"))
            assertEquals(listOf("alpha", "beta", "gamma"), full.map { it.getString("title") })

            val first = service.getFirstListItem(admin.filter("title = {:t}", mapOf("t" to "beta")))
            assertEquals(beta.id, first.id)
            try {
                service.getFirstListItem(admin.filter("title = {:t}", mapOf("t" to "does-not-exist")))
                fail("expected 404 for missing getFirstListItem")
            } catch (e: ClientException) {
                assertEquals(404, e.status)
            }

            val fetched = service.getOne(alpha.id)
            assertEquals("alpha", fetched.getString("title"))
            assertEquals(3, service.getOne(gamma.id).getInt("count"))

            val updated = service.update(alpha.id, mapOf("title" to "alpha updated", "count" to 10))
            assertEquals("alpha updated", updated.getString("title"))
            assertEquals(10, updated.getInt("count"))
            assertEquals("alpha updated", service.getOne(alpha.id).getString("title"))

            assertTrue(service.delete(beta.id))
            try {
                service.getOne(beta.id)
                fail("expected 404 after delete")
            } catch (e: ClientException) {
                assertEquals(404, e.status)
            }

            // Multipart upload with plain fields + @jsonPayload for non-string values
            val fileRecord = service.create(
                body = mapOf(
                    "title" to "file record",
                    "count" to 5,
                    "meta" to mapOf("a" to 1, "tags" to listOf("x", "y")),
                ),
                files = listOf(
                    FileUpload("doc", "hello.txt", "hello upload".toByteArray(), "text/plain"),
                ),
            )
            assertEquals("file record", fileRecord.getString("title"))
            assertEquals(5, fileRecord.getInt("count"))
            val storedFilename = fileRecord.getString("doc")
            assertTrue(storedFilename.endsWith(".txt") && storedFilename.contains("hello"), storedFilename)
            val meta = fileRecord.data["meta"] as JsonObject
            assertEquals(1, meta["a"]!!.jsonPrimitive.content.toInt())
            assertEquals(listOf("x", "y"), (meta["tags"] as JsonArray).map { it.jsonPrimitive.content })

            // Users auth flow
            val methods = admin.collection("users").listAuthMethods()
            assertTrue(methods.password.enabled, "users password auth should be enabled")
            assertTrue(methods.password.identityFields.contains("email"), "email identity field expected")
            assertNotNull(methods.oauth2)
            assertNotNull(methods.mfa)
            assertNotNull(methods.otp)

            val createdUser = admin.collection("users").create(
                mapOf(
                    "email" to userEmail,
                    "password" to userPassword,
                    "passwordConfirm" to userPassword,
                    "name" to "SDK User",
                ),
            )
            assertEquals(userEmail, createdUser.getString("email"))
            assertEquals("SDK User", createdUser.getString("name"))

            val userClient = Coronet(baseUrl)
            val auth = userClient.collection("users").authWithPassword(userEmail, userPassword)
            assertEquals(createdUser.id, auth.record.id)
            assertEquals("users", auth.record.collectionName)
            assertEquals(auth.token, userClient.authStore.token)
            assertEquals(createdUser.id, userClient.authStore.record?.id)
            assertTrue(userClient.authStore.isValid)
            assertFalse(userClient.authStore.isSuperuser)

            try {
                Coronet(baseUrl).collection("users").authWithPassword(userEmail, "wrong-password")
                fail("expected failed auth")
            } catch (e: ClientException) {
                assertEquals(400, e.status)
                assertEquals("Failed to authenticate.", e.message)
            }

            val refreshed = userClient.collection("users").authRefresh()
            assertTrue(refreshed.token.isNotEmpty())
            assertEquals(createdUser.id, refreshed.record.id)
            assertEquals(refreshed.token, userClient.authStore.token)

            val renamed = userClient.collection("users").update(createdUser.id, mapOf("name" to "Renamed User"))
            assertEquals("Renamed User", renamed.getString("name"))
            assertEquals("Renamed User", userClient.authStore.record?.getString("name"))
            assertEquals(refreshed.token, userClient.authStore.token)

            // Impersonate
            val impersonated = admin.collection("users").impersonate(createdUser.id, 0)
            val impersonatedRecord = impersonated.authStore.record
            assertNotNull(impersonatedRecord)
            assertEquals(createdUser.id, impersonatedRecord!!.id)
            assertTrue(impersonated.authStore.token.isNotEmpty())
            assertEquals(createdUser.id, impersonated.collection("users").getOne(createdUser.id).id)
            val impersonatedRefresh = impersonated.collection("users").authRefresh()
            assertEquals(impersonated.authStore.token, impersonatedRefresh.token)
        } finally {
            try {
                admin.send("/api/collections/$collectionName", SendOptions(method = "DELETE"))
            } catch (_: Throwable) {
                // best-effort cleanup
            }
        }
    }

    private suspend fun runAnonymousScenario(baseUrl: String) {
        val admin = loginSuperuser(baseUrl)
        val suffix = System.nanoTime().toString().takeLast(8)
        val upgradedEmail = "sdk_it_upgraded_$suffix@example.com"
        val password = "sdk-anon-pass-123"

        // The integration script starts Coronet with --anonymousAuth=users.
        val targetCollection = "users"

        val guest = Coronet(baseUrl)
        val service = guest.collection(targetCollection)
        val anon = service.authAnonymous()
        assertTrue(anon.token.isNotEmpty(), "anonymous token should not be empty")
        assertTrue(anon.record.id.isNotEmpty(), "anonymous record id should not be empty")
        assertTrue(anon.record.getBoolean("anonymous"), "anonymous flag should be true")
        assertEquals("", anon.record.getString("email"))
        assertEquals(anon.token, guest.authStore.token)
        assertEquals(anon.record.id, guest.authStore.record?.id)
        assertTrue(guest.authStore.isValid)

        val own = service.getOne(anon.record.id)
        assertEquals(anon.record.id, own.id)
        assertTrue(own.getBoolean("anonymous"))

        val oldToken = anon.token
        val upgraded = service.upgradeAnonymous(upgradedEmail, password, password)
        assertTrue(upgraded.token.isNotEmpty())
        assertNotEquals(oldToken, upgraded.token, "upgrade should rotate the token")
        assertEquals(anon.record.id, upgraded.record.id)
        assertFalse(upgraded.record.getBoolean("anonymous"))
        assertEquals(upgradedEmail, upgraded.record.getString("email"))
        assertEquals(upgraded.token, guest.authStore.token)
        assertEquals(upgraded.record.id, guest.authStore.record?.id)

        // Old anonymous token is no longer accepted
        val oldClient = Coronet(baseUrl)
        try {
            oldClient.send(
                "/api/collections/$targetCollection/records/${anon.record.id}",
                SendOptions(headers = mapOf("Authorization" to oldToken)),
            )
            fail("old anonymous token should be rejected")
        } catch (e: ClientException) {
            assertEquals(401, e.status)
        }
        try {
            oldClient.send(
                "/api/collections/$targetCollection/auth-refresh",
                SendOptions(method = "POST", headers = mapOf("Authorization" to oldToken)),
            )
            fail("old anonymous token refresh should be rejected")
        } catch (e: ClientException) {
            assertEquals(401, e.status)
        }

        // Upgraded account can sign in with password
        val passwordClient = Coronet(baseUrl)
        val signedIn = passwordClient.collection(targetCollection).authWithPassword(upgradedEmail, password)
        assertEquals(anon.record.id, signedIn.record.id)
        assertFalse(signedIn.record.getBoolean("anonymous"))
        assertEquals(signedIn.token, passwordClient.authStore.token)

        // Clean up the upgraded user via superuser
        try {
            admin.collection(targetCollection).delete(anon.record.id)
        } catch (_: Throwable) {
        }
    }
}
