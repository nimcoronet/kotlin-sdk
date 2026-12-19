package io.github.nimcoronet.sdk

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RecordServiceTest {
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

    private fun recordJson(id: String = "r1", extra: String = ""): String =
        """{"id":"$id","collectionId":"c1","collectionName":"posts"$extra}"""

    @Test
    fun `getList builds query and decodes ResultList`() = runBlocking {
        enqueue(
            body = """{"page":2,"perPage":10,"totalItems":25,"totalPages":3,"items":[
                {"id":"r1","collectionId":"c1","collectionName":"posts","title":"a"},
                {"id":"r2","collectionId":"c1","collectionName":"posts","title":"b"}
            ]}""",
        )
        val result = client.collection("posts").getList(
            2,
            10,
            ListOptions(
                filter = "title ~ 'a'",
                sort = "-count",
                expand = "owner",
                fields = "id,title",
                skipTotal = true,
                query = mapOf("extra" to "yes"),
                headers = mapOf("X-Test" to "1"),
            ),
        )
        assertEquals(2, result.page)
        assertEquals(10, result.perPage)
        assertEquals(25, result.totalItems)
        assertEquals(3, result.totalPages)
        assertEquals(listOf("r1", "r2"), result.items.map { it.id })
        assertEquals("a", result.items[0].getString("title"))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/collections/posts/records", req.requestUrl!!.encodedPath)
        assertEquals("2", req.requestUrl!!.queryParameter("page"))
        assertEquals("10", req.requestUrl!!.queryParameter("perPage"))
        assertEquals("title ~ 'a'", req.requestUrl!!.queryParameter("filter"))
        assertEquals("-count", req.requestUrl!!.queryParameter("sort"))
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))
        assertEquals("id,title", req.requestUrl!!.queryParameter("fields"))
        assertEquals("1", req.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("yes", req.requestUrl!!.queryParameter("extra"))
        assertEquals("1", req.getHeader("X-Test"))
    }

    @Test
    fun `getFullList paginates with skipTotal`() = runBlocking {
        enqueue(body = """{"page":1,"perPage":2,"totalItems":-1,"totalPages":-1,"items":[
            {"id":"a"},{"id":"b"}
        ]}""")
        enqueue(body = """{"page":2,"perPage":2,"totalItems":-1,"totalPages":-1,"items":[
            {"id":"c"}
        ]}""")
        val items = client.collection("posts").getFullList(batch = 2, options = ListOptions(filter = "x=1"))
        assertEquals(listOf("a", "b", "c"), items.map { it.id })
        val r1 = server.takeRequest()
        val r2 = server.takeRequest()
        assertEquals("1", r1.requestUrl!!.queryParameter("page"))
        assertEquals("2", r1.requestUrl!!.queryParameter("perPage"))
        assertEquals("1", r1.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("x=1", r1.requestUrl!!.queryParameter("filter"))
        assertEquals("2", r2.requestUrl!!.queryParameter("page"))
        assertEquals("2", r2.requestUrl!!.queryParameter("perPage"))
    }

    @Test
    fun `getFullList overload with options uses batch field`() = runBlocking {
        enqueue(body = """{"page":1,"perPage":1,"items":[{"id":"a"}]}""")
        enqueue(body = """{"page":2,"perPage":1,"items":[]}""")
        val items = client.collection("posts").getFullList(ListOptions(batch = 1))
        assertEquals(listOf("a"), items.map { it.id })
        assertEquals("1", server.takeRequest().requestUrl!!.queryParameter("perPage"))
        assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("page"))
    }

    @Test
    fun `getFirstListItem uses filter skipTotal and throws 404 when empty`() = runBlocking {
        enqueue(body = """{"page":1,"perPage":1,"items":[{"id":"r1","title":"one"}]}""")
        val record = client.collection("posts").getFirstListItem("title = 'one'", ListOptions(expand = "owner"))
        assertEquals("r1", record.id)
        val req = server.takeRequest()
        assertEquals("title = 'one'", req.requestUrl!!.queryParameter("filter"))
        assertEquals("1", req.requestUrl!!.queryParameter("skipTotal"))
        assertEquals("1", req.requestUrl!!.queryParameter("page"))
        assertEquals("1", req.requestUrl!!.queryParameter("perPage"))
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))

        enqueue(body = """{"page":1,"perPage":1,"items":[]}""")
        val error = assertThrows<ClientException> {
            client.collection("posts").getFirstListItem("title = 'missing'")
        }
        assertEquals(404, error.status)
        assertEquals("The requested resource wasn't found.", error.message)
        assertEquals(404, error.response["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `getOne encodes id and validates empty id locally`() = runBlocking {
        val emptyError = assertThrows<ClientException> {
            client.collection("posts").getOne("")
        }
        assertEquals(404, emptyError.status)
        assertEquals("Missing required record id.", emptyError.message)
        assertEquals(0, server.requestCount)

        enqueue(body = recordJson(extra = ""","title":"hello""""))
        val record = client.collection("posts").getOne(
            "a b",
            RecordOptions(expand = "owner", fields = "id,title", query = mapOf("q" to "1")),
        )
        assertEquals("r1", record.id)
        assertEquals("hello", record.get("title", ""))
        val req = server.takeRequest()
        assertEquals("/api/collections/posts/records/a%20b", req.requestUrl!!.encodedPath)
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))
        assertEquals("id,title", req.requestUrl!!.queryParameter("fields"))
        assertEquals("1", req.requestUrl!!.queryParameter("q"))
    }

    @Test
    fun `create sends JSON body and query options`() = runBlocking {
        enqueue(body = recordJson(extra = ""","title":"created""""))
        val record = client.collection("posts").create(
            body = mapOf("title" to "created", "count" to 3),
            options = RecordOptions(expand = "owner", fields = "id,title", query = mapOf("x" to "y")),
        )
        assertEquals("r1", record.id)
        assertEquals("created", record.getString("title"))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/collections/posts/records", req.requestUrl!!.encodedPath)
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))
        assertEquals("id,title", req.requestUrl!!.queryParameter("fields"))
        assertEquals("y", req.requestUrl!!.queryParameter("x"))
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("created", sent["title"]!!.jsonPrimitive.content)
        assertEquals("3", sent["count"]!!.jsonPrimitive.content)
    }

    @Test
    fun `create with files sends multipart`() = runBlocking {
        enqueue(body = recordJson(extra = ""","title":"with file""""))
        client.collection("posts").create(
            body = mapOf("title" to "with file"),
            files = listOf(FileUpload("doc", "f.txt", "abc".toByteArray(), "text/plain")),
        )
        val req = server.takeRequest()
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary="))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"title\"") && body.contains("\r\n\r\nwith file\r\n"), body)
        assertFalse(body.contains("name=\"@jsonPayload\""))
        assertTrue(body.contains("name=\"doc\"; filename=\"f.txt\""))
    }

    @Test
    fun `update syncs matching auth store record and merges expand`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u1"),
                        "collectionId" to JsonPrimitive("users"),
                        "collectionName" to JsonPrimitive("users"),
                        "name" to JsonPrimitive("Old"),
                        "email" to JsonPrimitive("a@b.co"),
                        "expand" to buildJsonObject { put("other", buildJsonObject { put("id", "o1") }) },
                    ),
                ),
            ),
        )
        enqueue(
            body = """{"id":"u1","collectionId":"users","collectionName":"users","name":"New",
                "expand":{"owner":{"id":"o2"}}}""",
        )
        val updated = client.collection("users").update(
            "u1",
            mapOf("name" to "New"),
            options = RecordOptions(expand = "owner"),
        )
        assertEquals("New", updated.getString("name"))
        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/api/collections/users/records/u1", req.requestUrl!!.encodedPath)
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))
        assertEquals("""{"name":"New"}""", req.body.readUtf8())

        val stored = client.authStore.record!!
        assertEquals(token, client.authStore.token)
        assertEquals("New", stored.getString("name"))
        assertEquals("a@b.co", stored.getString("email"))
        assertEquals("o1", stored.getString("expand.other.id"))
        assertEquals("o2", stored.getString("expand.owner.id"))
    }

    @Test
    fun `update leaves auth store alone for other collections`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u1"),
                        "collectionId" to JsonPrimitive("users"),
                        "collectionName" to JsonPrimitive("users"),
                        "name" to JsonPrimitive("Old"),
                    ),
                ),
            ),
        )
        enqueue(body = """{"id":"u1","collectionId":"posts","collectionName":"posts","name":"Changed"}""")
        client.collection("posts").update("u1", mapOf("name" to "Changed"))
        assertEquals("Old", client.authStore.record!!.getString("name"))
    }

    @Test
    fun `delete clears auth store for matching record`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "users")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u1"),
                        "collectionId" to JsonPrimitive("users"),
                        "collectionName" to JsonPrimitive("users"),
                    ),
                ),
            ),
        )
        enqueue(code = 204)
        val deleted = client.collection("users").delete("u1")
        assertTrue(deleted)
        assertTrue(client.authStore.token.isEmpty())
        assertNull(client.authStore.record)
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/api/collections/users/records/u1", req.requestUrl!!.encodedPath)
    }

    @Test
    fun `delete keeps auth store when record does not match`() = runBlocking {
        client.authStore.save(futureJwt(id = "u1"), RecordModel(JsonObject(mapOf("id" to JsonPrimitive("u1")))))
        enqueue(code = 204)
        assertTrue(client.collection("users").delete("other"))
        assertFalse(client.authStore.token.isEmpty())
    }

    @Test
    fun `listAuthMethods sends default fields and parses response`() = runBlocking {
        enqueue(
            body = """{
                "mfa":{"enabled":false,"duration":0},
                "otp":{"enabled":true,"duration":180},
                "password":{"enabled":true,"identityFields":["email","username"]},
                "oauth2":{"enabled":true,"providers":[{
                    "name":"google","displayName":"Google","state":"st","authURL":"https://x",
                    "codeVerifier":"v","codeChallenge":"c","codeChallengeMethod":"S256"
                }]}
            }""",
        )
        val methods = client.collection("users").listAuthMethods()
        assertFalse(methods.mfa.enabled)
        assertTrue(methods.otp.enabled)
        assertEquals(180, methods.otp.duration)
        assertTrue(methods.password.enabled)
        assertEquals(listOf("email", "username"), methods.password.identityFields)
        assertTrue(methods.oauth2.enabled)
        assertEquals("google", methods.oauth2.providers[0].name)
        assertEquals("https://x", methods.oauth2.providers[0].authURL)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/api/collections/users/auth-methods", req.requestUrl!!.encodedPath)
        assertEquals("mfa,otp,password,oauth2", req.requestUrl!!.queryParameter("fields"))
    }

    @Test
    fun `authWithPassword posts credentials saves store`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "c1")
        enqueue(body = """{"token":"$token","record":{"id":"u1","collectionId":"c1","collectionName":"users","email":"a@b.co"}}""")
        val auth = client.collection("users").authWithPassword(
            "a@b.co",
            "password123",
            RecordOptions(expand = "owner", fields = "id,email"),
        )
        assertEquals(token, auth.token)
        assertEquals("u1", auth.record.id)
        assertNull(auth.meta)
        assertEquals(token, client.authStore.token)
        assertEquals("u1", client.authStore.record?.id)
        assertTrue(client.authStore.isValid)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/collections/users/auth-with-password", req.requestUrl!!.encodedPath)
        assertEquals("owner", req.requestUrl!!.queryParameter("expand"))
        assertEquals("id,email", req.requestUrl!!.queryParameter("fields"))
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("a@b.co", sent["identity"]!!.jsonPrimitive.content)
        assertEquals("password123", sent["password"]!!.jsonPrimitive.content)
    }

    @Test
    fun `authWithOAuth2Code posts body saves store and returns meta`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "c1")
        enqueue(
            body = """{"token":"$token","record":{"id":"u1","collectionId":"c1","collectionName":"users"},
                "meta":{"accessToken":"at","refreshToken":"rt"}}""",
        )
        val auth = client.collection("users").authWithOAuth2Code(
            "google",
            "code123",
            "verifier",
            "http://localhost/redirect",
            mapOf("name" to "OAuth User"),
        )
        assertEquals(token, auth.token)
        assertEquals("at", auth.meta!!["accessToken"]!!.jsonPrimitive.content)
        assertEquals(token, client.authStore.token)
        val req = server.takeRequest()
        assertEquals("/api/collections/users/auth-with-oauth2", req.requestUrl!!.encodedPath)
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("google", sent["provider"]!!.jsonPrimitive.content)
        assertEquals("code123", sent["code"]!!.jsonPrimitive.content)
        assertEquals("verifier", sent["codeVerifier"]!!.jsonPrimitive.content)
        assertEquals("http://localhost/redirect", sent["redirectURL"]!!.jsonPrimitive.content)
        assertEquals("OAuth User", sent["createData"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `authRefresh posts with auth token and updates store`() = runBlocking {
        val oldToken = futureJwt(id = "u1", collectionId = "c1")
        val newToken = futureJwt(id = "u1", collectionId = "c1", expiresInSeconds = 7200)
        client.authStore.save(oldToken, RecordModel(JsonObject(mapOf("id" to JsonPrimitive("u1")))))
        enqueue(body = """{"token":"$newToken","record":{"id":"u1","collectionId":"c1","collectionName":"users"}}""")
        val auth = client.collection("users").authRefresh()
        assertEquals(newToken, auth.token)
        assertEquals(newToken, client.authStore.token)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/collections/users/auth-refresh", req.requestUrl!!.encodedPath)
        assertEquals(oldToken, req.getHeader("Authorization"))
        assertEquals(0, req.bodySize)
    }

    @Test
    fun `password reset and verification requests return true with expected bodies`() = runBlocking {
        val service = client.collection("users")
        enqueue(code = 204)
        assertTrue(service.requestPasswordReset("a@b.co"))
        var req = server.takeRequest()
        assertEquals("/api/collections/users/request-password-reset", req.requestUrl!!.encodedPath)
        assertEquals("a@b.co", defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject["email"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(service.confirmPasswordReset("tok", "pass", "pass"))
        req = server.takeRequest()
        assertEquals("/api/collections/users/confirm-password-reset", req.requestUrl!!.encodedPath)
        var sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("tok", sent["token"]!!.jsonPrimitive.content)
        assertEquals("pass", sent["password"]!!.jsonPrimitive.content)
        assertEquals("pass", sent["passwordConfirm"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(service.requestVerification("a@b.co"))
        req = server.takeRequest()
        assertEquals("/api/collections/users/request-verification", req.requestUrl!!.encodedPath)
        assertEquals("a@b.co", defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject["email"]!!.jsonPrimitive.content)

        enqueue(code = 204)
        assertTrue(service.requestEmailChange("new@b.co"))
        req = server.takeRequest()
        assertEquals("/api/collections/users/request-email-change", req.requestUrl!!.encodedPath)
        assertEquals("new@b.co", defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject["newEmail"]!!.jsonPrimitive.content)
    }

    @Test
    fun `confirmVerification updates matching auth record verified flag`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "c1")
        val verification = fakeJwt("""{"id":"u1","collectionId":"c1","type":"verification","email":"a@b.co"}""")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u1"),
                        "collectionId" to JsonPrimitive("c1"),
                        "collectionName" to JsonPrimitive("users"),
                        "verified" to JsonPrimitive(false),
                    ),
                ),
            ),
        )
        enqueue(code = 204)
        assertTrue(client.collection("users").confirmVerification(verification))
        assertTrue(client.authStore.record!!.getBoolean("verified"))
        assertEquals(token, client.authStore.token)
        val req = server.takeRequest()
        assertEquals("/api/collections/users/confirm-verification", req.requestUrl!!.encodedPath)
        assertEquals("verification", fakeJwtPayloadType(req.body.readUtf8()))
    }

    @Test
    fun `confirmVerification ignores non-matching records`() = runBlocking {
        val token = futureJwt(id = "u2", collectionId = "c1")
        val verification = fakeJwt("""{"id":"u1","collectionId":"c1"}""")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u2"),
                        "collectionId" to JsonPrimitive("c1"),
                        "verified" to JsonPrimitive(false),
                    ),
                ),
            ),
        )
        enqueue(code = 204)
        client.collection("users").confirmVerification(verification)
        assertFalse(client.authStore.record!!.getBoolean("verified"))
    }

    @Test
    fun `confirmEmailChange clears matching auth store`() = runBlocking {
        val token = futureJwt(id = "u1", collectionId = "c1")
        val change = fakeJwt("""{"id":"u1","collectionId":"c1","type":"emailChange"}""")
        client.authStore.save(
            token,
            RecordModel(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("u1"),
                        "collectionId" to JsonPrimitive("c1"),
                    ),
                ),
            ),
        )
        enqueue(code = 204)
        assertTrue(client.collection("users").confirmEmailChange(change, "password123"))
        assertTrue(client.authStore.token.isEmpty())
        assertNull(client.authStore.record)
        val req = server.takeRequest()
        assertEquals("/api/collections/users/confirm-email-change", req.requestUrl!!.encodedPath)
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(change, sent["token"]!!.jsonPrimitive.content)
        assertEquals("password123", sent["password"]!!.jsonPrimitive.content)
    }

    @Test
    fun `requestOTP returns otpId and authWithOTP saves auth`() = runBlocking {
        enqueue(body = """{"otpId":"otp123"}""")
        val otp = client.collection("users").requestOTP("a@b.co")
        assertEquals("otp123", otp.otpId)
        var req = server.takeRequest()
        assertEquals("/api/collections/users/request-otp", req.requestUrl!!.encodedPath)
        assertEquals("a@b.co", defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject["email"]!!.jsonPrimitive.content)

        val token = futureJwt(id = "u1", collectionId = "c1")
        enqueue(body = """{"token":"$token","record":{"id":"u1","collectionId":"c1"}}""")
        val auth = client.collection("users").authWithOTP("otp123", "654321")
        assertEquals(token, auth.token)
        assertEquals(token, client.authStore.token)
        req = server.takeRequest()
        assertEquals("/api/collections/users/auth-with-otp", req.requestUrl!!.encodedPath)
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("otp123", sent["otpId"]!!.jsonPrimitive.content)
        assertEquals("654321", sent["password"]!!.jsonPrimitive.content)
    }

    @Test
    fun `impersonate uses original auth header and returns new client`() = runBlocking {
        val superToken = futureJwt(id = "su1", collectionId = "_superusers")
        val userToken = futureJwt(id = "u1", collectionId = "c1")
        client.authStore.save(superToken, RecordModel(JsonObject(mapOf("id" to JsonPrimitive("su1")))))
        enqueue(body = """{"token":"$userToken","record":{"id":"u1","collectionId":"c1","collectionName":"users"}}""")
        val impersonated = client.collection("users").impersonate("u1", 3600)
        assertEquals(userToken, impersonated.authStore.token)
        assertEquals("u1", impersonated.authStore.record?.id)
        assertEquals(superToken, client.authStore.token)
        assertEquals("impersonated", "impersonated")
        assertTrue(impersonated.baseUrl == client.baseUrl)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/collections/users/impersonate/u1", req.requestUrl!!.encodedPath)
        assertEquals(superToken, req.getHeader("Authorization"))
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("3600", sent["duration"]!!.jsonPrimitive.content)
    }

    @Test
    fun `authAnonymous and upgradeAnonymous save auth state`() = runBlocking {
        val anonToken = futureJwt(id = "a1", collectionId = "c1")
        enqueue(body = """{"token":"$anonToken","record":{"id":"a1","collectionId":"c1","collectionName":"users","anonymous":true}}""")
        val anon = client.collection("users").authAnonymous()
        assertEquals(anonToken, anon.token)
        assertTrue(anon.record.getBoolean("anonymous"))
        assertEquals(anonToken, client.authStore.token)
        var req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/collections/users/auth-anonymous", req.requestUrl!!.encodedPath)

        val upgradedToken = futureJwt(id = "a1", collectionId = "c1")
        enqueue(
            body = """{"token":"$upgradedToken","record":{"id":"a1","collectionId":"c1","collectionName":"users",
                "anonymous":false,"email":"new@b.co"}}""",
        )
        val upgraded = client.collection("users").upgradeAnonymous("new@b.co", "password123", "password123")
        assertEquals(upgradedToken, upgraded.token)
        assertFalse(upgraded.record.getBoolean("anonymous"))
        assertEquals("new@b.co", upgraded.record.getString("email"))
        assertEquals(upgradedToken, client.authStore.token)
        req = server.takeRequest()
        assertEquals("/api/collections/users/upgrade-anonymous", req.requestUrl!!.encodedPath)
        assertEquals(anonToken, req.getHeader("Authorization"))
        val sent = defaultJson.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("new@b.co", sent["email"]!!.jsonPrimitive.content)
        assertEquals("password123", sent["password"]!!.jsonPrimitive.content)
        assertEquals("password123", sent["passwordConfirm"]!!.jsonPrimitive.content)
    }

    @Test
    fun `coronet anonymous extensions call collection methods`() = runBlocking {
        val anonToken = futureJwt(id = "a1", collectionId = "c1")
        enqueue(body = """{"token":"$anonToken","record":{"id":"a1"}}""")
        val anon = client.authAnonymous()
        assertEquals(anonToken, anon.token)
        assertEquals("/api/collections/users/auth-anonymous", server.takeRequest().requestUrl!!.encodedPath)

        enqueue(body = """{"token":"$anonToken","record":{"id":"a1"}}""")
        client.upgradeAnonymous("x@y.co", "password123", "password123")
        assertEquals("/api/collections/users/upgrade-anonymous", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test
    fun `subscribe and unsubscribe delegate to realtime service`() = runBlocking {
        var subscribedTopic: String? = null
        var subscribedOptions: SendOptions? = null
        var capturedListener: ((kotlinx.serialization.json.JsonElement) -> Unit)? = null
        var unsubscribedTopic: String? = null
        var unsubscribedPrefix: String? = null
        var calledUnsubscribe = false
        val fakeRealtime = object : io.github.nimcoronet.sdk.services.RealtimeService(client) {
            override val isConnected: Boolean = true
            override suspend fun subscribe(
                topic: String,
                options: SendOptions,
                listener: (kotlinx.serialization.json.JsonElement) -> Unit,
            ): io.github.nimcoronet.sdk.services.UnsubscribeFunc {
                subscribedTopic = topic
                subscribedOptions = options
                capturedListener = listener
                return {
                    calledUnsubscribe = true
                }
            }

            override suspend fun unsubscribe(topic: String?) {
                unsubscribedTopic = topic
            }

            override suspend fun unsubscribeByPrefix(prefix: String) {
                unsubscribedPrefix = prefix
            }
        }
        val fakeClient = object : Coronet("http://127.0.0.1") {
            override val realtime: io.github.nimcoronet.sdk.services.RealtimeService get() = fakeRealtime
        }
        val service = fakeClient.collection("posts")
        val events = ArrayList<RecordSubscriptionEvent>()
        val unsubscribe = service.subscribe(
            "rec1",
            SendOptions(query = mapOf("expand" to "owner")),
        ) { event -> events.add(event) }
        assertEquals("posts/rec1", subscribedTopic)
        assertEquals("owner", subscribedOptions?.query?.get("expand"))
        capturedListener!!.invoke(
            defaultJson.parseToJsonElement(
                """{"action":"update","record":{"id":"rec1","title":"changed"}}""",
            ),
        )
        assertEquals(1, events.size)
        assertEquals("update", events[0].action)
        assertEquals("rec1", events[0].record.id)
        assertEquals("changed", events[0].record.getString("title"))
        unsubscribe()
        assertTrue(calledUnsubscribe)

        service.unsubscribe("rec1")
        assertEquals("posts/rec1", unsubscribedTopic)
        service.unsubscribe()
        assertEquals("posts", unsubscribedPrefix)
    }

    @Test
    fun `record model typed getters and decode`() {
        val model = RecordModel(
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("r1"),
                    "collectionId" to JsonPrimitive("c1"),
                    "collectionName" to JsonPrimitive("posts"),
                    "title" to JsonPrimitive("hello"),
                    "count" to JsonPrimitive(42),
                    "ratio" to JsonPrimitive(1.5),
                    "active" to JsonPrimitive(true),
                    "tags" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))),
                    "nested" to buildJsonObject { put("x", "y") },
                    "nullable" to JsonNull,
                ),
            ),
        )
        assertEquals("r1", model.id)
        assertEquals("c1", model.collectionId)
        assertEquals("posts", model.collectionName)
        assertEquals("hello", model.getString("title"))
        assertEquals(42, model.getInt("count"))
        assertEquals(1.5, model.getDouble("ratio"))
        assertEquals(42.0, model.getDouble("count"))
        assertTrue(model.getBoolean("active"))
        assertEquals(listOf("a", "b"), model.getStringList("tags"))
        assertEquals("y", model.getString("nested.x"))
        assertEquals("fallback", model.getString("nullable", "fallback"))
        assertEquals("fallback", model.getString("missing", "fallback"))
        assertEquals(7, model.getInt("missing", 7))
        assertEquals("y", model.get<String>("nested.x"))
        val decoded = model.decode<DecodedModel>()
        assertEquals("hello", decoded.title)
        assertEquals(42, decoded.count)
        assertEquals(model.toJson(), model.toJson())
        assertEquals("hello", model.getString("title"))
        assertEquals("changed", model.copyWith("title", JsonPrimitive("changed")).getString("title"))
    }

    @kotlinx.serialization.Serializable
    data class DecodedModel(
        val id: String = "",
        val title: String = "",
        val count: Int = 0,
    )

    private fun fakeJwtPayloadType(body: String): String {
        val payload = defaultJson.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
        return (getTokenPayload(payload)["type"] as? JsonPrimitive)?.content ?: ""
    }
}
