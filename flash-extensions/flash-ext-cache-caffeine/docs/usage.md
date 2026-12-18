# Using Caffeine caches

`CaffeineCacheModule` registers a `CacheManager` service. It takes no configuration: each cache
declares its size and expiry where it is built. `manager()` returns it, for code built outside an app.

## Mapping from CacheSpec

| `CacheSpec` | Caffeine |
|---|---|
| `maxSize` (not negative) | `maximumSize` |
| `ttl` | `expireAfterWrite` |
| `ttlAfterAccess` | `expireAfterAccess` |
| `recordStats()` | `recordStats()` |

Each cache is a Caffeine `AsyncCache` holding one future per key. `load` installs the future under
Caffeine's lock, then runs the loader on the caller's thread, outside it: a slow loader blocks no other
key and pins no carrier thread. Concurrent callers of one key wait on the same future. Caffeine drops
a future that completes with `null` or an exception, and never puts back one invalidated while it
was loading.

`invalidateGroup` removes every key whose group matches, in one pass over the cache.

`stats()` reports `hitCount`, `missCount` and `evictionCount` when stats were requested.

## Sharing and conflicts

Caches are kept by name. Calling `build` again for an existing name returns the same cache, provided
the spec is identical (`maxSize`, `ttl`, `ttlAfterAccess`, stats, `values` and whether it has a `group`). A different spec throws
`IllegalStateException`:

```
Cache 'users' already exists as maxSize=10000 ttl=PT10M ... but was requested as maxSize=500 ...
```

## Lifecycle

One module holds one manager. Installed in several apps, it gives them the same caches, so what one
app invalidates the others no longer see. That includes the caches extensions build for themselves
under fixed names, such as the OAuth server's client documents: give apps whose policies differ a
module each. Caches do not survive a restart and are not shared between
instances. For shared state use [flash-ext-cache-redis](../../flash-ext-cache-redis/README.md).
