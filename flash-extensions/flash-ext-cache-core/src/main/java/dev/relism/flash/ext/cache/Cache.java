package dev.relism.flash.ext.cache;

import java.util.function.Function;

/**
 * A named cache. Obtained from a {@link CacheManager}, safe to hold in a handler field and share
 * across threads.
 *
 * <pre>{@code
 * User user = users.get(id, repo::findById);
 * Invoice invoice = invoices.load(id, stripe::invoice);   // the loader may throw a checked exception
 * }</pre>
 *
 * <p>{@link #get} and {@link #load} are the only methods most code needs. The rest exist for the
 * cases they cannot express: reading without populating, writing a value computed elsewhere, and
 * invalidating.
 *
 * <p>Invalidation wins over a load in progress: once {@link #invalidate}, {@link #invalidateGroup}
 * or {@link #invalidateAll} returns, no read that starts afterwards returns a value whose load
 * started before it. A read already under way when the invalidation came may still return it.
 *
 * @param <K> key type — must have a stable {@code hashCode}/{@code equals}
 * @param <V> value type
 */
public interface Cache<K, V> {

    /** Computes a missing value. May throw, unlike a {@link Function}. */
    @FunctionalInterface
    interface Loader<K, V, X extends Exception> {
        V load(K key) throws X;
    }

    /** {@link #load} for a loader that throws nothing checked. */
    default V get(K key, Function<? super K, ? extends V> loader) {
        return load(key, loader::apply);
    }

    /**
     * Returns the cached value, computing and storing it with {@code loader} if absent.
     *
     * <p>The loader runs at most once per key across concurrent callers; the others wait for it
     * rather than each computing their own, and receive its exception if it fails. A loader
     * returning {@code null} or throwing stores nothing.
     */
    <X extends Exception> V load(K key, Loader<? super K, ? extends V, X> loader) throws X;

    /** The cached value, or {@code null} if absent. Never invokes a loader. */
    V getIfPresent(K key);

    /** Stores {@code value}, replacing any existing entry. */
    void put(K key, V value);

    /** Drops {@code key}. Does nothing if it was absent. */
    void invalidate(K key);

    /**
     * Drops every key whose {@link CacheSpec#group group} is {@code group}.
     *
     * @throws IllegalStateException if the cache was built without a group
     */
    void invalidateGroup(Object group);

    /** Drops every entry. */
    void invalidateAll();

    /**
     * Approximate entry count. Approximate because eviction is asynchronous in most backends;
     * {@code -1} for a backend that cannot count without scanning.
     */
    long estimatedSize();

    /**
     * Hit/miss counters since this cache was built, or {@link CacheStats#DISABLED} when the
     * backend was not asked to record them.
     */
    CacheStats stats();
}
