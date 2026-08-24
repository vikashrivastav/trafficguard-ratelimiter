package com.scaleops.ratelimiter;

import com.scaleops.ratelimiter.algorithm.LeakyBucketStrategy;
import com.scaleops.ratelimiter.algorithm.RateLimitingStrategy;

/**
 * {@link RateLimiter} backed by the Leaky Bucket algorithm. Best suited
 * for downstream systems that need traffic smoothed to a strictly
 * constant outflow rate rather than allowing bursts.
 */
public final class LeakyBucketRateLimiter extends AbstractRateLimiter {

    public LeakyBucketRateLimiter(RateLimiterConfig defaultConfig) {
        super(defaultConfig);
    }

    @Override
    protected RateLimitingStrategy createStrategy(RateLimiterConfig config) {
        return new LeakyBucketStrategy(config);
    }
}
