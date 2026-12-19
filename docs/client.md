# Client

The main entry point is `Coronet`, with `typealias PocketBase = Coronet` kept for PocketBase naming.

```kotlin
val pb = Coronet("https://example.com")
// or
val pb = PocketBase("https://example.com")
```

## Constructor options

```kotlin
val pb = Coronet(
    baseUrl = "https://example.com",
    authStore = MemoryAuthStore(), // default in-memory store
    lang = "en-US",                // sent as Accept-Language
    httpClient = null,             // optional custom OkHttpClient
    json = defaultJson,            // lenient + ignoreUnknownKeys
)
```

| Parameter | Default | Description |
| --- | --- | --- |
| `baseUrl` | — | Server URL; may include a subdomain or path prefix such as `https://example.com/t/acme` |
| `authStore` | `MemoryAuthStore()` | Auth store holding the token and record |
| `lang` | `"en-US"` | Value sent in the `Accept-Language` header |
| `httpClient` | built `OkHttpClient` | Optional custom OkHttp client |
| `json` | `defaultJson` | `Json` instance used to encode and decode payloads |

`baseUrl` is a mutable `var`; `baseURL` is a read-only legacy alias. `lang`, `authStore` and `json` are public
properties on the client.

## Services and helpers

```kotlin
pb.collection("posts")        // RecordService, cached per collection id/name
pb.admins                     // alias for collection("_superusers")
pb.collections                // CollectionService
pb.settings                   // SettingsService
pb.logs                       // LogService
pb.backups                    // BackupService
pb.crons                      // CronService
pb.health                     // HealthService
pb.sql                        // SqlService
pb.files                      // FileService
pb.realtime                   // RealtimeService
pb.createBatch()              // BatchService builder
```

## URL building

```kotlin
pb.buildUrl("/api/health")                         // https://example.com/api/health
pb.buildUrl("/api/logs", mapOf("perPage" to 10))   // adds serialized query params
```

`buildUrl(path)` joins `baseUrl` and `path` while preserving path prefixes. `buildUrl(path, query)` additionally
serializes query parameters using the same rules as the official SDKs (null values are skipped, arrays repeat the
key, dates are formatted as UTC `YYYY-MM-DD HH:MM:SS.SSSZ`, nested objects/arrays are JSON-encoded).
`buildURL(path)` is a legacy alias for `buildUrl(path)`.

## Filtering

`pb.filter(raw, params)` replaces `{:name}` placeholders using the same escaping rules as the official JS SDK:

```kotlin
val filter = pb.filter(
    "title ~ {:q} && created > {:d}",
    mapOf("q" to "O'Reilly", "d" to someDate),
)
```

- Strings are wrapped in single quotes and `'` is escaped as `\'`.
- `null` becomes `null`.
- Booleans and numbers are unquoted.
- `java.util.Date` and `java.time.Instant` become UTC `'YYYY-MM-DD HH:MM:SS.SSSZ'` strings.
- Other values are JSON-encoded, wrapped in single quotes, with `'` escaped.

## Raw requests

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
val data = pb.send(
    "/api/collections/posts/records",
    SendOptions(method = "POST", body = mapOf("title" to "Hello")),
)
```

`SendOptions` has `method` (default `"GET"`), `body`, `query`, `headers` and `files`. `body` may be a `Map`, a
`JsonElement`, a `String`, or a `ByteArray`; `files` is a list of `FileUpload` and makes the request multipart.

The client automatically sends:

- `Content-Type: application/json` unless you provide a different value or send multipart.
- `Accept-Language: <lang>` unless already set.
- `Authorization: <authStore.token>` when a token is present and no `Authorization` header is set.

## Hooks

```kotlin
pb.beforeSend = { url, options -> BeforeSendResult(url = url, options = options) }
pb.afterSend = { url, status, data, options -> data }
```

- `beforeSend` is a `suspend (url: String, options: SendOptions) -> BeforeSendResult?`. Return a
  `BeforeSendResult` to replace the URL and/or request options; return `null` to leave them unchanged.
- `afterSend` is a `suspend (url: String, status: Int, data: JsonElement, options: SendOptions) -> JsonElement`.
  It runs after the response body is parsed and before error-status handling; the returned value replaces the
  parsed data.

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

| Property | Type | Description |
| --- | --- | --- |
| `url` | `String` | Request URL (or locally built URL for synthetic errors) |
| `status` | `Int` | HTTP status, or `0` for transport failures |
| `response` | `JsonObject` | Parsed error response |
| `data` | `JsonObject` | Field-level validation errors (`response["data"]`) |
| `isAbort` | `Boolean` | True when the request was cancelled/aborted |
| `originalError` | `Throwable?` | Underlying exception, if any |

The top-level functions `getTokenPayload(token)` and `isTokenExpired(token, thresholdSeconds)` are also public.
