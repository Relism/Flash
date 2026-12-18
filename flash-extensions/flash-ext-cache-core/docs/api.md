# Cache API

## CacheManager

A service provided by a backend. Take it as a constructor parameter.

| Method | Behavior |
|---|---|
| `build(name, spec)` | Creates the named cache, or returns the existing one. The `spec` lambda configures a `CacheSpec` |
| `cache(name)` | The named cache, or `null` if it was never built |
| `names()` | The names built so far |

`build` is idempotent per name, so several handlers can share one cache without agreeing on who
creates it. A second call with a different spec for the same name is a configuration mistake and
throws.

## CacheSpec

| Method | Meaning |
|---|---|
| `maxSize(long)` | Entries kept before the backend evicts. Negative means unbounded (the default) |
| `ttl(Duration)` | Entries expire this long after they were written |
| `ttlAfterAccess(Duration)` | Entries expire this long after they were last read or written |
| `recordStats()` | Count hits and misses. Off by default, because it costs atomic increments on every lookup |
| `group(key -> group)` | The group of each key, for `invalidateGroup` |
| `values(type)` | The type of the values. A backend that stores them outside the JVM, such as Redis, needs it to decode them |

A spec that sets neither `maxSize` nor an expiry gives a cache that grows forever. Set at least one.

`CacheSpec` takes the key type of its cache, so `group` reads the key without a cast:
`caches.<Page, Invoices>build("invoices", spec -> spec.group(Page::customer))`.

## Cache

```java
Cache<Long, User> users = caches.build("users", spec -> spec.maxSize(10_000).ttl(Duration.ofMinutes(10)));
User user = users.get(id, repository::findById);
Invoice invoice = invoices.load(id, stripe::invoice);   // stripe::invoice throws a checked exception
```

| Method | Behavior |
|---|---|
| `load(key, loader)` | The cached value, or the loader's result stored under the key. The loader runs at most once per key across concurrent callers; the others wait and receive its result or its exception. A `null` result or an exception stores nothing. The loader may throw a checked exception, which reaches the caller as it is |
| `get(key, loader)` | `load` with a `Function`, for a loader that throws nothing checked |
| `getIfPresent(key)` | The value or `null`. Never calls a loader |
| `put(key, value)` | Stores, replacing any entry |
| `invalidate(key)` | Drops one key |
| `invalidateGroup(group)` | Drops every key whose `group` is `group`, without knowing the keys. Throws `IllegalStateException` on a cache built without `group` |
| `invalidateAll()` | Drops every entry |
| `estimatedSize()` | Approximate count. Eviction is asynchronous in most backends. `-1` for a backend that cannot count without scanning |
| `stats()` | `CacheStats`, or `CacheStats.DISABLED` (all zero) if `recordStats` was not set |

A cache can be held in a field and shared by all threads. Keys need a stable `equals` and `hashCode`.

Invalidation wins over a load in progress: once `invalidate`, `invalidateGroup` or `invalidateAll`
returns, no read that starts afterwards returns a value whose load started before it. A read already
under way when the invalidation came may still return it.

## CacheStats

A record of `hits`, `misses` and `evictions`. `hitRate()` is hits over lookups, and `0` before any
lookup.
