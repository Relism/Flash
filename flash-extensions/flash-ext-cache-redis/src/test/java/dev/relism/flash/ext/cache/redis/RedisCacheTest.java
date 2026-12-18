package dev.relism.flash.ext.cache.redis;

import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.caffeine.CaffeineCacheModule;
import dev.relism.flash.ext.jackson.json.Json;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Two instances of an application, each with its own module, sharing one Redis. */
@Tag("interop")
class RedisCacheTest {

    record Invoice(String id, long total) {}

    static GenericContainer<?> server;
    static RedisCacheModule one, two;

    @BeforeAll
    static void start() {
        server = new GenericContainer<>("docker.io/library/redis:8-alpine").withExposedPorts(6379);
        server.start();
        one = instance();
        two = instance();
    }

    @AfterAll
    static void stop() {
        one.close();
        two.close();
        server.stop();
    }

    static RedisCacheModule instance() {
        return new RedisCacheModule("redis://" + server.getHost() + ":" + server.getMappedPort(6379),
                new Json(new JsonMapper()), new CaffeineCacheModule().manager());
    }

    static Cache<String, Invoice> invoices(RedisCacheModule instance, String name) {
        return instance.manager().build(name, spec -> spec.ttl(Duration.ofMinutes(1)).values(Invoice.class)
                .group(key -> key.split("/")[0]).recordStats());
    }

    @Test
    void aValueLoadedByOneInstanceIsServedToTheOther() {
        AtomicInteger loads = new AtomicInteger();

        Invoice first = invoices(one, "shared").get("alice/1", key -> new Invoice(key, loads.incrementAndGet()));
        Invoice second = invoices(two, "shared").get("alice/1", key -> new Invoice(key, loads.incrementAndGet()));

        assertEquals(first, second);
        assertEquals(1, loads.get());
        assertEquals(1, invoices(two, "shared").stats().hits());
    }

    @Test
    void aGroupInvalidatedOnOneInstanceIsDroppedOnTheOther() {
        invoices(one, "groups").put("alice/1", new Invoice("a1", 1));
        invoices(one, "groups").put("bob/1", new Invoice("b1", 1));

        invoices(two, "groups").invalidateGroup("alice");

        assertNull(invoices(one, "groups").getIfPresent("alice/1"));
        assertEquals(new Invoice("b1", 1), invoices(one, "groups").getIfPresent("bob/1"));
    }

    @Test
    void aLoadInProgressOnOneInstanceIsNeverServedAfterAnInvalidationOnTheOther() throws Exception {
        for (var invalidation : List.<Runnable>of(() -> invoices(two, "racing").invalidateGroup("alice"),
                () -> invoices(two, "racing").invalidate("alice/1"), () -> invoices(two, "racing").invalidateAll())) {
            CountDownLatch loading = new CountDownLatch(1), invalidated = new CountDownLatch(1);
            Thread slow = Thread.ofVirtual().start(() -> invoices(one, "racing").get("alice/1", key -> {
                loading.countDown();
                try {
                    invalidated.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new Invoice("before", 0);
            }));
            loading.await();

            invalidation.run();
            invalidated.countDown();
            slow.join();

            assertNull(invoices(two, "racing").getIfPresent("alice/1"));
            assertEquals("after", invoices(one, "racing").get("alice/1", key -> new Invoice("after", 0)).id());
            invoices(one, "racing").invalidateAll();
        }
    }

    @Test
    void aReadThatJoinsALoadInvalidatedOnAnotherInstanceLoadsAgain() throws Exception {
        CountDownLatch loading = new CountDownLatch(1), invalidated = new CountDownLatch(1);
        Thread slow = Thread.ofVirtual().start(() -> invoices(one, "joining").get("alice/1", key -> {
            loading.countDown();
            try {
                invalidated.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Invoice("before", 0);
        }));
        loading.await();
        invoices(two, "joining").invalidateGroup("alice");

        var late = new java.util.concurrent.CompletableFuture<Invoice>();
        Thread joiner = Thread.ofVirtual().start(() -> late.complete(invoices(one, "joining").get("alice/1", key -> new Invoice("after", 0))));
        Thread.sleep(200);   // the joiner is now waiting on the slow load
        invalidated.countDown();
        slow.join();
        joiner.join();

        assertEquals("after", late.get().id());
    }

    @Test
    void everyConcurrentCallerIsOneLookup() throws Exception {
        Cache<String, Invoice> cache = invoices(one, "counted");
        CountDownLatch loading = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread first = Thread.ofVirtual().start(() -> cache.get("alice/1", key -> {
            loading.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Invoice(key, 1);
        }));
        loading.await();
        Thread second = Thread.ofVirtual().start(() -> cache.get("alice/1", key -> new Invoice(key, 2)));
        Thread.sleep(200);   // the second caller is now waiting on the first one's load
        release.countDown();
        first.join();
        second.join();

        assertEquals(1, cache.stats().misses());
        assertEquals(1, cache.stats().hits());
    }

    @Test
    void aFailedLoadReachesEveryCallerAndCountsEachOnce() throws Exception {
        Cache<String, Invoice> cache = invoices(one, "failed");
        CountDownLatch loading = new CountDownLatch(1), release = new CountDownLatch(1);
        var failures = new java.util.concurrent.ConcurrentLinkedQueue<Throwable>();
        Thread first = Thread.ofVirtual().start(() -> {
            try {
                cache.load("alice/1", key -> {
                    loading.countDown();
                    release.await();
                    throw new IOException("down");
                });
            } catch (Exception e) {
                failures.add(e);
            }
        });
        loading.await();
        Thread second = Thread.ofVirtual().start(() -> {
            try {
                cache.load("alice/1", key -> new Invoice(key, 2));
            } catch (Exception e) {
                failures.add(e);
            }
        });
        Thread.sleep(200);   // the second caller is now waiting on the first one's load
        release.countDown();
        first.join();
        second.join();

        assertEquals(2, failures.stream().filter(IOException.class::isInstance).count());
        assertEquals(1, cache.stats().misses());
        assertEquals(1, cache.stats().hits());
    }

    @Test
    void bytesAreStoredAsTheyAre() throws Exception {
        byte[] pdf = {'%', 'P', 'D', 'F', 0, (byte) 0xff};
        one.manager().<String, byte[]>build("bytes", spec -> spec.ttl(Duration.ofMinutes(1)).values(byte[].class)).put("k", pdf);

        byte[] read = two.manager().<String, byte[]>build("bytes", spec -> spec.ttl(Duration.ofMinutes(1)).values(byte[].class)).getIfPresent("k");

        assertArrayEquals(pdf, read);
        // two generations, then the six bytes themselves: no codec, no base64
        assertEquals("78", server.execInContainer("redis-cli", "STRLEN", "bytes:bytes:k").getStdout().trim());
    }

    @Test
    void bytesNeverReadAnEntryTheCodecWrote() {
        one.manager().<String, String>build("formats", spec -> spec.ttl(Duration.ofMinutes(1)).values(String.class)).put("k", "text");

        assertNull(two.manager().<String, byte[]>build("formats", spec -> spec.ttl(Duration.ofMinutes(1)).values(byte[].class)).getIfPresent("k"));
    }

    @Test
    void aZeroTtlKeepsNothing() {
        Cache<String, String> brief = one.manager().build("brief", spec -> spec.ttl(Duration.ZERO).values(String.class));
        brief.put("k", "v");

        assertNull(brief.getIfPresent("k"));
    }

    @Test
    void aCheckedFailureReachesTheCallerAndIsNotCached() {
        assertThrows(IOException.class, () -> invoices(one, "failing").load("alice/1", key -> {
            throw new IOException("down");
        }));
        assertNull(invoices(two, "failing").getIfPresent("alice/1"));
    }

    @Test
    void aValueWrittenAsAnotherTypeIsAMiss() {
        one.manager().<String, String>build("shapes", spec -> spec.ttl(Duration.ofMinutes(1)).values(String.class)).put("k", "text");

        Cache<String, Invoice> changed = two.manager().build("shapes", spec -> spec.ttl(Duration.ofMinutes(1)).values(Invoice.class));

        assertEquals(new Invoice("k", 1), changed.get("k", key -> new Invoice(key, 1)));
    }

    @Test
    void whileRedisIsAwayTheFallbackServesAndRedisTakesOverWhenItAnswers() {
        RedisCacheModule alone = instance();
        try {
            Cache<String, Invoice> cache = invoices(alone, "outage");
            AtomicInteger loads = new AtomicInteger();
            server.getDockerClient().pauseContainerCmd(server.getContainerId()).exec();
            try {
                assertEquals(1, cache.get("alice/1", key -> new Invoice(key, loads.incrementAndGet())).total());
                assertEquals(1, cache.get("alice/1", key -> new Invoice(key, loads.incrementAndGet())).total());
            } finally {
                server.getDockerClient().unpauseContainerCmd(server.getContainerId()).exec();
            }

            assertEquals(2, cache.get("alice/1", key -> new Invoice(key, loads.incrementAndGet())).total());
            assertEquals(2, invoices(one, "outage").getIfPresent("alice/1").total());
        } finally {
            alone.close();
        }
    }
}
