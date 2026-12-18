package dev.relism.flash.ext.cache.caffeine;

import dev.relism.flash.App;
import dev.relism.flash.Module;
import dev.relism.flash.ext.cache.CacheManager;

/**
 * An in-process {@link CacheManager} backed by Caffeine.
 *
 * <pre>{@code
 * app.install(new CaffeineCacheModule());
 * }</pre>
 *
 * <p>No configuration. Each cache declares its own size and TTL where it is built, because those
 * are properties of what is being cached, not of the process caching it. One module holds one
 * manager: installed in several apps, it gives them the same caches.
 */
public final class CaffeineCacheModule implements Module {

    private final CacheManager manager = new CaffeineCacheManager();

    /** The manager this module installs, for code built outside an app. */
    public CacheManager manager() {
        return manager;
    }

    @Override
    public void install(App app) {
        app.add(CacheManager.class, manager);
    }
}
