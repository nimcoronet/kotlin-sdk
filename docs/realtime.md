# Realtime

Realtime subscriptions use Server-Sent Events (SSE) over `okhttp-sse`. The client opens `GET /api/realtime`, waits
for the `PB_CONNECT` event (which carries the SSE event id / `clientId`), then posts the current subscriptions to
`POST /api/realtime`. It automatically reconnects with backoff, resubscribes, and re-posts subscriptions when the
auth store token changes.

## Collection subscriptions

`RecordService.subscribe` listens for record events in a collection. The topic is `"*"` for all records or a
specific record id:

```kotlin
val posts = pb.collection("posts")

val unsubscribe: UnsubscribeFunc = posts.subscribe("*") { event ->
    when (event.action) {
        "create" -> println("Created ${event.record.id}")
        "update" -> println("Updated ${event.record.id}")
        "delete" -> println("Deleted ${event.record.id}")
    }
}

// Later, from a coroutine: cancel this subscription
unsubscribe()
```

Each event is a `RecordSubscriptionEvent(action, record)` where `action` is `"create"`, `"update"` or `"delete"`
and `record` is a `RecordModel`.

### Subscription options

`posts.subscribe(topic = "*", options = SendOptions(...), listener)` forwards `query` and `headers` as subscription
options. The SDK encodes them into the subscription key as a JSON `?options=` query parameter, matching the JS SDK:

```kotlin
val unsubscribeFiltered = posts.subscribe(
    topic = "*",
    options = SendOptions(
        query = mapOf("filter" to "status = 'published'", "fields" to "id,title"),
        headers = mapOf("X-Client" to "kotlin"),
    ),
) { event ->
    println(event.record.getString("title"))
}
```

### Unsubscribing

`UnsubscribeFunc` is `suspend () -> Unit`, so call it from a coroutine. Collection-level unsubscribe helpers are
suspend functions too:

```kotlin
unsubscribe()                      // cancel one subscription
posts.unsubscribe()                // unsubscribe all topics of this collection
posts.unsubscribe("RECORD_ID")     // unsubscribe a specific topic
```

## Low-level realtime service

For raw listeners or topics outside a collection, use `pb.realtime`:

```kotlin
// Raw JSON element listener
val rawUnsub = pb.realtime.subscribe("posts/*") { element ->
    println(element)
}

val connected: Boolean = pb.realtime.isConnected
val clientId: String = pb.realtime.clientId

pb.realtime.onDisconnect = { activeSubscriptions ->
    println("Disconnected with active subscriptions: $activeSubscriptions")
}

rawUnsub()
pb.realtime.unsubscribe("posts/*")
pb.realtime.unsubscribe()          // all
pb.realtime.unsubscribeByPrefix("posts")
```

- `pb.realtime.subscribe(topic, options = SendOptions(), listener)` is a `suspend` function returning an
  `UnsubscribeFunc`. Empty topics throw `IllegalArgumentException`.
- `pb.realtime.unsubscribe(topic: String? = null)` removes all listeners for a topic (including option variants) or
  all subscriptions when the topic is null/blank.
- `pb.realtime.unsubscribeByPrefix(prefix)` removes subscriptions whose key starts with the prefix.
- `pb.realtime.isConnected` reports whether the SSE connection is established and the `PB_CONNECT` handshake has
  completed; `clientId` is the current connection client id.
- `onDisconnect` receives the active subscription keys when the connection is closed.

## Connection lifecycle

- **Handshake:** `GET /api/realtime` with `Accept: text/event-stream`; the server emits a `PB_CONNECT` event whose
  event id (or `clientId` field in the data) becomes the connection client id. The client then submits
  `{"clientId": "...", "subscriptions": [...]}` to `POST /api/realtime`.
- **Reconnect:** On network or server errors the client disconnects, waits with a backoff (`200`, `300`, `500`,
  `1000`, `1200`, `1500`, then `2000` ms), reconnects and resubmits all current subscriptions.
- **Auth changes:** When `pb.authStore` changes its token, active subscriptions are re-posted with the new
  `Authorization` header.
- **Connect timeout:** A connection attempt that does not receive `PB_CONNECT` within 15 seconds is treated as a
  failure.
- **Initial connect errors:** If the first connection fails before any subscriptions are established, pending
  `subscribe` calls fail with `ClientException`.
