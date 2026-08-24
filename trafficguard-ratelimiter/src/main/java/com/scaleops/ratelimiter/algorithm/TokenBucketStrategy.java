package com.scaleops.ratelimiter.algorithm;

import com.scaleops.ratelimiter.RateLimitResult;
import com.scaleops.ratelimiter.RateLimiterConfig;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Classic Token Bucket algorithm, lock-free and safe for unbounded
 * concurrent access from many threads.
 *
 * <p><b>Idea:</b> a bucket holds up to {@code maxTokens} tokens. Tokens
 * are added continuously at {@code refillRatePerSecond} (lazily computed
 * on demand rather than via a background thread/timer - this keeps the
 * design purely in-memory with zero scheduled work). A request consumes
 * one token per permit; if not enough tokens are available the request is
 * denied without any tokens being spent.</p>
 *
 * <p><b>Concurrency:</b> state (current token count + last refill
 * timestamp) is stored as a single immutable {@link State} record behind
 * an {@link AtomicReference}. Each call reads the current state, computes
 * the next state, and attempts a {@code compareAndSet}. On contention the
 * loop retries with fresh data - there is no blocking, no synchronized
 * block, and no possibility of a lost update or double-spend, because a
 * successful CAS is the single point where a decision becomes durable.</p>
 *
 * <p><b>Complexity:</b> O(1) per call (amortized - a CAS retry only
 * happens under real contention on the *same* client and is itself O(1)
 * work).</p>
 */
public final class TokenBucketStrategy implements RateLimitingStrategy {

    private final long maxTokens;
    private final double refillRatePerSecond;
    private final AtomicReference<State> stateRef;

    /** Immutable snapshot of bucket state at a point in time. */
    private record State(double tokens, long lastRefillNanos) {
    }

    public TokenBucketStrategy(RateLimiterConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        this.maxTokens = config.getMaxTokens();
        this.refillRatePerSecond = config.getRefillRatePerSecond();
        // Buckets start full, which is the conventional Token Bucket default
        // and lets a client immediately burst up to its configured capacity.
        this.stateRef = new AtomicReference<>(new State(this.maxTokens, System.nanoTime()));
    }

    @Override
    public RateLimitResult tryConsume(int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive, got " + permits);
        }

        while (true) {
            State current = stateRef.get();
            long now = System.nanoTime();

            double elapsedSeconds = Math.max(0L, now - current.lastRefillNanos()) / 1_000_000_000.0;
            double refilledTokens = Math.min(maxTokens, current.tokens() + elapsedSeconds * refillRatePerSecond);

            if (refilledTokens >= permits) {
                State next = new State(refilledTokens - permits, now);
                if (stateRef.compareAndSet(current, next)) {
                    return RateLimitResult.allowed(next.tokens());
                }
                // Someone else mutated the bucket concurrently - retry with fresh state.
            } else {
                // Deny, but still persist the refill progress so elapsed time is not
                // lost between now and the next attempt.
                State next = new State(refilledTokens, now);
                if (stateRef.compareAndSet(current, next)) {
                    double deficit = permits - refilledTokens;
                    long retryAfterMillis = (long) Math.ceil((deficit / refillRatePerSecond) * 1000.0);
                    return RateLimitResult.denied(refilledTokens, retryAfterMillis);
                }
                // CAS lost the race - retry with fresh state.
            }
        }
    }

    @Override
    public long getMaxCapacity() {
        return maxTokens;
    }
}
