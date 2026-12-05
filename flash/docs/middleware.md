# Middleware, interceptors and CORS

## Middleware

```java
@FunctionalInterface
public interface Middleware {
    void handle(Exchange exchange, Next next) throws Exception;
}
```

A middleware runs around the whole exchange. Call `next.handle(exchange)` to continue, or return
without calling it to answer yourself. Throw an `HttpException` to refuse.

```java
Middleware auth = (exchange, next) -> {
    if (exchange.request().header("Authorization") == null) throw HttpException.unauthorized();
    next.handle(exchange);
};

Middleware timing = (exchange, next) -> {
    long start = System.nanoTime();
    next.handle(exchange);
    exchange.response().header("X-Time-Us", (System.nanoTime() - start) / 1_000);
};
```

`Exchange` gives `request()` and `response()`. A fixed response is written after the chain has
returned, so after `next` its headers and status can still change.

### Streams and duplex protocols

A duplex handler (SSE, gRPC, WebSocket) and a `Response.streaming` body run at the end of the chain,
right after the handler: when `next` returns, the exchange is over. A middleware that answers with a
stream without calling `next` has it run when that middleware returns. Whatever a middleware sets up
around `next`, a thread-local, a transaction, a lock, holds for the whole stream and is released
once:

```java
Middleware tenant = (exchange, next) -> {
    Tenant.set(exchange.request().header("X-Tenant"));
    try { next.handle(exchange); } finally { Tenant.clear(); }
};
```

Status and headers precede the body (RFC 9110), so once a stream has written its first bytes the
`Response` is committed and changing it throws `IllegalStateException`; set headers before `next`.
An exception the stream throws passes through the middleware like any other.

A duplex handler that reports a failure to its peer in its own protocol (gRPC trailers) throws
`AnsweredFailure` with the cause: the middleware sees the work fail, a transaction rolls back, and
the outermost app then drops it, since the peer already has its answer. From an embedded app it
goes on through the middleware of the app around it.

### Where middleware attaches

| Call | Applies to |
|---|---|
| `app.use(m)` | Every route of the app, and the 404/405 answers of the app |
| `mount(prefix, ...)` with `use(m)` inside | Routes of that mount, and its 404/405 answers when it declares `onError` or `onNotFound` ([errors.md](errors.md#scopes)) |
| `app.get(path, handler, m1, m2)` | That route |
| a `RouteHook` | Routes it chooses, usually from handler annotations |

For one route the chain is composed once at boot, in this order: middleware of the enclosing apps
(outermost app first), then `RouteHook` contributions, then the route's own. The first in the list
runs first on the way in. Nothing is allocated per request for the chain.

### Ordering constraints

Plain middleware keeps declaration order. A `RouteHook` can give its contributions a key and
constraints, resolved at boot as a graph:

```java
MiddlewareNode.of(MiddlewareKey.of("security.authorize"), authorize)
        .after(MiddlewareKey.of("security.authenticate"))
        .beforeIfPresent(MiddlewareKey.of("audit"));
```

| Method | Meaning |
|---|---|
| `after(key)`, `before(key)` | The other node must exist, or the boot fails |
| `afterIfPresent(key)`, `beforeIfPresent(key)` | The constraint applies only if the other node exists |

The boot fails on a duplicate key on one route and on a cycle. Among unconstrained nodes the
original order is kept.

## ExchangeInterceptor

An interceptor wraps a whole route, outside the error boundary, so it observes the response after
the error handler has turned an exception into a status.

```java
public interface ExchangeInterceptor {
    Next wrap(Route route, Next exchange);
    default Next wrapFallback(Next exchange) { return exchange; }
}

app.add(ExchangeInterceptor.class, AccessLog.class);
```

`wrap` runs once per route at boot and returns the `Next` that will serve it. `wrapFallback` does the
same for requests no route matched. The first interceptor added is outermost. With none registered,
Flash builds the route without any wrapper.

| | Middleware | ExchangeInterceptor |
|---|---|---|
| Sees exceptions | Yes, can catch them | No, already converted to a response |
| Runs for 404 and 405 | The middleware of the app or mount that answers the miss | Through `wrapFallback` |
| Knows the route | No | Yes, receives `Route` |
| Meant for | Application behavior | Metrics, tracing, logging |

## CORS

`Cors` is a middleware. Install it with `use`:

```java
app.use(Cors.allow("https://app.example")
        .methods("GET", "POST")
        .headers("Authorization", "Content-Type")
        .credentials());
```

| Method | Default | Effect |
|---|---|---|
| `Cors.allow(origins...)` | none named means any origin | Origins are scheme and host, for example `https://app.example` |
| `methods(...)` | `GET, HEAD, POST, PUT, PATCH, DELETE` | `Access-Control-Allow-Methods` in a preflight answer |
| `headers(...)` | none | `Access-Control-Allow-Headers` in a preflight answer, omitted when empty |
| `expose(...)` | none | `Access-Control-Expose-Headers` on every other answer to an allowed origin, omitted when empty |
| `credentials()` | off | Adds `Access-Control-Allow-Credentials: true`. Requires named origins, otherwise `IllegalArgumentException` |

Behavior:

- A request without `Origin`, or from an origin not allowed, continues unchanged.
- For an allowed origin, `Access-Control-Allow-Origin` is `*` when no origins are named, otherwise
  the matched origin together with `Vary: Origin`. `Access-Control-Expose-Headers` is added next to
  it when `expose` named headers.
- An `OPTIONS` request with `Access-Control-Request-Method` is answered with `204`,
  `Access-Control-Allow-Methods`, `Access-Control-Max-Age: 600` and, if configured,
  `Access-Control-Allow-Headers`. The route is not run.
- Because `use` also wraps unmatched requests, a preflight to a path with no `OPTIONS` route works.

## Request id

`RequestId` puts a request id on every answer, error answers included:

```java
app.use(RequestId.header("X-Request-Id"));
```

The caller's id is echoed when it is 1 to 64 ASCII letters, digits or `-`. Otherwise the middleware
makes one: a random prefix fixed per `RequestId` instance, then a counter in hex. The header is set
before the chain runs, so a refused request carries it too.
