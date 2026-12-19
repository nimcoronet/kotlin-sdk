# Coronet Kotlin SDK

A Kotlin/JVM client SDK for [Coronet](https://github.com/nimcoronet/coronet) that also works unchanged against
[PocketBase](https://pocketbase.io) v0.23+ servers. The library targets Java 11 bytecode so it can be used from
Android apps as well as server-side Kotlin.

- Package: `io.github.nimcoronet.sdk`
- Distribution: JitPack (`com.github.nimcoronet:kotlin-sdk:<tag>`)
- License: [MIT](LICENSE)

## Installation

Add JitPack to your repositories and depend on the SDK.

### Gradle (Kotlin DSL)

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

// build.gradle.kts
dependencies {
    implementation("com.github.nimcoronet:kotlin-sdk:0.1.0")
}
```

### Gradle (Groovy)

```groovy
repositories {
    google()
    mavenCentral()
    maven { url 'https://jitpack.io' }
}

dependencies {
    implementation 'com.github.nimcoronet:kotlin-sdk:0.1.0'
}
```

Replace `0.1.0` with the desired release tag. The SDK brings in `kotlinx-coroutines-core`,
`kotlinx-serialization-json`, `okhttp` and `okhttp-sse` transitively.

## Android notes

1. Add the internet permission to `AndroidManifest.xml`:

   ```xml
   <uses-permission android:name="android.permission.INTERNET" />
   ```

2. All network calls are `suspend` functions. Call them from a coroutine scope such as `viewModelScope` or
   `lifecycleScope`; OkHttp performs the actual I/O asynchronously, so no extra `Dispatchers.IO` is required.

3. Persist auth state between launches with `AsyncAuthStore`. It stores the JSON payload
   `{"token": "...", "record": {...}}` through your `suspend` callback and replays writes in order.

   ### SharedPreferences

   ```kotlin
   val prefs = context.getSharedPreferences("coronet", Context.MODE_PRIVATE)

   val authStore = AsyncAuthStore(
       save = { json -> prefs.edit().putString("pb_auth", json).apply() },
       initial = prefs.getString("pb_auth", null),
       clear = { prefs.edit().remove("pb_auth").apply() },
   )
   val pb = Coronet("https://example.com", authStore = authStore)
   ```

   `AsyncAuthStore` also offers `suspend fun flush()` if you need to wait until queued writes have finished.

   ### DataStore

   ```kotlin
   private val Context.authDataStore by preferencesDataStore("coronet")
   private val authKey = stringPreferencesKey("pb_auth")

   val authStore = AsyncAuthStore(
       save = { json -> context.authDataStore.edit { it[authKey] = json } },
       initial = runBlocking { context.authDataStore.data.first()[authKey] },
       clear = { context.authDataStore.edit { it.remove(authKey) } },
   )
   val pb = Coronet("https://example.com", authStore = authStore)
   ```

   The initial read is a one-time startup operation; avoid calling `runBlocking` on the main thread in your UI code.

## Quick start

```kotlin
import io.github.nimcoronet.sdk.*
import kotlinx.coroutines.launch

val pb = Coronet("https://example.com") // or Coronet("https://example.com").apply { ... }
// typealias PocketBase = Coronet is also available

// Anonymous superuser/client sign in against a users collection:
val users = pb.collection("users")
suspend fun signIn(email: String, password: String) {
    val auth = users.authWithPassword(email, password)
    println("Signed in as ${auth.record.getString("email")}")
}

val posts = pb.collection("posts")

suspend fun loadPosts() {
    val filter = pb.filter("title ~ {:q} && created > {:d}", mapOf("q" to "kotlin", "d" to "2024-01-01 00:00:00.000Z"))
    val page = posts.getList(
        page = 1,
        perPage = 20,
        options = ListOptions(filter = filter, sort = "-created", expand = "author"),
    )
    page.items.forEach { record ->
        println("${record.id}: ${record.getString("title")}")
    }

    val created = posts.create(mapOf("title" to "Hello from Kotlin", "published" to true))
    println(created.id)
}
```

### Client options

```kotlin
val pb = Coronet(
    baseUrl = "https://example.com",
    authStore = MemoryAuthStore(),       // default in-memory store
    lang = "en-US",                      // sent as Accept-Language
    httpClient = null,                   // optional custom OkHttpClient
    json = defaultJson,                  // lenient + ignoreUnknownKeys
)
```

Useful client properties and helpers:

```kotlin
pb.baseUrl                       // mutable base url
pb.authStore                     // AuthStore
pb.buildUrl("/api/health")       // joins baseUrl and path safely (keeps path prefixes)
pb.buildUrl("/api/logs", mapOf("perPage" to 10))
pb.filter("title = {:title}", mapOf("title" to "O'Reilly"))
pb.send("/api/custom", SendOptions(method = "POST", body = mapOf("hello" to "world"), query = mapOf("a" to 1)))
pb.beforeSend = { url, options -> BeforeSendResult(url = url, options = options) }
pb.afterSend = { url, status, data, options -> data }
```

## Auth store

`pb.authStore` holds the current token and record and notifies listeners when they change:

```kotlin
val token: String = pb.authStore.token
val record: RecordModel? = pb.authStore.record
val valid: Boolean = pb.authStore.isValid       // checks JWT exp
val superuser: Boolean = pb.authStore.isSuperuser

val unsubscribe = pb.authStore.onChange { newToken, newRecord ->
    println("Auth changed: ${newRecord?.id}")
}
// later
unsubscribe()

pb.authStore.save(token, record)
pb.authStore.clear()
```

- `MemoryAuthStore` is the default.
- `AsyncAuthStore(save, initial = null, clear = null)` persists the JSON state through async callbacks (see Android
  notes above).

## Records (`pb.collection(name)`)

```kotlin
val posts = pb.collection("posts")

// List with pagination and options
val page = posts.getList(
    page = 1,
    perPage = 30,
    options = ListOptions(
        filter = pb.filter("published = true && title ~ {:q}", mapOf("q" to "kotlin")),
        sort = "-created",
        expand = "author",
        fields = "id,title,created,expand.author.name",
        skipTotal = false,
        query = mapOf("custom" to "value"), // extra query parameters
        headers = mapOf("X-Trace" to "1"),
    ),
)

// Fetch all pages (batch defaults to 1000)
val all = posts.getFullList(batch = 500, options = ListOptions(sort = "title"))
// or: posts.getFullList(ListOptions(sort = "title", batch = 500))

// First matching record (throws a 404 ClientException when none match)
val first = posts.getFirstListItem(pb.filter("slug = {:slug}", mapOf("slug" to "hello")))

// Single record, create, update, delete
val one = posts.getOne("RECORD_ID", RecordOptions(expand = "author", fields = "id,title"))
val created = posts.create(body = mapOf("title" to "Hello", "count" to 1))
val updated = posts.update("RECORD_ID", mapOf("title" to "Updated"))
val deleted: Boolean = posts.delete("RECORD_ID")

// Create/update with file uploads
val withFile = posts.create(
    body = mapOf("title" to "With attachment", "tags" to listOf("a", "b")),
    files = listOf(FileUpload("attachment", "notes.txt", "hello".toByteArray(), "text/plain")),
)
```

`RecordModel` wraps the raw JSON object:

```kotlin
val record: RecordModel = posts.getOne("RECORD_ID")
record.id
record.collectionId
record.collectionName
record.expand
record.getString("title")
record.getInt("count")
record.getDouble("rating")
record.getBoolean("published")
record.getStringList("tags")
record.get<MyField>("metadata")          // decoded with kotlinx.serialization
record.toJson()                         // JsonObject
val typed: MyRecord = record.decode()   // @Serializable class for the whole record
```

## Authentication

```kotlin
val users = pb.collection("users")

val methods = users.listAuthMethods()
println(methods.password.enabled)
println(methods.oauth2.providers.map { it.name })

// Password auth
val auth = users.authWithPassword(identity = "user@example.com", password = "secret")
// Successful auth updates pb.authStore automatically

// OAuth2 code flow
val oauth = users.authWithOAuth2Code(
    provider = "google",
    code = "CODE",
    codeVerifier = "VERIFIER",
    redirectUrl = "https://example.com/redirect",
    createData = mapOf("email" to "user@example.com"),
)

// OTP flow
val otp = users.requestOTP("user@example.com")
val otpAuth = users.authWithOTP(otp.otpId, "123456")

// Refresh the current auth token
val refreshed = users.authRefresh()

// Password reset / verification / email change
users.requestPasswordReset("user@example.com")
users.confirmPasswordReset(token = "TOKEN", password = "newpass", passwordConfirm = "newpass")
users.requestVerification("user@example.com")
users.confirmVerification("TOKEN")
users.requestEmailChange("new@example.com")
users.confirmEmailChange(token = "TOKEN", password = "secret")

// Impersonate a record (superuser only). Returns a new client with the token in its memory store.
val impersonatedClient: Coronet = pb.collection("users").impersonate("RECORD_ID", duration = 3600)
```

### Anonymous auth (Coronet extension)

Coronet can sign in anonymous users on an auth collection (started with `--anonymousAuth=users` in the reference
setup):

```kotlin
val guest = Coronet("https://example.com")
val anonymous = guest.authAnonymous(collection = "users") // or guest.collection("users").authAnonymous()
println(anonymous.record.id)                                // anonymous record id
println(anonymous.record.getBoolean("anonymous"))

// Later upgrade the anonymous record to a real email/password account:
val upgraded = guest.upgradeAnonymous(
    email = "guest@example.com",
    password = "secret123",
    passwordConfirm = "secret123",
    collection = "users",
)
// Or call guest.collection("users").upgradeAnonymous(...)
```

These methods are Coronet extensions; against PocketBase use the regular auth flows.

## Realtime

Realtime subscriptions use Server-Sent Events (SSE) and automatically reconnect/resubscribe.

```kotlin
val posts = pb.collection("posts")

// Subscribe to all records in the collection (or pass a specific record id as topic)
val unsubscribe: UnsubscribeFunc = posts.subscribe("*") { event ->
    when (event.action) {
        "create" -> println("Created ${event.record.id}")
        "update" -> println("Updated ${event.record.id}")
        "delete" -> println("Deleted ${event.record.id}")
    }
}

// With subscription options (filter, fields, expand, headers)
val unsubscribeFiltered = posts.subscribe(
    topic = "*",
    options = SendOptions(
        query = mapOf("filter" to "status = 'published'", "fields" to "id,title"),
        headers = mapOf("X-Client" to "kotlin"),
    ),
) { event ->
    println(event.record.getString("title"))
}

// Later: cancel one subscription, or all subscriptions for the collection/client
unsubscribe()
posts.unsubscribe()                 // unsubscribe all topics of this collection
posts.unsubscribe("RECORD_ID")      // unsubscribe a specific topic

// Low-level realtime service (raw JsonElement listener)
val rawUnsub = pb.realtime.subscribe("posts/*") { element ->
    println(element)
}
pb.realtime.isConnected
pb.realtime.onDisconnect = { activeSubscriptions ->
    println("Disconnected with active subscriptions: $activeSubscriptions")
}
pb.realtime.unsubscribe("posts/*")
pb.realtime.unsubscribe()           // all
```

The realtime client sends `PB_CONNECT` handling, `POST /api/realtime` subscription state, re-POSTs on auth store
changes, and reconnects with backoff.

## Files

```kotlin
val record = pb.collection("posts").getOne("RECORD_ID")
val filename = record.getString("attachment")

// Build a file URL (thumb/download/token are optional)
val url = pb.files.getURL(record, filename)
val thumbUrl = pb.files.getURL(record, filename, thumb = "100x100")
val downloadUrl = pb.files.getURL(record, filename, download = true)
val tokenizedUrl = pb.files.getURL(record, filename, token = privateToken)

// Request a private file access token for the current auth record
val privateToken: String = pb.files.getToken()

// Upload files via record create/update using FileUpload
val fileRecord = pb.collection("posts").create(
    body = mapOf("title" to "Photo"),
    files = listOf(FileUpload("photo", "photo.jpg", jpegBytes, "image/jpeg")),
)
```

## Batch

Batch requests are sent transactionally to `POST /api/batch`.

```kotlin
val batch = pb.createBatch()
batch.collection("posts").create(mapOf("title" to "First"))
batch.collection("posts").update("RECORD_ID", mapOf("title" to "Updated"))
batch.collection("posts").upsert(mapOf("id" to "RECORD_ID", "title" to "Upserted"))
batch.collection("posts").delete("OTHER_RECORD_ID")

val results = batch.send()
results.forEach { result ->
    println("${result.status}: ${result.body}")
}
```

When a batched request includes files, the SDK encodes them as `requests.N.field` multipart parts with the JSON
payload in `@jsonPayload`, matching the official SDKs.

## Admin services

Admin endpoints require a superuser token (`pb.collection("_superusers").authWithPassword(...)`). The SDK methods
send the current `pb.authStore.token` as `Authorization`.

### Collections (`pb.collections`)

```kotlin
val collectionsPage = pb.collections.getList(1, 30, ListOptions(sort = "name"))
val collections = pb.collections.getFullList(batch = 100, options = ListOptions(filter = "type = 'base'"))
val usersCollection = pb.collections.getOne("users")
val scaffolds = pb.collections.getScaffolds() // Map<String, CollectionModel>: base, auth, view

val created = pb.collections.create(
    mapOf(
        "name" to "notes",
        "type" to "base",
        "listRule" to "",
        "viewRule" to "",
        "createRule" to "",
        "updateRule" to "",
        "deleteRule" to "",
        "fields" to listOf(
            mapOf("name" to "title", "type" to "text", "required" to true),
            mapOf("name" to "done", "type" to "bool"),
        ),
    ),
)
val updated = pb.collections.update(created.id, mapOf("listRule" to null))
val truncated: Boolean = pb.collections.truncate("notes") // delete all records in the collection
val deleted: Boolean = pb.collections.delete(created.id)

// Import a collections configuration (maps or CollectionModel instances)
pb.collections.`import`(
    collections = listOf(
        mapOf("name" to "tags", "type" to "base"),
    ),
    deleteMissing = false,
)
```

### Settings (`pb.settings`)

```kotlin
val settings = pb.settings.getAll()
val updated = pb.settings.update(mapOf("meta" to mapOf("appName" to "My App")))

// S3 filesystem test: filesystem is "storage" (default) or "backups"
pb.settings.testS3("storage")

// Test email: collection, recipient, template ("verification", "password-reset", "email-change", "otp", "login-alert")
pb.settings.testEmail("users", "test@example.com", "verification")

val secret = pb.settings.generateAppleClientSecret(
    clientId = "com.example.web",
    teamId = "1234567890",
    keyId = "1234567891",
    privateKey = "-----BEGIN PRIVATE KEY-----\n...\n-----END PRIVATE KEY-----",
    duration = 3600,
)
println(secret.secret)
```

### Logs (`pb.logs`)

```kotlin
val logs = pb.logs.getList(
    page = 1,
    perPage = 30,
    options = ListOptions(filter = "data.status>=400", sort = "-created", fields = "id,created,level,message"),
)
logs.items.forEach { log ->
    println("${log.created} [${log.level}] ${log.message}")
}

val log = pb.logs.getOne("LOG_ID")
val stats = pb.logs.getStats()                                  // List<HourlyStats>
val errorStats = pb.logs.getStats(filter = "level>=8")         // optional filter overload
```

### Backups (`pb.backups`)

```kotlin
val backups = pb.backups.getFullList()
val created: Boolean = pb.backups.create("my_backup.zip")

// Upload an existing backup (multipart field must be "file", MIME type application/zip)
val uploaded = pb.backups.upload(
    FileUpload("file", "existing_backup.zip", zipBytes, "application/zip"),
)

// Download URL using a superuser file token (pb.files.getToken())
val downloadUrl = pb.backups.getDownloadURL(token = pb.files.getToken(), key = "my_backup.zip")

// Restore (server restarts/restores asynchronously) and delete
val restored: Boolean = pb.backups.restore("my_backup.zip")
val deleted: Boolean = pb.backups.delete("my_backup.zip")
```

### Crons (`pb.crons`)

```kotlin
val jobs = pb.crons.getFullList()
jobs.forEach { println("${it.id}: ${it.expression}") }
val ran: Boolean = pb.crons.run("__pbLogsCleanup__")
```

### Health (`pb.health`)

```kotlin
val health = pb.health.check()
println("${health.code} ${health.message} ${health.data}")
```

### SQL (`pb.sql`)

Superuser-only raw SQL execution against `POST /api/sql`:

```kotlin
val result = pb.sql.run("SELECT id, title FROM posts LIMIT 5")
println(result.execTime)
println(result.affectedRows)
result.columns.forEach { println("${it.name}:${it.type} nullable=${it.nullable}") }
result.rows.forEach { row -> println(row.joinToString(" | ")) }

val write = pb.sql.run("UPDATE posts SET published = 1")
println("Updated ${write.affectedRows} rows")
```

## Raw requests and filtering escape hatch

```kotlin
val response: JsonElement = pb.send(
    "/api/collections/posts/records",
    SendOptions(
        method = "GET",
        query = mapOf("page" to 1, "perPage" to 10, "sort" to "-created"),
        headers = mapOf("X-Custom" to "value"),
    ),
)
val raw = pb.send("/api/health")
val data = pb.send("/api/collections/posts/records", SendOptions(method = "POST", body = mapOf("title" to "Hello")))
```

`pb.filter(raw, params)` replaces `{:name}` placeholders using the same escaping rules as the official JS SDK
(strings are single-quoted and `'` is escaped as `\'`, dates are formatted as UTC `YYYY-MM-DD HH:MM:SS.SSSZ`, and
other values use JSON encoding).

`pb.send` accepts `body` as a `Map`, `JsonElement`, `String`, or `ByteArray`; `files` as a list of `FileUpload` makes
it a multipart request.

## Errors

Failed requests throw `ClientException`, mirroring the JS SDK's `ClientResponseError`:

```kotlin
import io.github.nimcoronet.sdk.ClientException
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

try {
    pb.collection("posts").create(mapOf("title" to ""))
} catch (e: ClientException) {
    println(e.message)          // server message or transport error message
    println(e.url)
    println(e.status)           // HTTP status, 0 for transport failures
    println(e.response)         // parsed JsonObject response
    println(e.data)             // field errors (response["data"])
    println(e.isAbort)          // true when cancelled
    println(e.originalError)    // underlying exception, if any

    val titleError = e.data["title"]?.jsonObject?.get("code")?.jsonPrimitive?.content
    if (e.status == 400 && titleError == "validation_required") {
        // handle validation error
    }
}
```

## Multi-tenant base URLs

The client preserves any subdomain or path prefix in `baseUrl`, so Coronet multi-tenancy works without special
configuration:

```kotlin
// Subdomain routing
val acme = Coronet("https://acme.example.com")

// Path prefix routing: every endpoint is requested under /t/acme/...
val acmeByPath = Coronet("https://example.com/t/acme")
acmeByPath.buildUrl("/api/health") // https://example.com/t/acme/api/health
acmeByPath.collection("posts").getList()

// Changing the base URL later is also supported
val tenant = Coronet("https://example.com")
tenant.baseUrl = "https://example.com/t/other"
```

## Compatibility

- Works against **PocketBase v0.23+** and **Coronet** servers using the same API surface.
- All requests use standard PocketBase paths (`/api/collections/...`, `/api/realtime`, `/api/files/...`,
  `/api/batch`, `/api/settings`, `/api/logs`, `/api/backups`, `/api/crons`, `/api/health`, `/api/sql`).
- Anonymous auth (`authAnonymous`, `upgradeAnonymous`) is a Coronet extension.
- Admin endpoints (collections, settings, logs, backups, crons, sql, superuser health details) require a superuser
  token.
- The library targets Kotlin/JVM 11 for Android and server-side use.

## Tests and development

Unit tests use OkHttp `MockWebServer` and run without a server:

```bash
./gradlew test
```

Integration tests are tagged `integration` and skipped unless `CORONET_URL` / `POCKETBASE_URL` are set. The
`scripts/integration.sh` helper starts fresh Coronet and reference PocketBase instances on free ports in `8600-8649`,
creates superusers, runs the integration tests against both, and stops both servers:

```bash
CORONET_BIN=../nimbase/tmp/coronet-dev \
PB_BIN=../nimbase/tmp/pocketbase-ref \
./scripts/integration.sh
```

Build and publish locally for JitPack-style verification:

```bash
./gradlew build publishToMavenLocal
```
