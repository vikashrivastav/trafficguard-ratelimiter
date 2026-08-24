package com.scaleops.ratelimiter;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.scaleops.ratelimiter.Assertions.assertEquals;
import static com.scaleops.ratelimiter.Assertions.assertFalse;
import static com.scaleops.ratelimiter.Assertions.assertLessOrEqual;
import static com.scaleops.ratelimiter.Assertions.assertTrue;
import static com.scaleops.ratelimiter.Assertions.fail;

/**
 * Self-contained regression/verification suite for the TrafficGuard core
 * module. Every {@code testXxx()} method is discovered via reflection and
 * run in isolation; failures are reported individually and the process
 * exits with a non-zero status if anything fails, so this doubles as a
 * CI gate without needing JUnit/TestNG/Mockito.
 */
public final class RateLimiterTestSuite {

    public static void main(String[] args) throws Exception {
        RateLimiterTestSuite suite = new RateLimiterTestSuite();
        List<Method> testMethods = new ArrayList<>();
        for (Method m : RateLimiterTestSuite.class.getDeclaredMethods()) {
            if (m.getName().startsWith("test") && m.getParameterCount() == 0) {
                testMethods.add(m);
            }
        }
        testMethods.sort((a, b) -> a.getName().compareTo(b.getName()));

        int passed = 0;
        int failed = 0;
        System.out.println("Running " + testMethods.size() + " tests...\n");

        for (Method m : testMethods) {
            String name = m.getName();
            try {
                m.setAccessible(true);
                m.invoke(suite);
                System.out.println("[PASS] " + name);
                passed++;
            } catch (InvocationTargetException ite) {
                Throwable cause = ite.getCause();
                System.out.println("[FAIL] " + name + " -> " + cause);
                failed++;
            } catch (Exception e) {
                System.out.println("[FAIL] " + name + " -> " + e);
                failed++;
            }
        }

        System.out.println("\n" + passed + " passed, " + failed + " failed, total " + testMethods.size());
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------
    // Functional correctness
    // ------------------------------------------------------------------

    void testTokenBucketBurstRespectsCapacity() {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(5).refillRatePerSecond(1).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        limiter.registerClient("c1", config);

        for (int i = 0; i < 5; i++) {
            assertTrue("token " + i + " should be allowed inside capacity", limiter.tryAcquire("c1"));
        }
        assertFalse("6th immediate request should exceed capacity", limiter.tryAcquire("c1"));
    }

    void testTokenBucketRefillsOverTime() throws InterruptedException {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(2).refillRatePerSecond(10).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        limiter.registerClient("c2", config);

        assertTrue("first token allowed", limiter.tryAcquire("c2"));
        assertTrue("second token allowed", limiter.tryAcquire("c2"));
        assertFalse("bucket should be empty now", limiter.tryAcquire("c2"));

        Thread.sleep(150); // 10 tokens/sec * 0.15s = 1.5 tokens refilled

        assertTrue("token should be available after refill window", limiter.tryAcquire("c2"));
    }

    void testInvalidPermitsRejected() {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(5).refillRatePerSecond(1).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        limiter.registerClient("c3", config);

        try {
            limiter.acquire("c3", 0);
            fail("expected IllegalArgumentException for zero permits");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            limiter.acquire("c3", -1);
            fail("expected IllegalArgumentException for negative permits");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    void testInvalidConfigRejected() {
        try {
            RateLimiterConfig.builder().maxTokens(0).refillRatePerSecond(1).build();
            fail("expected IllegalArgumentException for zero maxTokens");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        try {
            RateLimiterConfig.builder().maxTokens(10).refillRatePerSecond(0).build();
            fail("expected IllegalArgumentException for zero refill rate");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    // ------------------------------------------------------------------
    // Multi-tenant configurability & isolation
    // ------------------------------------------------------------------

    void testPerClientConfigurationIsolated() {
        RateLimiterConfig defaultConfig = RateLimiterConfig.builder().maxTokens(100).refillRatePerSecond(50).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, defaultConfig);

        RateLimiterConfig tiny = RateLimiterConfig.builder().maxTokens(1).refillRatePerSecond(1).build();
        RateLimiterConfig large = RateLimiterConfig.builder().maxTokens(1000).refillRatePerSecond(500).build();
        limiter.registerClient("small-tenant", tiny);
        limiter.registerClient("large-tenant", large);

        assertTrue("small tenant's single token should be allowed", limiter.tryAcquire("small-tenant"));
        assertFalse("small tenant should be exhausted after 1 request", limiter.tryAcquire("small-tenant"));

        for (int i = 0; i < 500; i++) {
            assertTrue("large tenant should tolerate many requests", limiter.tryAcquire("large-tenant"));
        }
    }

    void testUnregisteredClientFallsBackToDefault() {
        RateLimiterConfig defaultConfig = RateLimiterConfig.builder().maxTokens(3).refillRatePerSecond(1).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, defaultConfig);

        assertFalse("client should not be tracked before first request", limiter.hasClient("never-registered"));
        assertTrue("first request should lazily create bucket from default config", limiter.tryAcquire("never-registered"));
        assertTrue("client should now be tracked", limiter.hasClient("never-registered"));
    }

    void testRemoveClientClearsState() {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(2).refillRatePerSecond(1).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        limiter.registerClient("temp-client", config);
        assertTrue("client should exist right after registration", limiter.hasClient("temp-client"));

        assertTrue("remove should report existing state removed", limiter.removeClient("temp-client"));
        assertFalse("client should no longer be tracked", limiter.hasClient("temp-client"));
        assertFalse("removing again should report nothing removed", limiter.removeClient("temp-client"));
    }

    // ------------------------------------------------------------------
    // Leaky bucket algorithm sanity check
    // ------------------------------------------------------------------

    void testLeakyBucketRespectsCapacity() {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(3).refillRatePerSecond(1).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.LEAKY_BUCKET, config);
        limiter.registerClient("leaky-client", config);

        for (int i = 0; i < 3; i++) {
            assertTrue("request " + i + " should fit in empty leaky bucket", limiter.tryAcquire("leaky-client"));
        }
        assertFalse("4th immediate request should overflow the bucket", limiter.tryAcquire("leaky-client"));
    }

    void testLeakyBucketDrainsOverTime() throws InterruptedException {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(1).refillRatePerSecond(10).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.LEAKY_BUCKET, config);
        limiter.registerClient("leaky-drain", config);

        assertTrue("fills the single slot", limiter.tryAcquire("leaky-drain"));
        assertFalse("bucket is full immediately after", limiter.tryAcquire("leaky-drain"));

        Thread.sleep(150); // drains 1.5 units at 10/sec

        assertTrue("slot should be free again after draining", limiter.tryAcquire("leaky-drain"));
    }

    // ------------------------------------------------------------------
    // Decorator behaviour
    // ------------------------------------------------------------------

    void testInstrumentedDecoratorCountsMatchOutcomes() {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(3).refillRatePerSecond(1).build();
        InstrumentedRateLimiter limiter = new InstrumentedRateLimiter(
                RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config));
        limiter.registerClient("metrics-client", config);

        for (int i = 0; i < 5; i++) {
            limiter.tryAcquire("metrics-client");
        }

        assertEquals("allowed count should equal capacity", 3, limiter.getAllowedCount("metrics-client"));
        assertEquals("denied count should equal overflow", 2, limiter.getDeniedCount("metrics-client"));
    }

    // ------------------------------------------------------------------
    // Concurrency correctness (the core requirement of the brief)
    // ------------------------------------------------------------------

    void testConcurrentAccessNeverExceedsCapacityPlusRefill() throws Exception {
        long capacity = 100;
        double refillRatePerSecond = 200;
        RateLimiterConfig config = RateLimiterConfig.builder()
                .maxTokens(capacity)
                .refillRatePerSecond(refillRatePerSecond)
                .build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);
        String client = "race-client";
        limiter.registerClient(client, config);

        int threadCount = 50;
        int requestsPerThread = 500;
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

        long start = System.nanoTime();
        startGate.countDown();
        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        double elapsedSeconds = (System.nanoTime() - start) / 1_000_000_000.0;
        pool.shutdown();

        assertTrue("all worker threads should finish within timeout", finished);
        int total = threadCount * requestsPerThread;
        assertEquals("every request must be counted exactly once (allowed+denied)",
                total, allowed.get() + denied.get());

        long theoreticalMax = capacity + (long) Math.ceil(refillRatePerSecond * elapsedSeconds) + 1;
        assertLessOrEqual("allowed permits must never exceed capacity + refill during the run",
                allowed.get(), theoreticalMax);
    }

    void testConcurrentDifferentClientsDoNotInterfere() throws Exception {
        RateLimiterConfig config = RateLimiterConfig.builder().maxTokens(50).refillRatePerSecond(25).build();
        RateLimiter limiter = RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET, config);

        int clientCount = 20;
        int threadsPerClient = 5;
        int requestsPerThread = 50; // 5*50 = 250 attempts per client against capacity 50

        for (int c = 0; c < clientCount; c++) {
            limiter.registerClient("iso-client-" + c, config);
        }

        ExecutorService pool = Executors.newFixedThreadPool(clientCount * threadsPerClient);
        CountDownLatch doneGate = new CountDownLatch(clientCount * threadsPerClient);
        AtomicInteger[] allowedPerClient = new AtomicInteger[clientCount];
        for (int c = 0; c < clientCount; c++) {
            allowedPerClient[c] = new AtomicInteger();
        }

        for (int c = 0; c < clientCount; c++) {
            final int clientIndex = c;
            final String clientId = "iso-client-" + c;
            for (int t = 0; t < threadsPerClient; t++) {
                pool.submit(() -> {
                    try {
                        for (int i = 0; i < requestsPerThread; i++) {
                            if (limiter.tryAcquire(clientId)) {
                                allowedPerClient[clientIndex].incrementAndGet();
                            }
                        }
                    } finally {
                        doneGate.countDown();
                    }
                });
            }
        }

        boolean finished = doneGate.await(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertTrue("all worker threads should finish within timeout", finished);

        for (int c = 0; c < clientCount; c++) {
            // Each client independently caps out around its own capacity (50),
            // never inflated by other clients' traffic and never zero.
            assertTrue("client " + c + " should have been granted some permits", allowedPerClient[c].get() > 0);
            assertLessOrEqual("client " + c + " should not exceed capacity + small refill margin",
                    allowedPerClient[c].get(), 60);
        }
        assertEquals("exactly the configured number of clients should be tracked",
                clientCount, ((AbstractRateLimiter) limiter).trackedClientCount());
    }
}
