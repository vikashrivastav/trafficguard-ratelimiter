package com.scaleops.ratelimiter.algorithm;

import com.scaleops.ratelimiter.RateLimitResult;

/**
 * A single-client bucket implementing one rate-limiting algorithm
 * (Token Bucket, Leaky Bucket, ...). Instances are created per client id
 * and hold all mutable state for that client, so there is never any
 * cross-client contention.
 *
 * <p>Implementations MUST be safe under concurrent invocation from
 * multiple threads and MUST run in O(1) time per call - no locks held for
 * unbounded periods, no scans over other clients' data.</p>
 */
public interface RateLimitingStrategy {

    /**
     * Attempts to atomically consume {@code permits} units of capacity.
     *
     * @param permits number of permits requested, must be &gt; 0
     * @return the decision, including remaining capacity and (if denied)
     *         a retry-after hint
     */
    RateLimitResult tryConsume(int permits);

    /** The configured maximum capacity of this bucket. */
    long getMaxCapacity();
}
