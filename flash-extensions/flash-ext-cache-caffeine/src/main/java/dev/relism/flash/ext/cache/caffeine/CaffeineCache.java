package dev.relism.flash.ext.cache.caffeine;

import com.github.benmanes.caffeine.cache.AsyncCache;
import dev.relism.flash.ext.cache.Cache;
import dev.relism.flash.ext.cache.CacheStats;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * {@link Cache} over a Caffeine {@link AsyncCache}, holding one future per key. The future is
 * installed under Caffeine's lock and the loader then runs on the caller's thread, outside it:
 * a slow load pins no carrier thread and holds back no other key.
 */
final class CaffeineCache<K, V> implements Cache<K, V> {

    private final AsyncCache<K, V> delegate;
    private final com.github.benmanes.caffeine.cache.Cache<K, V> view;
    private final Function<? super K, ?> group;
    private final boolean statsRecorded;

    CaffeineCache(AsyncCache<K, V> delegate, Function<? super K, ?> group, boolean statsRecorded) {
        this.delegate = delegate;
        this.view = delegate.synchronous();
        this.group = group;
        this.statsRecorded = statsRecorded;
    }

    @Override
    public <X extends Exception> V load(K key, Loader<? super K, ? extends V, X> loader) throws X {
        var mine = new CompletableFuture<V>();
        var found = delegate.get(key, (ignored, executor) -> mine);
        if (found == mine) {
            // Caffeine drops a future that completes with null or fails, and never puts back one invalidated meanwhile.
            try {
                mine.complete(loader.load(key));
            } catch (Throwable failure) {
                mine.completeExceptionally(new CompletionException(failure));   // wrapped once, so join unwraps exactly it
            }
        }
        // The owner and every caller that waited get the same result, or the exception as the loader threw it.
        try {
            return found.join();
        } catch (CompletionException failure) {
            throw CaffeineCache.<RuntimeException>rethrow(failure.getCause());
        }
    }

    @Override
    public V getIfPresent(K key) {
        CompletableFuture<V> found = delegate.getIfPresent(key);
        return found != null && found.state() == Future.State.SUCCESS ? found.resultNow() : null;
    }

    @Override public void put(K key, V value)   { view.put(key, value); }
    @Override public void invalidate(K key)     { view.invalidate(key); }
    @Override public void invalidateAll()       { view.invalidateAll(); }
    @Override public long estimatedSize()       { return view.estimatedSize(); }

    @Override
    public void invalidateGroup(Object group) {
        if (this.group == null) throw new IllegalStateException("This cache has no group: declare one with CacheSpec.group");
        delegate.asMap().keySet().removeIf(key -> Objects.equals(group, this.group.apply(key)));
    }

    @Override
    public CacheStats stats() {
        if (!statsRecorded) return CacheStats.DISABLED;
        com.github.benmanes.caffeine.cache.stats.CacheStats snapshot = view.stats();
        return new CacheStats(snapshot.hitCount(), snapshot.missCount(), snapshot.evictionCount());
    }

    /** The loader's own exception, checked or not, for every caller that waited on it. */
    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T rethrow(Throwable failure) throws T {
        throw (T) failure;
    }
}
