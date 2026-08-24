package com.scaleops.ratelimiter;

import com.scaleops.ratelimiter.algorithm.RateLimitingStrategy;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Template-method base class shared by all {@link RateLimiter}
 * implementations. It owns the multi-tenant bookkeeping - two
 * {@link ConcurrentHashMap}s mapping client id to configuration and to
 * the live bucket - and delegates the actual token/leak math to a
 * pluggable {@link RateLimitingStrategy} produced by
 * {@link #createStrategy(RateLimiterConfig)} (Template Method + Strategy
 * pattern combined). Concrete subclasses ({@link TokenBucketRateLimiter},
 * {@link LeakyBucketRateLimiter}) only need to say *which* strategy to
 * instantiate; all the thread-safety and lifecycle handling lives here
 * exactly once.
 *
 * <p><b>Storage:</b> {@code ConcurrentHashMap} gives lock-striped,
 * thread-safe access; {@link ConcurrentHashMap#computeIfAbsent} is used
 * for bucket creation so that two threads racing to make the very first
 * request for a brand-new client id cannot create two competing buckets
 * (only one wins atomically, per the {@code ConcurrentHashMap} contract).
 * Every operation - get, put, computeIfAbsent - is O(1) on average.</p>
 */
public abstract class AbstractRateLimiter implements RateLimiter {

    private final ConcurrentMap<String, RateLimiterConfig> configs = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, RateLimitingStrategy> buckets = new ConcurrentHashMap<>();
    private final RateLimiterConfig defaultConfig;

    protected AbstractRateLimiter(RateLimiterConfig defaultConfig) {
        this.defaultConfig = Objects.requireNonNull(defaultConfig, "defaultConfig must not be null");
    }

    /** Factory method: build the algorithm-specific bucket for a config. */
    protected abstract RateLimitingStrategy createStrategy(RateLimiterConfig config);

    @Override
    public void registerClient(String clientId, RateLimiterConfig config) {
        Objects.requireNonNull(clientId, "clientId must not be null");
        Objects.requireNonNull(config, "config must not be null");
        configs.put(clientId, config);
        // Replacing the bucket means limits take effect immediately with a
        // freshly-initialized (full) allowance under the new configuration.
        buckets.put(clientId, createStrategy(config));
    }

    @Override
    public boolean removeClient(String clientId) {
        Objects.requireNonNull(clientId, "clientId must not be null");
        configs.remove(clientId);
        return buckets.remove(clientId) != null;
    }

    @Override
    public boolean hasClient(String clientId) {
        return buckets.containsKey(clientId);
    }

    @Override
    public boolean tryAcquire(String clientId) {
        return tryAcquire(clientId, 1);
    }

    @Override
    public boolean tryAcquire(String clientId, int permits) {
        return acquire(clientId, permits).allowed();
    }

    @Override
    public RateLimitResult acquire(String clientId, int permits) {
        Objects.requireNonNull(clientId, "clientId must not be null");
        // Atomic lazy-init: exactly one bucket is ever created per client id,
        // even if many threads call acquire() for a brand-new id at once.
        RateLimitingStrategy bucket = buckets.computeIfAbsent(clientId,
                id -> createStrategy(configs.computeIfAbsent(id, k -> defaultConfig)));
        return bucket.tryConsume(permits);
    }

    /** Number of distinct clients currently tracked (for diagnostics/tests). */
    public int trackedClientCount() {
        return buckets.size();
    }
}
