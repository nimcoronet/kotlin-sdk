# Coronet Kotlin SDK

A Kotlin/JVM client SDK for [Coronet](https://github.com/nimcoronet/coronet) that also works unchanged against
[PocketBase](https://pocketbase.io) v0.23+ servers. The library targets Java 11 bytecode, so it can be used from
Android apps as well as server-side Kotlin. It mirrors the naming and behaviour of the official PocketBase JS and
Dart SDKs: records and authentication, realtime SSE subscriptions, files, batch requests, admin services and the
raw request/filter escape hatches.

- Package: `io.github.nimcoronet.sdk`
- Distribution: JitPack (`com.github.nimcoronet:kotlin-sdk:<tag>`)
- License: [MIT](https://github.com/nimcoronet/kotlin-sdk/blob/main/LICENSE)

## Compatibility

| Server | Status |
| --- | --- |
| PocketBase v0.23+ | Supported using standard PocketBase API paths |
| Coronet | Supported, including the anonymous auth and multi-tenancy extensions |
| JVM | Java 11+ (Android-compatible bytecode) |

!!! note "Coronet extensions"
    `authAnonymous()` and `upgradeAnonymous()` are Coronet-only extensions. Against PocketBase, use the regular
    authentication flows. Multi-tenant base URLs (subdomains or `/t/<slug>` path prefixes) work with any server that
    routes requests that way; the client preserves the prefix automatically.

## Installation

Add JitPack to your repositories and depend on the SDK:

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

See [Installation](installation.md) for the Groovy snippet, Android notes and persistence setup.

## Quick start

```kotlin
import io.github.nimcoronet.sdk.*
import kotlinx.coroutines.launch

val pb = Coronet("https://example.com") // typealias PocketBase = Coronet is also available
val users = pb.collection("users")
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

suspend fun signIn(email: String, password: String) {
    val auth = users.authWithPassword(email, password) // updates pb.authStore automatically
    println("Signed in as ${auth.record.getString("email")}")
}
```

## Documentation

- [Installation](installation.md) — JitPack, Android and persistence notes
- [Client](client.md) — options, URL building, filtering, hooks and errors
- [Authentication](auth.md) — auth stores, password/OTP/OAuth2/MFA flows and account actions
- [Anonymous auth](anonymous-auth.md) — Coronet's anonymous sign-in and upgrade flow
- [Records](records.md) — CRUD, list options, filters and typed decoding
- [Realtime](realtime.md) — SSE subscriptions, reconnects and auth resubscription
- [Files](files.md) — file URLs, tokens and multipart uploads
- [Batch](batch.md) — transactional multi-request batches
- [Admin services](admin.md) — collections, settings, logs, backups, crons, health and SQL
- [Multi-tenancy](multi-tenancy.md) — subdomain and path-prefix base URLs
- [Testing](testing.md) — unit and integration test suites
- [Changelog](changelog.md) — release history

## Related links

- [Coronet repository](https://github.com/nimcoronet/coronet)
- [Coronet documentation](https://nimcoronet.github.io/coronet/)
- [Coronet anonymous auth](https://nimcoronet.github.io/coronet/wiki/concepts/anonymous-auth/)
- [Coronet multi-tenancy](https://nimcoronet.github.io/coronet/wiki/concepts/multi-tenancy/)
- [Coronet type generation](https://nimcoronet.github.io/coronet/wiki/library/typegen/)
- [Kotlin SDK source](https://github.com/nimcoronet/kotlin-sdk)
