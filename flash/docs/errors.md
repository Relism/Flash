# Errors

An exception thrown by a handler, a middleware or the code that writes a stream goes to the
`ErrorHandler` of the app or mount that declared the route. The result is written like a handler return value.

## HttpException

`HttpException` carries a status and message and has no stack trace, so refusing a request costs
what a return costs. It is answered as an [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem.

```java
throw HttpException.notFound("Project");   // 404 {"title":"Not Found","status":404,"detail":"Project not found"}
throw HttpException.unauthorized().header("WWW-Authenticate", "Bearer");
throw HttpException.conflict("The name is taken")
        .type(URI.create("urn:example:problem:name-taken"))
        .member("name", "ada");
```

| Factory | Status | Message |
|---|---|---|
| `badRequest(message)` | 400 | message |
| `unauthorized()` | 401 | `Unauthorized` |
| `forbidden()` / `forbidden(message)` | 403 | `Forbidden` / message |
| `notFound(what)` | 404 | `<what> not found` |
| `methodNotAllowed(allow)` | 405 | `Method Not Allowed`, with `Allow` |
| `conflict(message)` | 409 | message |
| `unprocessable(message)` | 422 | message |
| `tooManyRequests(seconds)` | 429 | `Too Many Requests`, with `Retry-After` |
| `internal(message)` | 500 | message |

| Method | What it adds |
|---|---|
| `header(name, value)` | A response header of the error answer |
| `type(uri)` | The problem `type`, a URI a client tells problems apart by. Without one the type is `about:blank` and the status says it all |
| `member(name, value)` | An extension member. `value` is a `String`, `long`, `double`, `boolean`, or a `List` or `Map<String, ?>` of those and `null`; anything else, a non-finite number, or one of the names `type`, `title`, `status`, `detail`, `instance` is an `IllegalArgumentException` |

Each changes the instance, so throw a new exception each time rather than a shared constant.

## Default handler

| Failure | Answer |
|---|---|
| `HttpException` | Its status and headers, and a problem as `application/problem+json`: `type` when set, `title` (the status's reason phrase), `status`, `detail` (the message, left out when it only repeats the title), then the members in the order they were added |
| Any other exception | Logged at error level. `500` with `{"title":"Internal Server Error","status":500}` |
| No route (404) | `{"title":"Not Found","status":404}` |
| A method no route takes, in an app with no route for every method (501) | `{"title":"Not Implemented","status":501,"detail":"Unsupported HTTP method"}`, through the app's middleware like a 404 |

In [development mode](config.md#development-mode) the unexpected-exception and 404 answers are HTML
pages, the first with the stack trace. In production nothing internal leaves the server.

## Custom handlers

```java
app.onError((failure, request, response) -> {
    if (failure instanceof NumberFormatException) return response.status(400).body("bad number");
    throw failure;       // anything else is answered with the default 500
});
app.onNotFound((req, res) -> res.status(404).body("no such page"));
```

`onError` replaces the default entirely for its [scope](#scopes), including the `HttpException` rendering, so a custom handler
should deal with it. The handler returns a value interpreted like a handler's return. If it throws,
Flash logs the failure and answers `500` with the default JSON body.

## Scopes

`onError` and `onNotFound` belong to the app or mount they are called on, like `use()`.

```java
App.create()
        .onNotFound((req, res) -> "page")                          // misses outside /api
        .mount("/api", api -> api
                .use(new RequestId())
                .onError(Problems::answer)                         // failures of /api routes, and /api misses
                .get("/items", items));
```

| Failure | Answered by |
|---|---|
| A route throws | The `onError` of the route's mount, or of the nearest mount around it that has one, else the default |
| No route takes the path | The deepest mount that declares `onError` or `onNotFound` and whose prefix the path is under, through that mount's middleware: its `onNotFound`, or that of the nearest mount around it. With none, the miss is a `404` `HttpException` for its `onError`. A target that is no path (`OPTIONS *`, a `CONNECT` authority) is a miss of the root |
| Another method takes the path | `405` with `Allow`, through the same mount |

Prefixes match on segment boundaries: `/api` takes `/api` and `/api/x`, not `/apiary`. A prefix may
hold parameters: a mount at `/panels/{resource}` reads `req.param("resource")` in its
not-found handler. Two unrelated mounts at one prefix that both declare a handler fail the boot; a
mount at the prefix of the mount around it takes over its misses and inherits its `onError`.

## Failures after the response started

Once a streaming or duplex response has committed its status and headers, no error page can be sent.
The exception is rethrown, and on HTTP/1.1 the connection is closed; on HTTP/2 the stream is reset.

## Malformed requests

A request that breaks the HTTP/1.1 syntax or a configured limit is rejected by the parser before
routing. It never reaches a handler or the error handler. See [http1.md](http1.md#limits-and-rejections).
