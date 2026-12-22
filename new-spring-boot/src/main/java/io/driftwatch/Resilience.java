package io.driftwatch;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Retry with exponential backoff and jitter, plus a per-key circuit breaker.
 *
 * <p>Rules that keep a run honest:
 * <ul>
 *   <li>Only {@link ProviderException#retryable()} failures are retried. A 400 is never
 *       retried, so a bad request fails loudly instead of burning budget for 2 minutes.</li>
 *   <li>Backoff is capped, so a dead provider cannot stall a run indefinitely.</li>
 *   <li>A breaker opens after repeated failures, so one broken provider does not turn a
 *       200-case run into 200 slow timeouts.</li>
 * </ul>
 */
public final class Resilience {

    private final int maxAttempts;
    private final long baseBackoffMs;
    private final long maxBackoffMs;
    private final int breakerThreshold;
    private final long breakerCooldownMs;
    private final ConcurrentHashMap<String, Breaker> breakers = new ConcurrentHashMap<>();

    public Resilience(int maxAttempts, long baseBackoffMs, long maxBackoffMs,
                      int breakerThreshold, long breakerCooldownMs) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.baseBackoffMs = baseBackoffMs;
        this.maxBackoffMs = maxBackoffMs;
        this.breakerThreshold = breakerThreshold;
        this.breakerCooldownMs = breakerCooldownMs;
    }

    public static Resilience defaults() {
        return new Resilience(4, 400, 8_000, 6, 30_000);
    }

    public <T> T call(String breakerKey, Callable<T> op) throws ProviderException {
        Breaker breaker = breakers.computeIfAbsent(breakerKey, k -> new Breaker());
        breaker.admit();

        ProviderException last = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                T value = op.call();
                breaker.recordSuccess();
                return value;
            } catch (ProviderException e) {
                last = e;
                if (!e.retryable()) {
                    breaker.recordFailure();
                    throw e;
                }
                breaker.recordFailure();
                if (attempt == maxAttempts) break;
                sleep(backoff(attempt));
            } catch (RuntimeException e) {
                breaker.recordFailure();
                throw e;
            } catch (Exception e) {
                breaker.recordFailure();
                throw new ProviderException("unexpected call failure: " + e.getMessage(), false, e);
            }
        }
        throw new ProviderException(
                "exhausted " + maxAttempts + " attempts: " + (last == null ? "unknown" : last.getMessage()),
                false, last);
    }

    @FunctionalInterface
    public interface Callable<T> {
        T call() throws Exception;
    }

    private long backoff(int attempt) {
        long exp = Math.min(maxBackoffMs, baseBackoffMs * (1L << Math.min(20, attempt - 1)));
        long jitter = ThreadLocalRandom.current().nextLong(exp / 2 + 1);
        return Math.min(maxBackoffMs, exp / 2 + jitter);
    }

    private static void sleep(long ms) throws ProviderException {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new ProviderException("interrupted during backoff", false, ie);
        }
    }

    /** Simple failure-count breaker. Opens for {@code cooldown}, then allows a single probe. */
    private final class Breaker {
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private final AtomicLong openedAt = new AtomicLong(0);

        void admit() throws ProviderException {
            long opened = openedAt.get();
            if (opened == 0) return;
            long elapsed = System.currentTimeMillis() - opened;
            if (elapsed < breakerCooldownMs) {
                throw new ProviderException(
                        "circuit open, retry in " + (breakerCooldownMs - elapsed) + "ms", false);
            }
            openedAt.compareAndSet(opened, 0);
        }

        void recordSuccess() {
            consecutiveFailures.set(0);
            openedAt.set(0);
        }

        void recordFailure() {
            int n = consecutiveFailures.incrementAndGet();
            if (n >= breakerThreshold) {
                openedAt.compareAndSet(0, System.currentTimeMillis());
            }
        }
    }
}
