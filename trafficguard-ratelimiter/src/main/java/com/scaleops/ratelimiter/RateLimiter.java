package com.scaleops.ratelimiter;

/**
 * Public contract for a multi-tenant rate limiter.
 *
 * <p>Every method is keyed by an opaque {@code clientId} (tenant id, API
 * key, IP address, etc.) so a single instance safely serves many callers
 * at once. Implementations must be thread-safe: concurrent calls for the
 * same or different client ids must never corrupt bucket state or allow
 * more permits through than the configured capacity/refill rate permits.</p>
 *
 * <p>This interface intentionally has no knowledge of *how* permits are
 * tracked (token bucket, leaky bucket, sliding window, ...) so that the
 * underlying algorithm can be swapped via {@link RateLimiterFactory}
 * without touching any calling code (Strategy pattern).</p>
 */
public interface RateLimiter {

    /**
     * Attempts to consume a single permit for {@code clientId}.
     *
     * @return {@code true} if the request is allowed, {@code false} if it
     *         should be rejected/throttled.
     */
    boolean tryAcquire(String clientId);

    /**
     * Attempts to consume {@code permits} permits for {@code clientId} in
     * one atomic operation (all-or-nothing).
     */
    boolean tryAcquire(String clientId, int permits);

    /**
     * Same as {@link #tryAcquire(String, int)} but returns full detail
     * (remaining capacity, suggested retry-after) useful for building
     * {@code 429 Too Many Requests} responses with a {@code Retry-After}
     * header.
     */
    RateLimitResult acquire(String clientId, int permits);

    /**
     * Registers (or replaces) the configuration for a specific client and
     * resets its bucket. Calling this again for the same client id is how
     * operators change limits at runtime (e.g. a tenant upgrades their
     * plan).
     */
    void registerClient(String clientId, RateLimiterConfig config);

    /**
     * Removes all state tracked for a client, freeing memory. Returns
     * {@code true} if the client had existing state.
     */
    boolean removeClient(String clientId);

    /** Whether the given client currently has a bucket allocated. */
    boolean hasClient(String clientId);
}
