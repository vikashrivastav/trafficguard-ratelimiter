package com.scaleops.ratelimiter;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Decorator that wraps any {@link RateLimiter} and transparently records
 * allowed/denied counters per client, without the wrapped implementation
 * (or its callers) needing to know metrics exist. Demonstrates that new
 * cross-cutting behaviour (metrics, logging, alerting) can be layered on
 * top of the core interface without modifying it - open/closed principle.
 *
 * <p>{@link LongAdder} is used instead of {@link java.util.concurrent.atomic.AtomicLong}
 * because it is optimized for the high-write/low-read pattern typical of
 * request counters under heavy concurrent load.</p>
 */
public final class InstrumentedRateLimiter implements RateLimiter {

    private final RateLimiter delegate;
    private final ConcurrentMap<String, LongAdder> allowedCounts = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, LongAdder> deniedCounts = new ConcurrentHashMap<>();

    public InstrumentedRateLimiter(RateLimiter delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    @Override
    public boolean tryAcquire(String clientId) {
        return tryAcquire(clientId, 1);
    }

    @Override
    public boolean tryAcquire(String clientId, int permits) {
        return acquire(clientId, permits).allowed();
    }

    @Override
    public RateLimitResult acquire(String clientId, int permits) {
        RateLimitResult result = delegate.acquire(clientId, permits);
        ConcurrentMap<String, LongAdder> target = result.allowed() ? allowedCounts : deniedCounts;
        target.computeIfAbsent(clientId, k -> new LongAdder()).increment();
        return result;
    }

    @Override
    public void registerClient(String clientId, RateLimiterConfig config) {
        delegate.registerClient(clientId, config);
    }

    @Override
    public boolean removeClient(String clientId) {
        allowedCounts.remove(clientId);
        deniedCounts.remove(clientId);
        return delegate.removeClient(clientId);
    }

    @Override
    public boolean hasClient(String clientId) {
        return delegate.hasClient(clientId);
    }

    public long getAllowedCount(String clientId) {
        LongAdder adder = allowedCounts.get(clientId);
        return adder == null ? 0L : adder.sum();
    }

    public long getDeniedCount(String clientId) {
        LongAdder adder = deniedCounts.get(clientId);
        return adder == null ? 0L : adder.sum();
    }
}
