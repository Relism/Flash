package dev.relism.flash.ext.cache.redis;

import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.CacheManager;
import dev.relism.flash.ext.cache.CacheSpec;
import dev.relism.flash.ext.serde.Codec;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;

/** {@link CacheManager} over one Lettuce connection, opened lazily and retried while Redis is away. */
@Slf4j
final class RedisCacheManager implements CacheManager {

    private static final RedisCodec<String, byte[]> BYTES = RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE);
    /** Lettuce waits 60 seconds by default; a cache that slow is worse than its fallback. */
    private static final Duration TIMEOUT = Duration.ofMillis(500);
    private static final long RETRY = Duration.ofSeconds(5).toNanos();

    private final RedisClient client;
    private final String where;
    private final Codec codec;
    private final CacheManager fallback;
    private final Map<String, Entry> caches = new ConcurrentHashMap<>();
    private final ReentrantLock connecting = new ReentrantLock();
    private volatile boolean down, closed;
    private volatile StatefulRedisConnection<String, byte[]> connection;
    private volatile long retryAt = System.nanoTime();

    RedisCacheManager(RedisURI uri, Codec codec, CacheManager fallback) {
        if (uri.getTimeout().equals(RedisURI.DEFAULT_TIMEOUT_DURATION)) uri.setTimeout(TIMEOUT);
        this.where = uri.getHost() + ":" + uri.getPort();
        this.codec = codec;
        this.fallback = fallback;
        client = RedisClient.create(uri);
        // Rejected, not queued: a command replayed after an outage would write a value invalidated meanwhile.
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(uri.getTimeout()).build()).build());
        try {
            call(RedisCommands::ping);
        } catch (RedisException logged) {
            // Logged by call; the caches serve from the fallback until Redis answers.
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <K, V> Cache<K, V> build(String name, Consumer<CacheSpec<K>> configure) {
        CacheSpec<K> spec = CacheSpec.of();
        configure.accept(spec);
        // A cache that does not say how to decode its values, such as one a library builds, stays in process.
        if (spec.values() == null || spec.ttlAfterAccess() != null) return fallback.build(name, configure);
        // The name is the prefix of its Redis keys: with a colon, `a:key` and `a` could collide.
        if (name.contains(":")) throw new IllegalArgumentException("Cache '" + name + "' lives in Redis: its name cannot contain ':'");

        Entry entry = caches.computeIfAbsent(name, key -> new Entry(spec.toString(),
                new RedisCache<>(this, name, spec, codec, fallback.build(name, configure))));
        if (!entry.signature.equals(spec.toString()))
            throw new IllegalStateException("Cache '" + name + "' already exists as " + entry.signature
                    + " but was requested as " + spec);
        return (Cache<K, V>) entry.cache;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <K, V> Cache<K, V> cache(String name) {
        Entry entry = caches.get(name);
        return entry == null ? fallback.cache(name) : (Cache<K, V>) entry.cache;
    }

    @Override
    public Set<String> names() {
        return fallback.names();
    }

    /** Runs one command, logging when Redis goes away and when it comes back. */
    <T> T call(Function<RedisCommands<String, byte[]>, T> command) {
        try {
            T result = command.apply(commands());
            if (down) up();
            return result;
        } catch (RedisException unreachable) {
            if (!down) down(unreachable);
            throw unreachable;
        }
    }

    private synchronized void up() {
        if (!down) return;
        down = false;
        log.info("Redis at {} answers again: caches use it", where);
    }

    /** Short and in memory: every caller that fails meanwhile waits here, so none reads a fallback not yet emptied. */
    private synchronized void down(RedisException unreachable) {
        if (down) return;
        log.warn("Redis at {} is unreachable, caches fall back to {} until it answers: {}",
                where, fallback.getClass().getSimpleName(), unreachable.getMessage());
        // What the fallback kept from an earlier outage may have been invalidated in Redis since.
        caches.values().forEach(entry -> entry.cache.fallback.invalidateAll());
        down = true;
    }

    private RedisCommands<String, byte[]> commands() {
        var open = connection;
        if (open != null) return open.sync();
        // One caller connects, at most every RETRY; the others fall back meanwhile instead of queueing.
        if (closed || System.nanoTime() - retryAt < 0 || !connecting.tryLock()) throw new RedisConnectionException("Not connected to Redis at " + where);
        try {
            if (connection == null) {
                retryAt = System.nanoTime() + RETRY;
                connection = client.connect(BYTES);
            }
            return connection.sync();
        } finally {
            connecting.unlock();
        }
    }

    void shutdown() {
        closed = true;
        var open = connection;
        if (open != null) open.close();
        client.shutdown();
    }

    private record Entry(String signature, RedisCache<?, ?> cache) {}
}
