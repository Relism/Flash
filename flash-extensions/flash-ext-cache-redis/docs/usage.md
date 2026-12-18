# Using Redis caches

`RedisCacheModule(uri, codec, fallback)` registers a `CacheManager` service. `manager()` returns it,
for code built outside an app.

| Argument | Meaning |
|---|---|
| `uri` | Lettuce's form, `redis://[password@]host[:port][/database][?timeout=500ms]`. Redis 7 or later |
| `codec` | The format values are written in: the app's `Json` from flash-ext-jackson-json or flash-ext-avaje-jsonb, or any other `Codec` |
| `fallback` | The `CacheManager` that serves while Redis cannot be reached, usually `new CaffeineCacheModule().manager()` |

A command waits at most the URI's `timeout`, 500 milliseconds when the URI sets none.

## Mapping from CacheSpec

| `CacheSpec` | Redis |
|---|---|
| `values(type)` | The codec's decoder for `type` reads every value back; `byte[]` values are stored as they are, without the codec. A cache without it stays in process, in `fallback` |
| `ttl` | The entry's expiry |
| `maxSize` | Not applied. Redis bounds memory with its own `maxmemory` and eviction policy |
| `ttlAfterAccess` | Redis expires entries after write only, so a cache with it stays in process, in `fallback` |
| `group` | A generation per group, see below |
| `recordStats()` | Hits and misses of this instance. `evictions` stays `0`, since Redis evicts on its own |

A cache an extension builds for itself without `values` therefore keeps working, in process, when
the app installs Redis.

`estimatedSize()` is `-1`: Redis cannot count one cache's entries without scanning every key.

## Keys and invalidation

A key is written with its `toString()`, so keys need a stable one: strings, numbers, records of them.
The cache name is the prefix of every Redis key the cache uses, so it cannot contain `:`:

| Redis key | Holds |
|---|---|
| `<name>:key:<key>` | The entry: its generations, then the value as `codec` writes it |
| `<name>:bytes:<key>` | The entry of a `byte[]` cache: its generations, then the bytes |
| `<name>:gen` | The generation of the cache |
| `<name>:group:<group>` | The generation of a group |
| `<name>:gen:<key>` | The generation of a key |

A generation is a random token. An entry counts only while the generations it was loaded under are
all still current. `invalidate`, `invalidateGroup` and `invalidateAll` delete one generation, in one
command, whatever the number of keys. A load that started before, on any instance, writes under the
old generation, so it is never read. A generation Redis evicts or expires invalidates the same way,
so no eviction policy can bring back a stale entry.

An entry that no longer decodes, because the value type changed between two releases, is a miss: the
load replaces it.

`load` runs the loader once per key across the concurrent callers of one instance. A caller that
waited on another's load checks that its generations are still current, and loads again if another
instance invalidated them meanwhile. Two instances missing the same key at the same moment both load it.

A `ttl` of zero keeps nothing; one under a millisecond counts as one millisecond, the precision of Redis expiry.

## When Redis is away

While Redis cannot be reached, at boot or later, every operation goes to the cache of the same name
in `fallback`, and the module logs a warning once. Until it first connects it tries again at most
every 5 seconds; after that Lettuce reconnects on its own. It logs again once Redis answers. Commands are rejected while the connection is down rather than
queued, so nothing written during an outage is replayed after it.

When Redis goes away the fallback caches are emptied, since what they kept from an earlier outage may
have been invalidated in Redis meanwhile. An invalidation made during an outage reaches only the
fallback: Redis serves the entries it dropped again until their `ttl`, so set one.

## Lifecycle

One module holds one connection. Installed in several apps, it gives them the same caches and
closes with the last of them to stop. Code that uses `manager()` without installing the module
closes the module itself.
