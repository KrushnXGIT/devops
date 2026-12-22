package io.driftwatch;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic in-process provider used by {@code --self-test}.
 *
 * <p>It exists so an operator can prove that mounts, permissions, the report, the audit log
 * and the cache all work without spending a cent or holding an API key. It is deliberately
 * not wired into the normal provider list: you cannot accidentally run a real migration
 * against it.
 */
public final class MockProvider implements Provider {

    private final String reply;
    private final AtomicInteger counter = new AtomicInteger();

    public MockProvider(String reply) {
        this.reply = reply;
    }

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public Domain.Completion complete(Domain.ModelSpec model, String system, String user,
                                      Domain.CallConfig config) {
        return new Domain.Completion(reply, "mock-" + counter.incrementAndGet(),
                model.key(), 8, 2, 0L);
    }
}
