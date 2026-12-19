# Multi-tenancy

Coronet can serve multiple tenants from either subdomains or a path prefix such as `/t/<slug>`. The Kotlin SDK
preserves any subdomain or path prefix in `baseUrl`, so multi-tenancy works without special configuration.

## Subdomain routing

```kotlin
val acme = Coronet("https://acme.example.com")
val globex = Coronet("https://globex.example.com")
```

Each client sends all requests to its own host, so its auth store, realtime connection and cached collection
services are naturally isolated.

## Path prefix routing

```kotlin
val acme = Coronet("https://example.com/t/acme")

acme.buildUrl("/api/health") // https://example.com/t/acme/api/health
acme.collection("posts").getList()
```

Every endpoint is requested under `/t/acme/...`: records, auth, realtime (`GET /t/acme/api/realtime`), files, batch
and admin services all go through the client's `buildUrl`, which joins the prefix and the endpoint path safely.

## Changing the base URL

`baseUrl` is mutable, so a client can be pointed at another tenant later:

```kotlin
val tenant = Coronet("https://example.com")
tenant.baseUrl = "https://example.com/t/other"
tenant.collection("posts").getList()
```

Changing `baseUrl` only affects subsequent requests; it does not swap the auth store or stored realtime
subscriptions. When tenants have separate users, prefer one client per tenant.

## One client per tenant

Use a separate `Coronet` instance for each tenant, each with its own `AuthStore` (and its own `AsyncAuthStore`
persistence key on Android when you persist sessions):

```kotlin
class TenantClients {
    private val clients = mutableMapOf<String, Coronet>()

    fun forTenant(slug: String): Coronet = clients.getOrPut(slug) {
        Coronet("https://example.com/t/$slug")
    }
}
```

This keeps auth tokens, auth listeners, realtime subscriptions and any request hooks from leaking between tenants.
If you need client-side tenant resolution on the server, Coronet identifies the tenant from the request host or the
`/t/<slug>` prefix; see the
[Coronet multi-tenancy guide](https://nimcoronet.github.io/coronet/wiki/concepts/multi-tenancy/).
