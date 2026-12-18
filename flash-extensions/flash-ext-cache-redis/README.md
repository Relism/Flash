# flash-ext-cache-redis

A `CacheManager` whose caches live in [Redis](https://redis.io), shared by every instance of the
application, through [Lettuce](https://github.com/redis/lettuce). It implements
[`flash-ext-cache-core`](../flash-ext-cache-core/README.md).

```xml
<dependency>
    <groupId>dev.relism.Flash</groupId>
    <artifactId>flash-ext-cache-redis</artifactId>
</dependency>
```

```java
app.install(new RedisCacheModule("redis://localhost:6379", json, new CaffeineCacheModule().manager()));
```

| Page | Content |
|---|---|
| [docs/usage.md](docs/usage.md) | Values, invalidation, Redis being away, lifecycle |
