package io.driftwatch;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Hard spend cap. Checked before every call and settled after.
 *
 * <p>Deliberately dumb and monotonic: if the estimate is wrong in the customer's favour
 * that is fine; overrunning the cap is not. {@link #reserve(long)} throws
 * {@link BudgetExceeded} before any provider is contacted, so a runaway run costs the
 * customer nothing beyond the cap.
 */
public final class BudgetGuard {

    public static final class BudgetExceeded extends RuntimeException {
        public BudgetExceeded(String message) {
            super(message);
        }
    }

    private final long capMicroUsd;
    private final AtomicLong committed = new AtomicLong();
    private final AtomicLong settled = new AtomicLong();

    public BudgetGuard(long capMicroUsd) {
        this.capMicroUsd = capMicroUsd;
    }

    public static BudgetGuard unlimited() {
        return new BudgetGuard(Long.MAX_VALUE / 2);
    }

    /** Throws if accepting this call would breach the cap. Does not mutate on failure. */
    public void reserve(long estimateMicroUsd) {
        long est = Math.max(0, estimateMicroUsd);
        while (true) {
            long current = committed.get();
            if (current + est > capMicroUsd) {
                throw new BudgetExceeded(
                        "budget cap of " + fmt(capMicroUsd) + " USD would be exceeded "
                                + "(committed " + fmt(current) + ", next " + fmt(est) + ")");
            }
            if (committed.compareAndSet(current, current + est)) return;
        }
    }

    /** Replaces the reservation with the actual cost. */
    public void settle(long estimateMicroUsd, long actualMicroUsd) {
        long est = Math.max(0, estimateMicroUsd);
        long actual = Math.max(0, actualMicroUsd);
        committed.addAndGet(actual - est);
        settled.addAndGet(actual);
    }

    public long spentMicroUsd() {
        return settled.get();
    }

    public long committedMicroUsd() {
        return committed.get();
    }

    public long capMicroUsd() {
        return capMicroUsd;
    }

    private static String fmt(long micros) {
        return String.format("%.4f", micros / 1_000_000.0);
    }
}
