# Anonymous auth (Coronet extension)

Coronet can sign in anonymous users on an auth collection. The SDK exposes this extension as `authAnonymous` and
`upgradeAnonymous`, both as functions on `Coronet` and as methods on the collection's `RecordService`.

!!! note "Coronet only"
    These methods call Coronet's `/api/collections/{collection}/auth-anonymous` and
    `/api/collections/{collection}/upgrade-anonymous` endpoints. They are not part of PocketBase; use the regular
    auth flows when targeting PocketBase.

## Server-side requirements

Enable anonymous auth on the server for the target auth collections, for example by starting Coronet with
`--anonymousAuth=users`. The collection must be an auth collection and must not use MFA. See the
[Coronet anonymous auth guide](https://nimcoronet.github.io/coronet/wiki/concepts/anonymous-auth/) for the CLI
options, the added `anonymous` field and the cleanup behaviour.

## Sign in anonymously

```kotlin
val guest = Coronet("https://example.com")

// Client extension (defaults to collection = "users")
val anonymous = guest.authAnonymous(collection = "users")
println(anonymous.record.id)
println(anonymous.record.getBoolean("anonymous"))

// Or via the collection service
val anonymousViaService = guest.collection("users").authAnonymous()
```

Both calls send `POST /api/collections/{collection}/auth-anonymous` and return a `RecordAuthResponse`. On success,
the token and anonymous record are saved to `guest.authStore` just like any other sign-in, so subsequent requests
authenticate as the anonymous record. The methods are suspend functions and accept a trailing
`options: RecordOptions = RecordOptions()`.

## Upgrade to email/password

Later, upgrade the anonymous record to a real email/password account:

```kotlin
val upgraded = guest.upgradeAnonymous(
    email = "guest@example.com",
    password = "secret123",
    passwordConfirm = "secret123",
    collection = "users",
)
println(upgraded.record.id)
println(upgraded.record.getBoolean("anonymous"))

// Or through the collection service
val upgradedViaService = guest.collection("users").upgradeAnonymous(
    email = "guest@example.com",
    password = "secret123",
    passwordConfirm = "secret123",
)
```

`upgradeAnonymous` sends `POST /api/collections/{collection}/upgrade-anonymous` with the email/password fields and
updates the client's auth store with the returned token and upgraded record. The signed-in anonymous record is
upgraded in place, keeping its record id and data.

## Notes

- Use one `Coronet` client per anonymous session; the auth token is stored on the client's `authStore`.
- If you persist the anonymous session across app launches, pass an `AsyncAuthStore` (see
  [Authentication](auth.md#asyncauthstore)) so the anonymous token and record are restored.
- The collection defaults to `"users"` on the `Coronet` extension functions; pass `collection = "..."` for other
  auth collections.
