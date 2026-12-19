# Authentication

Every record operation is exposed through `pb.collection(name)`. Successful auth calls save the returned token and
record to `pb.authStore` automatically, matching the official SDK semantics.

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

- `isValid` checks the token's JWT `exp` claim; an empty or malformed token is invalid.
- `isSuperuser` is true for an `auth` token whose record belongs to `_superusers` (or whose token `collectionId`
  is the `_superusers` collection id when no record is stored).
- `onChange(listener)` returns an unsubscribe function. An overload
  `onChange(listener, fireImmediately = true)` invokes the listener immediately with the current state.
- `AuthStore` is an open class; `MemoryAuthStore(initialToken = "", initialRecord = null)` is the default in-memory
  implementation.

### AsyncAuthStore

`AsyncAuthStore(save, initial = null, clear = null)` persists the JSON payload `{"token": "...", "record": {...}}`
through suspend callbacks and queues writes in order. When `clear` is omitted, `clear()` persists an empty string
through `save`. `suspend fun flush()` waits until every previously queued persistence write has completed.

=== "SharedPreferences"

```kotlin
val prefs = context.getSharedPreferences("coronet", Context.MODE_PRIVATE)

val authStore = AsyncAuthStore(
    save = { json -> prefs.edit().putString("pb_auth", json).apply() },
    initial = prefs.getString("pb_auth", null),
    clear = { prefs.edit().remove("pb_auth").apply() },
)
val pb = Coronet("https://example.com", authStore = authStore)
```

=== "DataStore"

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

## Auth methods

```kotlin
val users = pb.collection("users")

val methods = users.listAuthMethods()
println(methods.mfa.enabled)
println(methods.otp.enabled)
println(methods.password.enabled)
println(methods.password.identityFields)
println(methods.oauth2.enabled)
println(methods.oauth2.providers.map { it.name })
```

`listAuthMethods(options: RecordOptions = RecordOptions())` requests the `mfa,otp,password,oauth2` fields by default
unless you supply your own `fields`. Each OAuth2 provider entry exposes `name`, `displayName`, `state`, `authURL`,
`codeVerifier`, `codeChallenge` and `codeChallengeMethod` for building the browser redirect.

## Password auth

```kotlin
val auth = users.authWithPassword(identity = "user@example.com", password = "secret")
// Successful auth updates pb.authStore automatically

println(auth.token)
println(auth.record.id)
println(auth.meta) // optional JsonObject
```

Superusers sign in through the `_superusers` collection:

```kotlin
val superuser = pb.collection("_superusers").authWithPassword("admin@example.com", "1234567890")
```

## OAuth2 code flow

The SDK accepts the OAuth2 authorization code obtained by your platform redirect handler:

```kotlin
val oauth = users.authWithOAuth2Code(
    provider = "google",
    code = "CODE",
    codeVerifier = "VERIFIER",
    redirectUrl = "https://example.com/redirect",
    createData = mapOf("email" to "user@example.com"),
)
```

`createData` is optional (it is sent as the `createData` body field for new OAuth2 users) and `options` can supply
`expand`, `fields`, `query` and `headers`.

## OTP flow

```kotlin
val otp = users.requestOTP("user@example.com")   // OTPResponse(otpId = "...")
val otpAuth = users.authWithOTP(otp.otpId, "123456")
```

`requestOTP` returns an `OTPResponse`; pass its `otpId` together with the emailed OTP code to `authWithOTP`.
Successful `authWithOTP` saves the auth state.

## MFA flow

When MFA is enabled on the collection, the first auth call (password, OTP or OAuth2) responds with HTTP 401 and an
`mfaId` in the error body, which the SDK surfaces as a `ClientException`:

```kotlin
import io.github.nimcoronet.sdk.ClientException
import kotlinx.serialization.json.jsonPrimitive

var mfaId: String? = null
try {
    users.authWithPassword("user@example.com", "secret")
} catch (e: ClientException) {
    if (e.status == 401) {
        mfaId = e.response["mfaId"]?.jsonPrimitive?.content
    } else {
        throw e
    }
}
```

Complete the sign-in with a second, different auth method for the same record, passing `mfaId` as a query option:

```kotlin
if (mfaId != null) {
    val otp = users.requestOTP("user@example.com")
    val auth = users.authWithOTP(
        otpId = otp.otpId,
        password = "123456",
        options = RecordOptions(query = mapOf("mfaId" to mfaId)),
    )
    println("Signed in with MFA: ${auth.record.id}")
}
```

The same `RecordOptions(query = mapOf("mfaId" to mfaId))` works with `authWithPassword` or
`authWithOAuth2Code` when those are the second factor. `authRefresh()` does not require MFA.

## Refresh, verification, reset and email change

```kotlin
// Refresh the current auth token (also saves the updated token/record)
val refreshed = users.authRefresh()

// Password reset
users.requestPasswordReset("user@example.com")
users.confirmPasswordReset(
    passwordResetToken = "TOKEN",
    password = "newpass",
    passwordConfirm = "newpass",
)

// Email verification
users.requestVerification("user@example.com")
users.confirmVerification("TOKEN")

// Email change
users.requestEmailChange("new@example.com")
users.confirmEmailChange(emailChangeToken = "TOKEN", password = "secret")
```

Auth store side effects mirror the official SDK:

- `authRefresh()` and the successful login variants save the new token and record.
- `confirmVerification(token)` marks the stored record as `verified = true` when the token belongs to the current
  record and it was not already verified.
- `confirmEmailChange(token, password)` clears the auth store when the token belongs to the current record.
- `update(...)` merges the updated fields into the stored auth record when the updated record is the signed-in one.
- `delete(...)` clears the auth store when the deleted record is the signed-in one.

All methods accept a trailing `options: RecordOptions = RecordOptions()` parameter for `expand`, `fields`, `query`
and `headers`.

## Impersonate

Impersonation is a superuser-only operation that returns a new client configured with the impersonated token:

```kotlin
val impersonatedClient: Coronet = pb.collection("users").impersonate("RECORD_ID", duration = 3600)
println(impersonatedClient.authStore.record?.id)
```

The returned client shares the base URL, language, HTTP client and JSON configuration, and stores the token in its
own `MemoryAuthStore`. The duration is in seconds; the server applies its default when `duration = 0`.

## Token helpers

`getTokenPayload(token)` decodes the (unverified) JWT payload into a `JsonObject`, and
`isTokenExpired(token, thresholdSeconds = 0)` checks its `exp` claim. Both are public top-level functions in
`io.github.nimcoronet.sdk`.
