package dev.relism.flash.ext.cache.redis;

import dev.relism.flash.bytes.ByteWriter;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.CacheSpec;
import dev.relism.flash.ext.cache.CacheStats;
import dev.relism.flash.ext.serde.Codec;
import dev.relism.flash.ext.serde.Decoder;
import dev.relism.flash.ext.serde.Encoder;
import io.lettuce.core.KeyValue;
import io.lettuce.core.RedisException;
import io.lettuce.core.SetArgs;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * A cache in Redis, invalidated by generations.
 *
 * <p>The cache, each group and each key have a generation: a random token under {@code <name>:gen},
 * {@code <name>:group:<group>} and {@code <name>:gen:<key>}. An entry, under {@code <name>:key:<key>}
 * ({@code <name>:bytes:<key>} for {@code byte[]} values, so no codec-written entry is read as raw bytes),
 * starts with the generations it was loaded under, and counts only while they are all current.
 * Invalidating deletes a generation, in one command and without knowing the keys; a load that
 * started before, on any instance, writes under the old generation, so it is never read. A
 * generation Redis evicts or expires invalidates the same way, so no eviction policy can bring back
 * a stale entry.
 */
final class RedisCache<K, V> implements Cache<K, V> {

    private static final int TOKEN = 36;   // one UUID per generation

    private final RedisCacheManager redis;
    private final String name;
    private final Function<? super K, ?> group;
    private final SetArgs entryTtl, generationTtl;
    private final boolean keepsNothing;
    /** {@code byte[]} values are stored as they are: they need no codec, and base64 would make them a third larger. */
    private final boolean raw;
    private final Encoder encoder;
    private final Decoder decoder;
    final Cache<K, V> fallback;
    private final ConcurrentHashMap<K, CompletableFuture<Loaded<V>>> loading = new ConcurrentHashMap<>();
    private final boolean statsRecorded;
    private final LongAdder hits = new LongAdder(), misses = new LongAdder();

    RedisCache(RedisCacheManager redis, String name, CacheSpec<K> spec, Codec codec, Cache<K, V> fallback) {
        this.redis = redis;
        this.name = name;
        this.group = spec.group();
        this.encoder = codec.encoder(spec.values());
        this.decoder = codec.decoder(spec.values());
        this.fallback = fallback;
        this.statsRecorded = spec.statsRecorded();
        this.keepsNothing = spec.ttl() != null && spec.ttl().isZero();
        this.raw = spec.values() == byte[].class;
        long ttl = spec.ttl() == null ? 0 : Math.max(1, spec.ttl().toMillis());   // Redis counts in milliseconds
        this.entryTtl = ttl > 0 ? SetArgs.Builder.px(ttl) : new SetArgs();
        // Outlives the entries written under it; if it expires first, they only miss.
        this.generationTtl = ttl > 0 ? SetArgs.Builder.nx().px(2 * ttl) : SetArgs.Builder.nx();
    }

    /** A value and the generations it was read or loaded under; none when the fallback served it. */
    private record Loaded<V>(V value, byte[] token) {}

    @Override
    public <X extends Exception> V load(K key, Loader<? super K, ? extends V, X> loader) throws X {
        var mine = new CompletableFuture<Loaded<V>>();
        var other = loading.putIfAbsent(key, mine);
        if (other == null) {
            try {
                mine.complete(fetch(key, loader));
            } catch (Throwable failure) {
                mine.completeExceptionally(new CompletionException(failure));   // wrapped once, so join unwraps exactly it
            } finally {
                loading.remove(key, mine);
            }
            return join(mine).value();
        }
        count(true);   // found another caller's load, as Caffeine counts it, whatever its outcome
        Loaded<V> shared = join(other);
        // Another instance may have invalidated it since this read started: a lookup of its own.
        return shared.token() == null || current(key, shared.token()) ? shared.value() : fetch(key, loader).value();
    }

    private <X extends Exception> Loaded<V> fetch(K key, Loader<? super K, ? extends V, X> loader) throws X {
        byte[] token;
        try {
            byte[][] found = find(key);
            V value = current(found);
            if (value != null) {
                count(true);
                return new Loaded<>(value, concat(Arrays.copyOf(found, found.length - 1)));
            }
            token = claim(key);
            count(false);   // after claim: if Redis fails now, the fallback counts this lookup
        } catch (RedisException unreachable) {
            return new Loaded<>(fallback.load(key, loader), null);
        }
        V value = loader.load(key);
        if (value != null) quietly(() -> write(token, key, value));
        return new Loaded<>(value, token);
    }

    @Override
    public V getIfPresent(K key) {
        try {
            V value = current(find(key));
            count(value != null);
            return value;
        } catch (RedisException unreachable) {
            return fallback.getIfPresent(key);
        }
    }

    @Override
    public void put(K key, V value) {
        try {
            write(claim(key), key, value);
        } catch (RedisException unreachable) {
            fallback.put(key, value);
        }
    }

    @Override
    public void invalidate(K key) {
        quietly(() -> redis.call(c -> c.del(name + ":gen:" + key)));
        loading.remove(key);
        fallback.invalidate(key);
    }

    @Override
    public void invalidateGroup(Object group) {
        if (this.group == null) throw new IllegalStateException("This cache has no group: declare one with CacheSpec.group");
        quietly(() -> redis.call(c -> c.del(name + ":group:" + group)));
        loading.keySet().removeIf(key -> Objects.equals(group, this.group.apply(key)));
        fallback.invalidateGroup(group);
    }

    @Override
    public void invalidateAll() {
        quietly(() -> redis.call(c -> c.del(name + ":gen")));
        loading.clear();
        fallback.invalidateAll();
    }

    /** Redis cannot count one cache's entries without scanning every key. */
    @Override
    public long estimatedSize() {
        return -1;
    }

    /** Lookups by this instance, in Redis and in the fallback; Redis evicts on its own policy, so only the fallback's evictions are known. */
    @Override
    public CacheStats stats() {
        if (!statsRecorded) return CacheStats.DISABLED;
        CacheStats away = fallback.stats();
        return new CacheStats(hits.sum() + away.hits(), misses.sum() + away.misses(), away.evictions());
    }

    /** The generations of {@code key}, then its entry. */
    private byte[][] find(K key) {
        String[] generations = generations(key);
        String[] keys = Arrays.copyOf(generations, generations.length + 1);
        keys[generations.length] = entry(key);
        List<KeyValue<String, byte[]>> values = redis.call(c -> c.mget(keys));
        return values.stream().map(value -> value.getValueOrElse(null)).toArray(byte[][]::new);
    }

    /** The entry's value if it was written under every current generation. */
    private V current(byte[][] found) {
        byte[] entry = found[found.length - 1];
        int length = (found.length - 1) * TOKEN;
        if (entry == null || entry.length < length) return null;
        for (int i = 0; i < found.length - 1; i++)
            if (found[i] == null || !Arrays.equals(found[i], 0, TOKEN, entry, i * TOKEN, (i + 1) * TOKEN)) return null;
        try {
            @SuppressWarnings("unchecked") V value = (V) (raw ? Arrays.copyOfRange(entry, length, entry.length)
                    : decoder.decode(entry, length, entry.length - length));
            return value;
        } catch (Exception written) {
            return null;   // by another version of the value type: a miss, and the load replaces it
        }
    }

    /** Whether {@code token} still names the current generations of {@code key}. */
    private boolean current(K key, byte[] token) {
        try {
            List<KeyValue<String, byte[]>> values = redis.call(c -> c.mget(generations(key)));
            return Arrays.equals(token, concat(values.stream().map(value -> value.getValueOrElse(null)).toArray(byte[][]::new)));
        } catch (RedisException unreachable) {
            return false;
        }
    }

    /** The current generations of {@code key}, starting any that is missing. */
    private byte[] claim(K key) {
        String[] generations = generations(key);
        byte[][] token = new byte[generations.length][];
        for (int i = 0; i < generations.length; i++) {
            String generation = generations[i];
            byte[] fresh = UUID.randomUUID().toString().getBytes(StandardCharsets.US_ASCII);
            byte[] current = redis.call(c -> c.setGet(generation, fresh, generationTtl));
            token[i] = current == null ? fresh : current;
        }
        return concat(token);
    }

    /** Generations side by side, or null if one is missing. */
    private static byte[] concat(byte[][] generations) {
        var token = new ByteWriter(generations.length * TOKEN);
        for (byte[] generation : generations) {
            if (generation == null) return null;
            token.writeBytes(generation);
        }
        return Arrays.copyOf(token.array(), token.length());
    }

    private void write(byte[] token, K key, V value) {
        if (keepsNothing) return;
        var bytes = new ByteWriter(token.length + 256);
        bytes.writeBytes(token);
        try {
            if (raw) bytes.writeBytes((byte[]) value);
            else encoder.encode(value, bytes);
        } catch (Exception e) {
            throw new IllegalStateException("Cache '" + name + "' cannot encode " + value.getClass().getName(), e);
        }
        redis.call(c -> c.set(entry(key), Arrays.copyOf(bytes.array(), bytes.length()), entryTtl));
    }

    private String[] generations(K key) {
        return group == null ? new String[] {name + ":gen", name + ":gen:" + key}
                : new String[] {name + ":gen", name + ":group:" + group.apply(key), name + ":gen:" + key};
    }

    private String entry(K key) {
        return name + (raw ? ":bytes:" : ":key:") + key;
    }

    private void count(boolean hit) {
        if (statsRecorded) (hit ? hits : misses).increment();
    }

    /** Redis being away is logged once by the manager; the fallback has already been told. */
    private static void quietly(Runnable command) {
        try {
            command.run();
        } catch (RedisException unreachable) {
            // nothing to undo
        }
    }

    /** The load's result, or its exception as the loader threw it, for its owner and every caller that waited. */
    private static <T> T join(CompletableFuture<T> load) {
        try {
            return load.join();
        } catch (CompletionException failure) {
            throw RedisCache.<RuntimeException>rethrow(failure.getCause());
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T rethrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
