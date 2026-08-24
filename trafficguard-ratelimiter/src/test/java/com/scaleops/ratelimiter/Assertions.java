package com.scaleops.ratelimiter;

/**
 * Minimal, dependency-free assertion helpers so the test suite can run
 * with nothing but {@code javac}/{@code java} - no JUnit or other
 * third-party test framework required, matching the brief's "standard
 * Java SDK only" constraint even for the verification tooling.
 */
final class Assertions {

    private Assertions() {
    }

    static void assertTrue(String message, boolean condition) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    static void assertFalse(String message, boolean condition) {
        assertTrue(message, !condition);
    }

    static void assertEquals(String message, long expected, long actual) {
        if (expected != actual) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    static void assertLessOrEqual(String message, double actual, double bound) {
        if (actual > bound) {
            throw new AssertionError(message + " (actual=" + actual + " > bound=" + bound + ")");
        }
    }

    static void fail(String message) {
        throw new AssertionError(message);
    }
}
