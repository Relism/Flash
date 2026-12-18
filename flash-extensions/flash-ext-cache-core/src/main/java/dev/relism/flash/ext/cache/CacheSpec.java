package dev.relism.flash.ext.cache;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.function.Function;

/**
 * How one cache should behave. Every field is optional — a spec that sets nothing gives an
 * unbounded cache that never expires, which is a memory leak wearing a hat, so set at least one
 * of {@link #maxSize} or {@link #ttl}.
 *
 * <pre>{@code
 * CacheSpec.of().maxSize(10_000).ttl(Duration.ofMinutes(10))
 * }</pre>
 *
 * <p>Mutable builder rather than a record with {@code withX} copies: it is constructed once at
 * boot inside a lambda and never shared.
 *
 * @param <K> the key type of the cache it configures
 */
public final class CacheSpec<K> {

    private long maxSize = -1;
    private Duration ttl;
    private Duration ttlAfterAccess;
    private boolean recordStats;
    private Function<? super K, ?> group;
    private Type values;

    private CacheSpec() {}

    public static <K> CacheSpec<K> of() {
        return new CacheSpec<>();
    }

    /** Maximum entries before the backend starts evicting. Negative means unbounded. */
    public CacheSpec<K> maxSize(long maxSize) {
        this.maxSize = maxSize;
        return this;
    }

    /** Entries expire this long after they were written. */
    public CacheSpec<K> ttl(Duration ttl) {
        this.ttl = ttl;
        return this;
    }

    /** Entries expire this long after they were last read or written. */
    public CacheSpec<K> ttlAfterAccess(Duration ttlAfterAccess) {
        this.ttlAfterAccess = ttlAfterAccess;
        return this;
    }

    /**
     * Records hit/miss counters for {@link Cache#stats()}.
     *
     * <p>Off by default: counting costs a pair of atomic increments on every lookup, and a cache
     * nobody is measuring should not pay for numbers nobody reads.
     */
    public CacheSpec<K> recordStats() {
        this.recordStats = true;
        return this;
    }

    /**
     * The group of each key, for {@link Cache#invalidateGroup}: every key about one customer, say,
     * dropped at once without knowing them.
     */
    public CacheSpec<K> group(Function<? super K, ?> group) {
        this.group = group;
        return this;
    }

    /** The type of the values, for a backend that stores them outside the JVM and must decode them. */
    public CacheSpec<K> values(Type values) {
        this.values = values;
        return this;
    }

    public long maxSize()                 { return maxSize; }
    public Duration ttl()                 { return ttl; }
    public Duration ttlAfterAccess()      { return ttlAfterAccess; }
    public boolean statsRecorded()        { return recordStats; }
    public boolean bounded()              { return maxSize >= 0; }
    public Function<? super K, ?> group() { return group; }
    public Type values()                  { return values; }

    /** What two requests for one cache name must agree on. A group is compared by presence only. */
    @Override
    public String toString() {
        return "maxSize=" + maxSize + " ttl=" + ttl + " ttlAfterAccess=" + ttlAfterAccess + " stats=" + recordStats
                + " grouped=" + (group != null) + " values=" + (values == null ? null : values.getTypeName());
    }
}
