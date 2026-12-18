package dev.relism.flash.ext.cache.redis;

import dev.relism.flash.App;
import dev.relism.flash.Module;
import dev.relism.flash.ext.cache.CacheManager;
import dev.relism.flash.ext.serde.Codec;
import io.lettuce.core.RedisURI;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * A {@link CacheManager} whose caches live in Redis, shared by every instance of the application.
 *
 * <pre>{@code
 * app.install(new RedisCacheModule("redis://localhost:6379", json, new CaffeineCacheModule().manager()));
 * }</pre>
 *
 * <p>Values are written with {@code codec}, the app's JSON or any other format. While Redis cannot
 * be reached, at boot or later, every cache serves from its twin in {@code fallback} and the
 * module logs the switch both ways.
 *
 * <p>One module holds one connection. Installed in several apps, it gives them the same caches
 * and closes with the last of them to stop; code that uses {@link #manager()} without installing
 * the module closes it itself.
 */
public final class RedisCacheModule implements Module, AutoCloseable {

    private final RedisCacheManager manager;
    private final AtomicInteger apps = new AtomicInteger();

    /** {@code uri} in Lettuce's form, {@code redis://[password@]host[:port][/database][?timeout=500ms]}. */
    public RedisCacheModule(String uri, Codec codec, CacheManager fallback) {
        manager = new RedisCacheManager(RedisURI.create(uri), codec, fallback);
    }

    /** The manager this module installs, for code built outside an app. */
    public CacheManager manager() {
        return manager;
    }

    @Override
    public void install(App app) {
        apps.incrementAndGet();
        app.add(CacheManager.class, manager).add(Lease.class, new Lease());
    }

    /** Closes the connection. The caches then serve from their fallback. */
    @Override
    public void close() {
        manager.shutdown();
    }

    /** One per app the module is installed in: the app closes it when it stops. */
    private final class Lease implements AutoCloseable {
        @Override
        public void close() {
            if (apps.decrementAndGet() == 0) RedisCacheModule.this.close();
        }
    }
}
