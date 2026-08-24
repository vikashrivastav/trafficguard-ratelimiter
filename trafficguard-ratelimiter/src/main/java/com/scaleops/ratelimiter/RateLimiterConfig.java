package com.scaleops.ratelimiter;

import java.util.Objects;

/**
 * Immutable, per-client configuration for a rate limiter bucket.
 *
 * <p>Two knobs are exposed, matching both the Token Bucket and Leaky Bucket
 * mental models:</p>
 * <ul>
 *   <li>{@code maxTokens} - the bucket capacity (burst size for Token
 *       Bucket, queue capacity for Leaky Bucket).</li>
 *   <li>{@code refillRatePerSecond} - tokens added per second (Token
 *       Bucket) or the constant leak/drain rate (Leaky Bucket).</li>
 * </ul>
 *
 * <p>Built via {@link Builder} so call sites read clearly, e.g.:</p>
 * <pre>{@code
 * RateLimiterConfig cfg = RateLimiterConfig.builder()
 *         .maxTokens(50)
 *         .refillRatePerSecond(10)
 *         .build();
 * }</pre>
 */
public final class RateLimiterConfig {

    private final long maxTokens;
    private final double refillRatePerSecond;

    private RateLimiterConfig(Builder builder) {
        this.maxTokens = builder.maxTokens;
        this.refillRatePerSecond = builder.refillRatePerSecond;
    }

    public long getMaxTokens() {
        return maxTokens;
    }

    public double getRefillRatePerSecond() {
        return refillRatePerSecond;
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RateLimiterConfig that)) return false;
        return maxTokens == that.maxTokens
                && Double.compare(that.refillRatePerSecond, refillRatePerSecond) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(maxTokens, refillRatePerSecond);
    }

    @Override
    public String toString() {
        return "RateLimiterConfig{maxTokens=" + maxTokens
                + ", refillRatePerSecond=" + refillRatePerSecond + "}";
    }

    public static final class Builder {
        private long maxTokens = 100;
        private double refillRatePerSecond = 10.0;

        private Builder() {
        }

        public Builder maxTokens(long maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder refillRatePerSecond(double refillRatePerSecond) {
            this.refillRatePerSecond = refillRatePerSecond;
            return this;
        }

        public RateLimiterConfig build() {
            if (maxTokens <= 0) {
                throw new IllegalArgumentException("maxTokens must be positive, got " + maxTokens);
            }
            if (refillRatePerSecond <= 0) {
                throw new IllegalArgumentException(
                        "refillRatePerSecond must be positive, got " + refillRatePerSecond);
            }
            return new RateLimiterConfig(this);
        }
    }
}
