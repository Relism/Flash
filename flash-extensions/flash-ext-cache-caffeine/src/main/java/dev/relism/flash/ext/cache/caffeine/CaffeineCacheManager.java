package dev.relism.flash.ext.cache.caffeine;

import com.github.benmanes.caffeine.cache.Caffeine;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.CacheManager;
import dev.relism.flash.ext.cache.CacheSpec;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** In-process {@link CacheManager} backed by Caffeine. */
final class CaffeineCacheManager implements CacheManager {

    private final Map<String, Entry> caches = new ConcurrentHashMap<>();

    @Override
    @SuppressWarnings("unchecked")
    public <K, V> Cache<K, V> build(String name, Consumer<CacheSpec<K>> configure) {
        CacheSpec<K> spec = CacheSpec.of();
        configure.accept(spec);

        Entry entry = caches.computeIfAbsent(name, key -> new Entry(spec.toString(), create(spec)));
        // Two handlers sharing a cache is the point; two handlers disagreeing about its size or
        // TTL is a bug that would otherwise resolve to whichever one ran first.
        if (!entry.signature.equals(spec.toString()))
            throw new IllegalStateException("Cache '" + name + "' already exists as " + entry.signature
                    + " but was requested as " + spec);
        return (Cache<K, V>) entry.cache;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <K, V> Cache<K, V> cache(String name) {
        Entry entry = caches.get(name);
        return entry == null ? null : (Cache<K, V>) entry.cache;
    }

    @Override
    public Set<String> names() {
        return Set.copyOf(caches.keySet());
    }

    private static <K> Cache<?, ?> create(CacheSpec<K> spec) {
        Caffeine<Object, Object> builder = Caffeine.newBuilder();
        if (spec.bounded()) builder.maximumSize(spec.maxSize());
        if (spec.ttl() != null) builder.expireAfterWrite(spec.ttl());
        if (spec.ttlAfterAccess() != null) builder.expireAfterAccess(spec.ttlAfterAccess());
        if (spec.statsRecorded()) builder.recordStats();
        return new CaffeineCache<K, Object>(builder.buildAsync(), spec.group(), spec.statsRecorded());
    }

    private record Entry(String signature, Cache<?, ?> cache) {}
}
