# TrafficGuard API Rate Limiter — Core Service

A lightweight, high-throughput, **in-memory** rate limiter for a
multi-tenant microservice platform, built with the **standard Java SDK
only** (no third-party rate-limiting libraries). Designed to sit in front
of API endpoints today and be swapped for a distributed-cache-backed
implementation later without touching any calling code.

## Requirements coverage

| Requirement | How it's met |
|---|---|
| Token Bucket / Leaky Bucket from scratch | `TokenBucketStrategy` and `LeakyBucketStrategy` (both from-scratch, `java.util.concurrent.atomic` only) |
| Concurrency support, no race conditions | Lock-free compare-and-swap loop over an immutable state snapshot per bucket; verified with a 50-thread / 25,000-request stress test |
| Configurable per client ID | `RateLimiterConfig` (`maxTokens`, `refillRatePerSecond`) registered per client via `registerClient(clientId, config)` |
| Thread-safe in-memory storage | `ConcurrentHashMap<String, RateLimitingStrategy>` + `ConcurrentHashMap<String, RateLimiterConfig>`, atomic `computeIfAbsent` for first-touch bucket creation |
| No third-party rate-limiting libraries | Only `java.util.concurrent.*`, `java.util.*` — zero external dependencies |
| O(1) request validation | Each `tryConsume` call does fixed-size math (no loops over data, no scans) and a bounded CAS retry only under real contention |
| Clean OOP / swappable strategies | `RateLimiter` interface + `RateLimitingStrategy` interface (Strategy), `AbstractRateLimiter` (Template Method), `RateLimiterFactory` (Factory), `InstrumentedRateLimiter` (Decorator) |

## Design

```
RateLimiter                     <-- public contract, algorithm-agnostic
   ▲
   ├── AbstractRateLimiter      <-- ConcurrentHashMap bookkeeping, shared by all strategies
   │      ▲
   │      ├── TokenBucketRateLimiter   -> creates TokenBucketStrategy per client
   │      └── LeakyBucketRateLimiter   -> creates LeakyBucketStrategy per client
   │
   └── InstrumentedRateLimiter  <-- decorator adding allowed/denied metrics

RateLimitingStrategy             <-- per-client bucket algorithm contract
   ├── TokenBucketStrategy       <-- lock-free CAS, tokens refill continuously
   └── LeakyBucketStrategy       <-- lock-free CAS, queue drains continuously

RateLimiterFactory.create(RateLimitAlgorithm.TOKEN_BUCKET | LEAKY_BUCKET, config)
```

* **`RateLimiter`** — the interface every caller programs against
  (`tryAcquire`, `acquire`, `registerClient`, `removeClient`,
  `hasClient`). Callers never know or care which algorithm is behind it.
* **`AbstractRateLimiter`** — owns the two `ConcurrentHashMap`s (config
  per client, live bucket per client) and the client-registration
  lifecycle. Subclasses only implement `createStrategy(config)`
  (Template Method + Factory Method combined), so adding a third
  algorithm later means writing one small class, not touching this one.
* **`RateLimitingStrategy`** — the actual algorithm. Each client gets its
  own instance, so there is no cross-client locking or contention.
  Implementations hold an `AtomicReference<State>` to an **immutable**
  state record (`tokens`/`currentLevel` + `lastTimestamp`) and update it
  via a compare-and-swap retry loop:
  1. Read current state.
  2. Compute how much has refilled/leaked since `lastTimestamp` (pure
     math, O(1)).
  3. Decide allow/deny and compute the candidate next state.
  4. `compareAndSet(current, next)` — if another thread mutated the
     bucket in the meantime, retry from step 1 with fresh data.

  This is **lock-free** (no `synchronized`, no explicit locks, no
  thread ever blocks another), correct under arbitrary interleavings
  (a decision only becomes durable at a successful CAS, so no two
  threads can ever double-spend the same token), and **O(1)** — the
  retry loop only spins under genuine contention on the same client and
  each iteration does constant work.
* **`RateLimiterFactory`** — single place that maps
  `RateLimitAlgorithm.TOKEN_BUCKET` / `LEAKY_BUCKET` to a concrete
  `RateLimiter`. Swapping strategies for the whole service is a one-line
  change.
* **`InstrumentedRateLimiter`** — Decorator around any `RateLimiter` that
  transparently tracks allowed/denied counts per client using
  `LongAdder` (tuned for high-write counters), demonstrating that new
  cross-cutting concerns (metrics, logging, alerting) can be added
  without modifying the core classes (open/closed principle).
* **`RateLimitResult`** — immutable record carrying `allowed`,
  `remainingTokens`, and `retryAfterMillis`, enough detail to build a
  `429 Too Many Requests` response with a `Retry-After` header.

## Why lock-free CAS instead of `synchronized`?

A `synchronized` method per bucket would also be correct (and is a
perfectly valid alternative implementation of `RateLimitingStrategy`),
but under high contention it serializes all requests for a hot client
onto a single lock, causing threads to block and context-switch. The
CAS approach lets threads make independent progress: a failed CAS just
means "recompute with newer data," which is cheap, versus a failed lock
acquisition, which parks the thread. Since the state object is a small
immutable record, the CAS loop has effectively zero allocation pressure
and stays O(1) even under bursts of contention.

## Project layout

```
trafficguard-ratelimiter/
├── build.sh                     # javac compile (no Maven required)
├── run.sh                       # runs the interactive demo
├── test.sh                      # runs the dependency-free test suite
├── src/main/java/com/scaleops/ratelimiter/
│   ├── RateLimiter.java                 (interface)
│   ├── RateLimiterConfig.java           (immutable config + builder)
│   ├── RateLimitResult.java             (immutable decision record)
│   ├── RateLimitAlgorithm.java          (enum: TOKEN_BUCKET, LEAKY_BUCKET)
│   ├── AbstractRateLimiter.java         (shared ConcurrentHashMap bookkeeping)
│   ├── TokenBucketRateLimiter.java
│   ├── LeakyBucketRateLimiter.java
│   ├── RateLimiterFactory.java          (factory)
│   ├── InstrumentedRateLimiter.java     (metrics decorator)
│   ├── algorithm/
│   │   ├── RateLimitingStrategy.java    (interface)
│   │   ├── TokenBucketStrategy.java     (lock-free CAS impl)
│   │   └── LeakyBucketStrategy.java     (lock-free CAS impl)
│   └── demo/Main.java                   (runnable end-to-end demo)
└── src/test/java/com/scaleops/ratelimiter/
    ├── Assertions.java                  (tiny assert helpers, no framework)
    └── RateLimiterTestSuite.java        (12 tests incl. concurrency stress test)
```

## Running it

Requires a JDK (17+ recommended; the scripts also compile fine on JDK 11+
since no preview features are used other than records, which need 16+).
No Maven/Gradle/network access needed — just `javac`/`java`.

```bash
./build.sh   # compiles main + test sources into ./out
./run.sh     # runs the interactive demo (5 scenarios, see below)
./test.sh    # runs the 12-test verification suite
```

If `java`/`javac` aren't already on your `PATH`, the scripts also check
`$HOME/.jdk/*/bin` and `/usr/lib/jvm/*/bin` automatically.

### What the demo shows (`./run.sh`)

1. **Basic burst + refill** — a client bursts past its `maxTokens`,
   gets denied with a `retryAfterMillis` hint, then is allowed again
   once tokens refill.
2. **Per-client configurability & isolation** — three different
   configs (`free`, `enterprise`, unregistered/default) proven not to
   interfere with each other.
3. **Concurrency stress test** — 32 threads × 2,000 requests
   (64,000 total) hammering one client id simultaneously; the demo
   asserts every request was accounted for exactly once and that no
   more permits were granted than capacity + refill allow, i.e. **no
   race conditions / no double-spending**.
4. **Algorithm swap** — the identical `RateLimiterConfig` run through
   `TOKEN_BUCKET` and `LEAKY_BUCKET` behind the same `RateLimiter`
   interface.
5. **Metrics decorator** — `InstrumentedRateLimiter` wrapping a core
   limiter to collect per-client allow/deny counts with zero changes
   to the core classes.

### What the test suite covers (`./test.sh`)

12 tests, including functional correctness (burst limits, refill
timing, invalid input rejection), multi-tenant isolation (per-client
config, default fallback, client removal), both algorithms, the
metrics decorator, and two dedicated concurrency tests:

* `testConcurrentAccessNeverExceedsCapacityPlusRefill` — 50 threads ×
  500 requests against one client; asserts the total granted permits
  never exceeds `capacity + refill-during-test-window`.
* `testConcurrentDifferentClientsDoNotInterfere` — 20 clients × 5
  threads each running concurrently, asserting per-client isolation
  holds up under real thread interleaving.

## Extending

* **New algorithm** (e.g. sliding-window log/counter): implement
  `RateLimitingStrategy`, add a `RateLimiterAlgorithm` enum constant,
  add one branch to `RateLimiterFactory`. No other code changes.
* **Swap to a distributed cache** (e.g. Redis) later: implement
  `RateLimiter` directly (skip `AbstractRateLimiter`, since there's no
  local map to manage) using Redis `INCR`/Lua scripts for the same
  token-bucket math — callers keep using the same interface.
* **Expose over HTTP / gRPC**: wrap a `RateLimiter` instance behind
  whatever endpoint framework the platform standardizes on; this
  module deliberately has zero framework dependencies so it can be
  embedded anywhere.
