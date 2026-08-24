package com.scaleops.ratelimiter;

import com.scaleops.ratelimiter.algorithm.RateLimitingStrategy;
import com.scaleops.ratelimiter.algorithm.TokenBucketStrategy;

/**
 * {@link RateLimiter} backed by the Token Bucket algorithm. Best suited
 * for APIs that want to allow short bursts up to a client's configured
 * capacity while enforcing a steady long-run rate.
 */
public final class TokenBucketRateLimiter extends AbstractRateLimiter {

    public TokenBucketRateLimiter(RateLimiterConfig defaultConfig) {
        super(defaultConfig);
    }

    @Override
    protected RateLimitingStrategy createStrategy(RateLimiterConfig config) {
        return new TokenBucketStrategy(config);
    }
}
