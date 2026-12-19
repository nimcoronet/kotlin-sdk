package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AuthStoreTest {

    @Test
    fun `memory store saves clears and notifies listeners`() {
        val store = MemoryAuthStore()
        assertTrue(store.token.isEmpty())
        assertNull(store.record)
        assertFalse(store.isValid)

        val events = ArrayList<Pair<String, String?>>()
        val unsubscribe = store.onChange { token, record -> events.add(token to record?.id) }

        val token = futureJwt()
        store.save(token, RecordModel(JsonObject(mapOf("id" to JsonPrimitive("r1")))))
        assertEquals(token, store.token)
        assertEquals("r1", store.record?.id)
        assertTrue(store.isValid)
        assertEquals(1, events.size)

        store.clear()
        assertTrue(store.token.isEmpty())
        assertNull(store.record)
        assertEquals(2, events.size)

        unsubscribe()
        store.save(token, null)
        assertEquals(2, events.size)
    }

    @Test
    fun `onChange fireImmediately invokes listener right away`() {
        val store = MemoryAuthStore()
        val token = futureJwt()
        store.save(token, RecordModel(JsonObject(mapOf("id" to JsonPrimitive("r1")))))
        var seen = ""
        store.onChange({ t, r ->
            seen = "$t:${r?.id}"
        }, fireImmediately = true)
        assertEquals("$token:r1", seen)
    }

    @Test
    fun `token validation checks exp claim`() {
        assertTrue(AuthStore(futureJwt(expiresInSeconds = 3600)).isValid)
        assertFalse(AuthStore(expiredJwt()).isValid)
        assertFalse(AuthStore("").isValid)
        assertFalse(AuthStore("not-a-jwt").isValid)
        assertFalse(AuthStore("a.b.c").isValid)
        assertEquals("u1", (getTokenPayload(futureJwt())["id"] as? JsonPrimitive)?.content)
        assertTrue(getTokenPayload("bad").isEmpty())
        assertTrue(isTokenExpired(expiredJwt()))
        assertFalse(isTokenExpired(futureJwt()))
    }

    @Test
    fun `isSuperuser checks token type and record collection`() {
        val superToken = futureJwt(collectionId = "pbc_2773867675")
        assertTrue(
            AuthStore(
                superToken,
                RecordModel(JsonObject(mapOf("id" to JsonPrimitive("s1"), "collectionName" to JsonPrimitive("_superusers")))),
            ).isSuperuser,
        )
        assertFalse(
            AuthStore(
                futureJwt(collectionId = "pbc_2773867675"),
                RecordModel(JsonObject(mapOf("id" to JsonPrimitive("u1"), "collectionName" to JsonPrimitive("users")))),
            ).isSuperuser,
        )
        // Without a loaded record, allow the known _superusers collection id
        assertTrue(AuthStore(futureJwt(collectionId = "pbc_3142635823"), null).isSuperuser)
        assertFalse(AuthStore(futureJwt(collectionId = "c1", type = "file"), null).isSuperuser)
        assertFalse(AuthStore("", null).isSuperuser)
    }

    @Test
    fun `async auth store loads initial data without writing`() = runBlocking {
        val token = futureJwt()
        val record = RecordModel(
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("u1"),
                    "collectionName" to JsonPrimitive("users"),
                ),
            ),
        )
        val initial = defaultJson.encodeToString(
            kotlinx.serialization.json.JsonElement.serializer(),
            buildJsonObj(token, record),
        )
        val writes = ArrayList<String>()
        val store = AsyncAuthStore(save = { writes.add(it) }, initial = initial)
        assertEquals(token, store.token)
        assertEquals("u1", store.record?.id)
        assertEquals("users", store.record?.collectionName)
        assertTrue(store.isValid)
        store.flush()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `async auth store ignores malformed initial`() = runBlocking {
        val writes = ArrayList<String>()
        val store = AsyncAuthStore(save = { writes.add(it) }, initial = "not json")
        assertTrue(store.token.isEmpty())
        assertNull(store.record)
        store.flush()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `async auth store persists token and record in order`() = runBlocking {
        val writes = ArrayList<String>()
        val store = AsyncAuthStore(save = { writes.add(it) })
        val token1 = futureJwt()
        store.save(token1, RecordModel(JsonObject(mapOf("id" to JsonPrimitive("u1")))))
        store.clear()
        store.save(token1, null)
        store.flush()

        assertEquals(3, writes.size)
        val first = defaultJson.parseToJsonElement(writes[0]).jsonObject
        assertEquals(token1, first["token"]!!.jsonPrimitive.content)
        assertEquals("u1", first["record"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("", writes[1])
        val third = defaultJson.parseToJsonElement(writes[2]).jsonObject
        assertEquals(token1, third["token"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, third["record"])
    }

    @Test
    fun `async auth store uses clear callback and supports model key in initial`() = runBlocking {
        val writes = ArrayList<String>()
        var clears = 0
        val token = futureJwt()
        val initial = """{"token":"$token","model":{"id":"u2"}}"""
        val store = AsyncAuthStore(
            save = { writes.add(it) },
            initial = initial,
            clear = { clears++ },
        )
        assertEquals("u2", store.record?.id)
        store.clear()
        store.flush()
        assertEquals(1, clears)
        assertTrue(writes.isEmpty())
    }

    private fun buildJsonObj(token: String, record: RecordModel): kotlinx.serialization.json.JsonElement =
        JsonObject(
            mapOf(
                "token" to JsonPrimitive(token),
                "record" to record.toJson(),
            ),
        )
}
