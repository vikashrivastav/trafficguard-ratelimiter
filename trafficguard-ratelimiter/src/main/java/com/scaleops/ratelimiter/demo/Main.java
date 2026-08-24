package com.scaleops.ratelimiter.demo;

import com.scaleops.ratelimiter.InstrumentedRateLimiter;
import com.scaleops.ratelimiter.RateLimitAlgorithm;
import com.scaleops.ratelimiter.RateLimitResult;
import com.scaleops.ratelimiter.RateLimiter;
import com.scaleops.ratelimiter.RateLimiterConfig;
import com.scaleops.ratelimiter.RateLimiterFactory;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runnable demonstration of TrafficGuard: the in-memory, multi-tenant
 * rate limiter core module. Exercises every requirement from the brief -
 * configurable per-client limits, O(1) token-bucket accounting, safe
 * concurrent access from many threads, and algorithm swapping - end to
 * end, printing a readable report to stdout.
 */
public final class Main {

    public static void main(String[] args) throws InterruptedException {
        banner("TrafficGuard API Rate Limiter - Core Service Demo");

        demoBasicBurstAndRefill();
        demoPerClientIsolation();
        demoConcurrencyStressTest();
        demoAlgorithmSwap();
        demoInstrumentedDecorator();

        banner("All demo scenarios completed successfully.");
    }

    // ------------------------------------------------------------------
    // 1. Single-threaded burst + refill behaviour of the Token Bucket
    // ------------------------------------------------------------------
    private static void demoBasicBurstAndRefill() throws InterruptedException {
        section("1. Basic burst + refill (Token Bucket)");

        RateLimiterConfig config = RateLimiterConfig.builder()
                .maxTokens(5)
                .refillRatePerSecond(5) // 5 tokens/sec => 1 token every 200ms
                .build();

        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        String client = "client-burst-demo";
        limiter.registerClient(client, config);

        System.out.println("Config: maxTokens=5, refillRatePerSecond=5");
        System.out.println("Firing 7 immediate requests (bucket starts full at 5 tokens):");
        for (int i = 1; i <= 7; i++) {
            RateLimitResult result = limiter.acquire(client, 1);
            System.out.printf("  request #%d -> %-7s remaining=%.2f retryAfterMs=%d%n",
                    i, result.allowed() ? "ALLOWED" : "DENIED", result.remainingTokens(), result.retryAfterMillis());
        }

        System.out.println("Sleeping 600ms to let ~3 tokens refill...");
        Thread.sleep(600);

        System.out.println("Firing 3 more requests after refill window:");
        for (int i = 1; i <= 3; i++) {
            RateLimitResult result = limiter.acquire(client, 1);
            System.out.printf("  request #%d -> %-7s remaining=%.2f retryAfterMs=%d%n",
                    i, result.allowed() ? "ALLOWED" : "DENIED", result.remainingTokens(), result.retryAfterMillis());
        }
    }

    // ------------------------------------------------------------------
    // 2. Different clients hold fully independent configuration/state
    // ------------------------------------------------------------------
    private static void demoPerClientIsolation() {
        section("2. Per-client configurability & isolation");

        RateLimiterConfig defaultConfig = RateLimiterConfig.builder()
                .maxTokens(20)
                .refillRatePerSecond(10)
                .build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, defaultConfig);

        RateLimiterConfig freeTier = RateLimiterConfig.builder().maxTokens(3).refillRatePerSecond(1).build();
        RateLimiterConfig enterpriseTier = RateLimiterConfig.builder().maxTokens(50).refillRatePerSecond(25).build();

        limiter.registerClient("tenant-free", freeTier);
        limiter.registerClient("tenant-enterprise", enterpriseTier);
        // "tenant-unregistered" is never registered -> falls back to defaultConfig lazily.

        System.out.println("tenant-free (maxTokens=3): consuming 4 requests");
        for (int i = 1; i <= 4; i++) {
            System.out.printf("  #%d -> %s%n", i, limiter.tryAcquire("tenant-free") ? "ALLOWED" : "DENIED");
        }

        System.out.println("tenant-enterprise (maxTokens=50): consuming 4 requests");
        for (int i = 1; i <= 4; i++) {
            System.out.printf("  #%d -> %s%n", i, limiter.tryAcquire("tenant-enterprise") ? "ALLOWED" : "DENIED");
        }

        System.out.println("tenant-unregistered (falls back to default maxTokens=20): consuming 4 requests");
        for (int i = 1; i <= 4; i++) {
            System.out.printf("  #%d -> %s%n", i, limiter.tryAcquire("tenant-unregistered") ? "ALLOWED" : "DENIED");
        }

        System.out.println("=> Exhausting tenant-free did not affect tenant-enterprise or the default tenant.");
    }

    // ------------------------------------------------------------------
    // 3. Heavy concurrent load against a single client id
    // ------------------------------------------------------------------
    private static void demoConcurrencyStressTest() throws InterruptedException {
        section("3. Concurrency stress test (race-condition safety)");

        long capacity = 200;
        double refillRatePerSecond = 100;
        RateLimiterConfig config = RateLimiterConfig.builder()
                .maxTokens(capacity)
                .refillRatePerSecond(refillRatePerSecond)
                .build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        String client = "shared-hot-client";
        limiter.registerClient(client, config);

        int threadCount = 32;
        int requestsPerThread = 2000;
        int totalRequests = threadCount * requestsPerThread;

        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threadCount);
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger denied = new AtomicInteger();

        for (int t = 0; t < threadCount; t++) {
            pool.submit(() -> {
                try {
                    startGate.await();
                    for (int i = 0; i < requestsPerThread; i++) {
                        if (limiter.tryAcquire(client)) {
                            allowed.incrementAndGet();
                        } else {
                            denied.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneGate.countDown();
                }
            });
        }

        System.out.printf("Launching %d threads x %d requests = %d total, all hitting client id '%s'%n",
                threadCount, requestsPerThread, totalRequests, client);

        long startNanos = System.nanoTime();
        startGate.countDown();
        doneGate.await();
        long elapsedNanos = System.nanoTime() - startNanos;
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        double elapsedSeconds = elapsedNanos / 1_000_000_000.0;
        // Theoretical ceiling: whatever was in the bucket (<= capacity) plus
        // whatever could have refilled during the wall-clock test duration.
        long theoreticalMax = capacity + (long) Math.ceil(refillRatePerSecond * elapsedSeconds) + 1;

        System.out.printf("Elapsed: %.3fs  Allowed: %d  Denied: %d  Sum: %d (expected %d)%n",
                elapsedSeconds, allowed.get(), denied.get(), allowed.get() + denied.get(), totalRequests);
        System.out.printf("Theoretical max allowed given capacity+refill window: %d%n", theoreticalMax);

        boolean sumMatches = (allowed.get() + denied.get()) == totalRequests;
        boolean withinBudget = allowed.get() <= theoreticalMax;
        boolean noOverGrant = allowed.get() <= totalRequests;

        System.out.println("Every request accounted for exactly once: " + (sumMatches ? "PASS" : "FAIL"));
        System.out.println("No more permits granted than capacity+refill allow: " + (withinBudget ? "PASS" : "FAIL"));

        if (!sumMatches || !withinBudget || !noOverGrant) {
            throw new IllegalStateException("Concurrency stress test detected a race condition!");
        }
        System.out.println("=> No race conditions detected under heavy concurrent load.");
    }

    // ------------------------------------------------------------------
    // 4. Swapping the underlying algorithm without touching call sites
    // ------------------------------------------------------------------
    private static void demoAlgorithmSwap() {
        section("4. Swapping strategies: Token Bucket vs Leaky Bucket");

        RateLimiterConfig config = RateLimiterConfig.builder()
                .maxTokens(4)
                .refillRatePerSecond(2)
                .build();

        RateLimiter tokenBucket = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        RateLimiter leakyBucket = RateLimiterFactory.create(RateLimitAlgorithm.LEAKY_BUCKET, config);
        tokenBucket.registerClient("client-x", config);
        leakyBucket.registerClient("client-x", config);

        System.out.println("Identical config (maxTokens=4, rate=2/s) run against both algorithms:");
        System.out.print("  TOKEN_BUCKET : ");
        for (int i = 0; i < 6; i++) {
            System.out.print(tokenBucket.tryAcquire("client-x") ? "A " : "D ");
        }
        System.out.println();

        System.out.print("  LEAKY_BUCKET : ");
        for (int i = 0; i < 6; i++) {
            System.out.print(leakyBucket.tryAcquire("client-x") ? "A " : "D ");
        }
        System.out.println();
        System.out.println("=> Same RateLimiter interface, same config object, different algorithm behind it.");
    }

    // ------------------------------------------------------------------
    // 5. Decorator pattern adding metrics without touching the core
    // ------------------------------------------------------------------
    private static void demoInstrumentedDecorator() {
        section("5. Metrics via decorator (open/closed extension)");

        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(5).refillRatePerSecond(1).build();
        RateLimiter core = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        InstrumentedRateLimiter instrumented = new InstrumentedRateLimiter(core);
        instrumented.registerClient("client-metrics", config);

        for (int i = 0; i < 8; i++) {
            instrumented.tryAcquire("client-metrics");
        }

        System.out.printf("client-metrics -> allowed=%d denied=%d%n",
                instrumented.getAllowedCount("client-metrics"), instrumented.getDeniedCount("client-metrics"));
        System.out.println("=> Metrics collected transparently; RateLimiter callers are unaware of the wrapper.");
    }

    private static void banner(String text) {
        String line = "=".repeat(Math.max(70, text.length() + 4));
        System.out.println();
        System.out.println(line);
        System.out.println(text);
        System.out.println(line);
    }

    private static void section(String text) {
        System.out.println();
        System.out.println("--- " + text + " " + "-".repeat(Math.max(0, 65 - text.length())));
    }
}
