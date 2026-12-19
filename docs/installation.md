# Installation

The SDK is published through JitPack as `com.github.nimcoronet:kotlin-sdk:<tag>`. Replace `0.1.0` in the examples
below with the desired release tag.

## Gradle (Kotlin DSL)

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

## Gradle (Groovy)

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

The SDK brings in the following dependencies transitively:

- `kotlinx-coroutines-core`
- `kotlinx-serialization-json`
- `okhttp`
- `okhttp-sse`

If you deserialize records into your own `@Serializable` classes, apply the Kotlin serialization plugin in your
module as usual.

## Requirements

- Kotlin/JVM with Java 11 bytecode; usable on JVM 11+ and Android minSdk levels that support Java 11 APIs.
- A working HTTP connection to the Coronet or PocketBase v0.23+ server.

## Android notes

1. Add the internet permission to `AndroidManifest.xml`:

   ```xml
   <uses-permission android:name="android.permission.INTERNET" />
   ```

2. All network calls are `suspend` functions. Call them from a coroutine scope such as `viewModelScope` or
   `lifecycleScope`; OkHttp performs the actual I/O asynchronously, so no extra `Dispatchers.IO` is required.

3. Persist auth state between launches with `AsyncAuthStore`. It stores the JSON payload
   `{"token": "...", "record": {...}}` through your `suspend` callback and replays writes in order.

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
   `AsyncAuthStore` also offers a `suspend fun flush()` if you need to wait until queued writes have finished.

See [Authentication](auth.md) for the full auth store API.
