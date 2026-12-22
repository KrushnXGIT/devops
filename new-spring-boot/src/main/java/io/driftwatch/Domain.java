package io.driftwatch;

import java.util.List;
import java.util.Map;

/** Core value types. Deliberately immutable. */
public final class Domain {
    private Domain() {}

    /**
     * A model identity. {@code snapshot} is the pinned, dated version string the provider
     * reports back (e.g. {@code claude-opus-5-6-20261221}). We always record it, because a
     * provider silently repointing a model name is the single most common source of
     * "the results changed and nobody knows why".
     */
    public record ModelSpec(String provider, String model, String snapshot) {
        public String key() {
            String v = (snapshot != null && !snapshot.isBlank()) ? snapshot : model;
            return provider + ":" + v;
        }
    }

    /** Generation parameters. Deterministic by default: temperature 0 and a fixed seed. */
    public record CallConfig(double temperature, int maxTokens, long seed, String system) {
        public static CallConfig deterministic(long seed) {
            return new CallConfig(0.0, 2048, seed, null);
        }
    }

    /** How to judge a single output. {@code type} is one of: exact, contains, regex, json, judge. */
    public record GraderSpec(String type, Map<String, Object> config) {}

    /** One test case: a prompt, an optional reference answer, and a grader. */
    public record Case(String id, String prompt, String reference, GraderSpec grader) {}

    /** One model call, with full provenance for the audit trail. */
    public record Completion(
            String text,
            String requestId,
            String modelSnapshot,
            int inputTokens,
            int outputTokens,
            long latencyMs) {}

    /** The result of grading one output. */
    public record Grade(boolean pass, String reason) {}

    /**
     * All runs of one case against one model.
     *
     * <p>{@code flaky} is set when repeated runs at temperature 0 disagree with themselves.
     * A flaky case is never counted in a verdict: the noise is in the model, not the migration.
     */
    public record CaseModelOutcome(
            String caseId,
            String modelKey,
            List<Grade> runs,
            boolean flaky,
            String error) {

        /** Majority vote across runs. Only meaningful when {@link #usable()} is true. */
        public boolean passed() {
            if (!usable()) return false;
            long ok = runs.stream().filter(Grade::pass).count();
            return ok * 2 >= runs.size();
        }

        /** A case is usable only if every run completed and the model agreed with itself. */
        public boolean usable() {
            return error == null && !flaky && runs != null && !runs.isEmpty();
        }

        public double agreement() {
            if (runs == null || runs.isEmpty()) return 0.0;
            long ok = runs.stream().filter(Grade::pass).count();
            long bad = runs.size() - ok;
            return (double) Math.max(ok, bad) / runs.size();
        }
    }
}
