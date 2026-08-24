package com.scaleops.ratelimiter;

import java.util.Objects;

/**
 * Factory Method entry point for obtaining a {@link RateLimiter}. This is
 * the single place that knows how to translate a {@link RateLimitAlgorithm}
 * choice into a concrete implementation, which is what lets ScaleOps swap
 * strategies (e.g. move from Token Bucket to Leaky Bucket, or later to a
 * distributed-cache-backed implementation) by changing one call site.
 */
public final class RateLimiterFactory {

    private RateLimiterFactory() {
    }

    /**
     * Creates a new, empty rate limiter using the given algorithm. Clients
     * that are never explicitly {@link RateLimiter#registerClient} are
     * still served, falling back to {@code defaultConfig}.
     */
    public static RateLimiter create(RateLimitAlgorithm algorithm, RateLimiterConfig defaultConfig) {
        Objects.requireNonNull(algorithm, "algorithm must not be null");
        Objects.requireNonNull(defaultConfig, "defaultConfig must not be null");
        return switch (algorithm) {
            case TOKEN_BUCKET -> new TokenBucketRateLimiter(defaultConfig);
            case LEAKY_BUCKET -> new LeakyBucketRateLimiter(defaultConfig);
        };
    }

    /** Convenience overload using a conservative built-in default config. */
    public static RateLimiter create(RateLimitAlgorithm algorithm) {
        return create(algorithm, RateLimiterConfig.builder()
                .maxTokens(60)
                .refillRatePerSecond(10)
                .build());
    }
}
