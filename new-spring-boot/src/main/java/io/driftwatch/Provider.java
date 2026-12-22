package io.driftwatch;

/** A chat-completion backend. Implementations must be thread-safe. */
public interface Provider {

    String name();

    /**
     * Performs exactly one model call. Retries, circuit breaking and budgeting are the
     * caller's job ({@link Resilience}, {@link BudgetGuard}) so every provider gets the
     * same guarantees.
     */
    Domain.Completion complete(
            Domain.ModelSpec model,
            String system,
            String user,
            Domain.CallConfig config) throws ProviderException;

    /** Approximate cost in USD-micros (1e-6 USD) for a call of the given size. */
    default long estimateMicroUsd(int inputTokens, int outputTokens) {
        return 0L;
    }
}
