package io.driftwatch;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilienceTest {

    private static Resilience fast(int attempts, int breakerThreshold) {
        return new Resilience(attempts, 1, 2, breakerThreshold, 60_000);
    }

    @Test
    void retriesRetryableThenSucceeds() throws Exception {
        Resilience r = fast(4, 10);
        AtomicInteger attempts = new AtomicInteger();
        String out = r.call("k", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new ProviderException("429", true, 429, null);
            }
            return "ok";
        });
        assertEquals("ok", out);
        assertEquals(3, attempts.get());
    }

    @Test
    void doesNotRetryClientErrors() {
        Resilience r = fast(4, 10);
        AtomicInteger attempts = new AtomicInteger();
        ProviderException e = assertThrows(ProviderException.class, () -> r.call("k", () -> {
            attempts.incrementAndGet();
            throw new ProviderException("400", false, 400, null);
        }));
        assertEquals(1, attempts.get());
        assertEquals(400, e.status());
        assertFalse(e.retryable());
    }

    @Test
    void givesUpAfterMaxAttempts() {
        Resilience r = fast(3, 10);
        AtomicInteger attempts = new AtomicInteger();
        ProviderException e = assertThrows(ProviderException.class, () -> r.call("k", () -> {
            attempts.incrementAndGet();
            throw new ProviderException("500", true, 500, null);
        }));
        assertEquals(3, attempts.get());
        assertFalse(e.retryable());
    }

    @Test
    void breakerOpensAfterThresholdAndFailsFast() {
        Resilience r = fast(1, 2);
        for (int i = 0; i < 2; i++) {
            assertThrows(ProviderException.class, () -> r.call("same-key", () -> {
                throw new ProviderException("502", true, 502, null);
            }));
        }
        AtomicInteger calls = new AtomicInteger();
        ProviderException e = assertThrows(ProviderException.class, () -> r.call("same-key", () -> {
            calls.incrementAndGet();
            return "ok";
        }));
        assertEquals(0, calls.get(), "breaker should reject without calling");
        assertTrue(e.getMessage().contains("circuit open"));
    }

    @Test
    void breakerIsPerKey() throws Exception {
        Resilience r = fast(1, 1);
        assertThrows(ProviderException.class, () -> r.call("a", () -> {
            throw new ProviderException("502", true, 502, null);
        }));
        assertEquals("ok", r.call("b", () -> "ok"));
    }

    @Test
    void budgetReserveRejectsOverCapAndSettleReleases() {
        BudgetGuard b = new BudgetGuard(1_000_000);
        b.reserve(600_000);
        assertThrows(BudgetGuard.BudgetExceeded.class, () -> b.reserve(600_000));
        assertEquals(600_000, b.committedMicroUsd());
        b.settle(600_000, 100_000);
        assertEquals(100_000, b.spentMicroUsd());
        assertEquals(100_000, b.committedMicroUsd());
        b.reserve(800_000); // now fits
    }

    @Test
    void unlimitedNeverTrips() {
        BudgetGuard b = BudgetGuard.unlimited();
        for (int i = 0; i < 1000; i++) b.reserve(1_000_000_000L);
        assertEquals(1_000_000_000_000L, b.committedMicroUsd());
    }
}
