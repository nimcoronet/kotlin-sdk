# Coronet Kotlin SDK

A Kotlin/JVM client SDK for [Coronet](https://github.com/nimcoronet/coronet) that also works unchanged against
[PocketBase](https://pocketbase.io) v0.23+ servers. It targets Java 11 bytecode for use from Android apps and
server-side Kotlin, and covers records, authentication, realtime SSE subscriptions, files, batch requests, admin
services, filtering and raw requests with API naming that mirrors the official PocketBase SDKs.

## Installation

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

```groovy
// Groovy
repositories {
    maven { url 'https://jitpack.io' }
}
dependencies {
    implementation 'com.github.nimcoronet:kotlin-sdk:0.1.0'
}
```

## Quick start

```kotlin
import io.github.nimcoronet.sdk.*

val pb = Coronet("https://example.com") // typealias PocketBase = Coronet is also available

suspend fun demo() {
    val users = pb.collection("users")
    val posts = pb.collection("posts")

    val auth = users.authWithPassword("user@example.com", "secret") // updates pb.authStore
    println("Signed in as ${auth.record.getString("email")}")

    val page = posts.getList(
        page = 1,
        perPage = 20,
        options = ListOptions(
            filter = pb.filter("title ~ {:q}", mapOf("q" to "kotlin")),
            sort = "-created",
            expand = "author",
        ),
    )
    page.items.forEach { println("${it.id}: ${it.getString("title")}") }

    val created = posts.create(mapOf("title" to "Hello from Kotlin"))
    println(created.id)
}
```

## Documentation

Full guides and examples are on the documentation site: **<https://nimcoronet.github.io/kotlin-sdk/>**.

- [Coronet](https://github.com/nimcoronet/coronet) and its [documentation](https://nimcoronet.github.io/coronet/)
- [Changelog](CHANGELOG.md)
- [MIT License](LICENSE)
