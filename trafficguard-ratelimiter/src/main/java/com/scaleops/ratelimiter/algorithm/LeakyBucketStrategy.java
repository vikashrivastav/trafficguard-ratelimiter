package com.scaleops.ratelimiter.algorithm;

import com.scaleops.ratelimiter.RateLimitResult;
import com.scaleops.ratelimiter.RateLimiterConfig;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Leaky Bucket algorithm (the "queue that drains at a constant rate"
 * variant, sometimes called the Leaky Bucket as a Meter), implemented
 * lock-free with the same CAS pattern as {@link TokenBucketStrategy}.
 *
 * <p><b>Idea:</b> the bucket has a fixed capacity ({@code maxTokens},
 * reused here as the queue capacity) and "leaks" (drains) at a constant
 * {@code refillRatePerSecond} (reused here as the leak rate). A request
 * adds {@code permits} units of water to the bucket; it is allowed only
 * if the bucket does not overflow. This smooths bursts into a constant
 * outflow rate, as opposed to Token Bucket which explicitly allows
 * bursts up to capacity.</p>
 *
 * <p><b>Concurrency &amp; complexity:</b> identical guarantees to
 * {@link TokenBucketStrategy} - immutable state behind an
 * {@link AtomicReference}, compare-and-swap retry loop, O(1) per call, no
 * locks, no background threads.</p>
 */
public final class LeakyBucketStrategy implements RateLimitingStrategy {

    private final long capacity;
    private final double leakRatePerSecond;
    private final AtomicReference<State> stateRef;

    private record State(double currentLevel, long lastLeakNanos) {
    }

    public LeakyBucketStrategy(RateLimiterConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        this.capacity = config.getMaxTokens();
        this.leakRatePerSecond = config.getRefillRatePerSecond();
        // Bucket starts empty - no water queued, full capacity immediately available.
        this.stateRef = new AtomicReference<>(new State(0.0, System.nanoTime()));
    }

    @Override
    public RateLimitResult tryConsume(int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive, got " + permits);
        }

        while (true) {
            State current = stateRef.get();
            long now = System.nanoTime();

            double elapsedSeconds = Math.max(0L, now - current.lastLeakNanos()) / 1_000_000_000.0;
            double leaked = elapsedSeconds * leakRatePerSecond;
            double drainedLevel = Math.max(0.0, current.currentLevel() - leaked);

            if (drainedLevel + permits <= capacity) {
                State next = new State(drainedLevel + permits, now);
                if (stateRef.compareAndSet(current, next)) {
                    return RateLimitResult.allowed(capacity - next.currentLevel());
                }
            } else {
                State next = new State(drainedLevel, now);
                if (stateRef.compareAndSet(current, next)) {
                    double overflow = (drainedLevel + permits) - capacity;
                    long retryAfterMillis = (long) Math.ceil((overflow / leakRatePerSecond) * 1000.0);
                    return RateLimitResult.denied(capacity - drainedLevel, retryAfterMillis);
                }
            }
        }
    }

    @Override
    public long getMaxCapacity() {
        return capacity;
    }
}
