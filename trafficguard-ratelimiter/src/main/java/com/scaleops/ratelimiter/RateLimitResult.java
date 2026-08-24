package com.scaleops.ratelimiter;

/**
 * Immutable outcome of a single rate-limit decision.
 *
 * <p>{@code remainingTokens} reflects the bucket's state <em>after</em> the
 * decision was applied, and {@code retryAfterMillis} is a best-effort hint
 * (only meaningful when {@code allowed == false}) telling the caller how
 * long to wait before the request would likely succeed.</p>
 */
public record RateLimitResult(boolean allowed, double remainingTokens, long retryAfterMillis) {

    public static RateLimitResult allowed(double remainingTokens) {
        return new RateLimitResult(true, remainingTokens, 0L);
    }

    public static RateLimitResult denied(double remainingTokens, long retryAfterMillis) {
        return new RateLimitResult(false, remainingTokens, Math.max(0L, retryAfterMillis));
    }
}
