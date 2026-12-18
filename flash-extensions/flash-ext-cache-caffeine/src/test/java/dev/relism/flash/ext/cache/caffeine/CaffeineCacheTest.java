package dev.relism.flash.ext.cache.caffeine;

import dev.relism.flash.App;
import dev.relism.flash.Server;
import dev.relism.flash.http.RequestHandler;
import dev.relism.flash.http.HttpMethod;
import dev.relism.flash.http.Request;
import dev.relism.flash.http.Response;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.CacheManager;
import dev.relism.flash.ext.cache.CacheStats;
import dev.relism.flash.ServerConfig;
import dev.relism.flash.testing.FlashTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CaffeineCacheTest {

    private static final AtomicInteger loads = new AtomicInteger();

    /** Builds its cache once, from the manager it is given. */
    public static final class Users extends RequestHandler {
        private final Cache<String, String> users;

        public Users(CacheManager caches) {
            users = caches.build("users", spec -> spec.maxSize(100).ttl(Duration.ofMinutes(5)).recordStats());
        }

        @Override
        protected Object handle(Request req, Response res) {
            return users.get(req.param("id"), id -> "loaded:" + id + ":" + loads.incrementAndGet());
        }
    }

    @RegisterExtension
    static FlashTest app = FlashTest.of(() -> App.create()
            .install(new CaffeineCacheModule())
            .route(HttpMethod.GET, "/users/{id}", Users.class));

    private static CacheManager manager() {
        return app.services().get(CacheManager.class);
    }

    @Test
    void aRepeatedRequestIsServedFromCache() {
        String first = app.get("/users/alice").expectStatus(200).body();
        String second = app.get("/users/alice").expectStatus(200).body();

        assertEquals(first, second);
        assertTrue(first.startsWith("loaded:alice:"));
    }

    @Test
    void distinctKeysLoadSeparately() {
        assertNotEquals(app.get("/users/bob").body(), app.get("/users/carol").body());
    }

    @Test
    void statsCountHitsAndMisses() {
        Cache<String, String> cache = manager().build("stats-probe", spec -> spec.maxSize(10).recordStats());
        cache.get("k", key -> "v");
        cache.get("k", key -> "v");

        CacheStats stats = cache.stats();
        assertEquals(1, stats.misses());
        assertEquals(1, stats.hits());
        assertEquals(0.5, stats.hitRate());
    }

    @Test
    void statsAreDisabledUnlessAskedFor() {
        Cache<String, String> cache = manager().build("no-stats", spec -> spec.maxSize(10));
        cache.get("k", key -> "v");

        assertEquals(CacheStats.DISABLED, cache.stats());
    }

    @Test
    void theLoaderRunsOncePerKeyUnderConcurrency() throws Exception {
        Cache<String, String> cache = manager().build("single-flight", spec -> spec.maxSize(10));
        AtomicInteger invocations = new AtomicInteger();
        int threads = 16;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            Thread.ofVirtual().start(() -> {
                try {
                    start.await();
                    cache.get("hot", key -> {
                        invocations.incrementAndGet();
                        return "value";
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS));

        assertEquals(1, invocations.get(), "concurrent callers must share one load, not race");
    }

    @Test
    void aNullLoaderResultStoresNothing() {
        Cache<String, String> cache = manager().build("nulls", spec -> spec.maxSize(10));

        assertNull(cache.get("missing", key -> null));
        assertNull(cache.getIfPresent("missing"));
    }

    @Test
    void invalidateDropsOneKeyAndInvalidateAllDropsEverything() {
        Cache<String, String> cache = manager().build("invalidation", spec -> spec.maxSize(10));
        cache.put("a", "1");
        cache.put("b", "2");

        cache.invalidate("a");
        assertNull(cache.getIfPresent("a"));
        assertEquals("2", cache.getIfPresent("b"));

        cache.invalidateAll();
        assertNull(cache.getIfPresent("b"));
    }

    @Test
    void buildIsIdempotentPerName() {
        Cache<String, String> first = manager().build("shared", spec -> spec.maxSize(10));
        Cache<String, String> second = manager().build("shared", spec -> spec.maxSize(10));

        assertSame(first, second, "two handlers asking for one cache must get one cache");
        assertSame(first, manager().cache("shared"));
    }

    @Test
    void disagreeingOnASharedCacheIsARejectedMistakeNotASilentWinner() {
        manager().build("contested", spec -> spec.maxSize(10));

        IllegalStateException conflict = assertThrows(IllegalStateException.class,
                () -> manager().build("contested", spec -> spec.maxSize(999)));
        assertTrue(conflict.getMessage().contains("contested"), conflict.getMessage());
    }

    @Test
    void unknownNameReturnsNullRatherThanBuildingOne() {
        assertNull(manager().cache("never-built"));
    }

    @Test
    void oneModuleGivesSeveralAppsTheSameCaches() {
        CaffeineCacheModule caches = new CaffeineCacheModule();
        App first = App.create().install(caches), second = App.create().install(caches);
        Server one = Server.start(first, local()), two = Server.start(second, local());
        try {
            first.services().get(CacheManager.class).build("both", spec -> spec.maxSize(10)).put("k", "v");

            assertEquals("v", second.services().get(CacheManager.class).cache("both").getIfPresent("k"));
            assertSame(caches.manager(), second.services().get(CacheManager.class));
        } finally {
            one.stop().join();
            two.stop().join();
        }
    }

    @Test
    void invalidateGroupDropsEveryKeyOfThatGroupAndNoOther() {
        Cache<String, String> cache = manager().build("grouped", spec -> spec.maxSize(10).group(key -> key.split("/")[0]));
        cache.put("alice/invoices", "1");
        cache.put("alice/card", "2");
        cache.put("bob/invoices", "3");

        cache.invalidateGroup("alice");

        assertNull(cache.getIfPresent("alice/invoices"));
        assertNull(cache.getIfPresent("alice/card"));
        assertEquals("3", cache.getIfPresent("bob/invoices"));
        assertThrows(IllegalStateException.class, () -> manager().build("ungrouped", spec -> spec.maxSize(1)).invalidateGroup("x"));
    }

    @Test
    void aLoadInProgressWhenItsGroupIsInvalidatedIsNeverServedAfterwards() throws Exception {
        Cache<String, String> cache = manager().build("racing", spec -> spec.maxSize(10).group(key -> key.split("/")[0]));
        CountDownLatch loading = new CountDownLatch(1), invalidated = new CountDownLatch(1);
        Thread slow = Thread.ofVirtual().start(() -> cache.get("alice/invoices", key -> {
            loading.countDown();
            try {
                invalidated.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "before";
        }));
        loading.await();

        cache.invalidateGroup("alice");
        invalidated.countDown();
        slow.join();

        assertEquals("after", cache.get("alice/invoices", key -> "after"));
    }

    @Test
    void aCheckedFailureReachesTheCallerAndIsNotCached() {
        Cache<String, String> cache = manager().build("failing", spec -> spec.maxSize(10));

        java.io.IOException failure = assertThrows(java.io.IOException.class, () -> cache.load("k", key -> {
            throw new java.io.IOException("down");
        }));

        assertEquals("down", failure.getMessage());
        assertEquals("v", cache.load("k", key -> "v"));

        var thrown = new java.util.concurrent.CompletionException(new java.io.IOException());
        assertSame(thrown, assertThrows(java.util.concurrent.CompletionException.class, () -> cache.get("j", key -> { throw thrown; })));
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void aSlowLoadDoesNotHoldBackAnotherKey() throws Exception {
        record Colliding(int id) {
            @Override public int hashCode() { return 0; }   // every key in one bin of the map
        }
        Cache<Colliding, String> cache = manager().build("slow", spec -> spec.maxSize(10));
        CountDownLatch loading = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread slow = Thread.ofVirtual().start(() -> cache.get(new Colliding(1), key -> {
            loading.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "slow";
        }));
        loading.await();

        assertEquals("fast", cache.get(new Colliding(2), key -> "fast"));
        release.countDown();
        slow.join();
    }

    private static ServerConfig local() {
        return ServerConfig.builder().port(0).host("127.0.0.1").shutdownDrainTimeoutMs(250).build();
    }
}
