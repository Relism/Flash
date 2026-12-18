package dev.relism.flash.ext.cache.redis;

import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.caffeine.CaffeineCacheModule;
import dev.relism.flash.ext.jackson.json.Json;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Redis away from boot: the caches work, from their fallback. */
class UnreachableRedisTest {

    @Test
    void everyCacheServesFromItsFallbackWhileRedisIsAway() throws Exception {
        int closed;
        try (var socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        try (var redis = new RedisCacheModule("redis://127.0.0.1:" + closed, new Json(new JsonMapper()), new CaffeineCacheModule().manager())) {
            Cache<String, String> cache = redis.manager().build("away", spec -> spec.ttl(Duration.ofMinutes(1)).values(String.class).group(key -> key));
            AtomicInteger loads = new AtomicInteger();

            assertEquals("v1", cache.get("k", key -> "v" + loads.incrementAndGet()));
            assertEquals("v1", cache.get("k", key -> "v" + loads.incrementAndGet()));
            assertEquals(1, loads.get());

            cache.invalidateGroup("k");
            assertNull(cache.getIfPresent("k"));
        }
    }

    @Test
    void aCacheThatDoesNotDeclareItsValuesStaysInProcess() {
        var local = new CaffeineCacheModule().manager();
        try (var redis = new RedisCacheModule("redis://127.0.0.1:1", new Json(new JsonMapper()), local)) {
            var library = redis.manager().build("library", spec -> spec.maxSize(1));

            assertSame(local.cache("library"), library);
            assertSame(library, redis.manager().cache("library"));
        }
    }

    @Test
    void aCacheInRedisCannotHaveAColonInItsName() {
        try (var redis = new RedisCacheModule("redis://127.0.0.1:1", new Json(new JsonMapper()), new CaffeineCacheModule().manager())) {
            assertThrows(IllegalArgumentException.class, () -> redis.manager().build("orders:key", spec -> spec.values(String.class)));
        }
    }
}
