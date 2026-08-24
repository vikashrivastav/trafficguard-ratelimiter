package com.scaleops.ratelimiter;

/**
 * Enumerates the rate-limiting strategies supported by
 * {@link RateLimiterFactory}. Adding a new algorithm only requires a new
 * enum constant, a new {@code RateLimitingStrategy} implementation and a
 * new branch in the factory - the rest of the codebase (callers, the
 * {@link RateLimiter} contract, the client registry) is untouched.
 */
public enum RateLimitAlgorithm {
    TOKEN_BUCKET,
    LEAKY_BUCKET
}
