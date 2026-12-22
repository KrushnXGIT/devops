package io.driftwatch;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Append-only JSONL record of every model call and every decision.
 *
 * <p>This exists so a customer can answer "why did you tell me this migration was safe?"
 * months later: the exact prompt, the pinned snapshot, the request id, the raw output and
 * the grade are all here. Nothing is inferred after the fact.
 */
public final class AuditLog implements AutoCloseable {

    private static final int MAX_TEXT = 32_000;

    private final BufferedWriter writer;

    public AuditLog(Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        this.writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    public synchronized void record(String event, Map<String, Object> fields) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ts", Instant.now().toString());
        row.put("event", event);
        row.putAll(fields);
        try {
            writer.write(Json.MAPPER.writeValueAsString(row));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("audit write failed", e);
        }
    }

    public static void logCall(AuditLog audit, String caseId, String runId, Domain.ModelSpec model,
                               Domain.CallConfig cfg, Domain.Completion completion) {
        if (audit == null) return;
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("runId", runId);
        f.put("caseId", caseId);
        f.put("modelKey", model.key());
        f.put("requestedModel", model.model());
        f.put("snapshot", completion.modelSnapshot());
        f.put("requestId", completion.requestId());
        f.put("temperature", cfg.temperature());
        f.put("maxTokens", cfg.maxTokens());
        f.put("seed", cfg.seed());
        f.put("inputTokens", completion.inputTokens());
        f.put("outputTokens", completion.outputTokens());
        f.put("latencyMs", completion.latencyMs());
        f.put("outputHash", Json.sha256(completion.text() == null ? "" : completion.text()));
        f.put("output", clip(completion.text()));
        audit.record("call", f);
    }

    public static void logGrade(AuditLog audit, String caseId, String runId, String modelKey,
                                Domain.Grade grade) {
        if (audit == null) return;
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("runId", runId);
        f.put("caseId", caseId);
        f.put("modelKey", modelKey);
        f.put("pass", grade.pass());
        f.put("reason", clip(grade.reason()));
        audit.record("grade", f);
    }

    public static void logVerdict(AuditLog audit, String runId, String baselineKey, String candidateKey,
                                  Evaluator.Comparison c) {
        if (audit == null) return;
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("runId", runId);
        f.put("baseline", baselineKey);
        f.put("candidate", candidateKey);
        f.put("verdict", c.verdict().name());
        f.put("paired", c.paired());
        f.put("baselinePass", c.baselinePass());
        f.put("candidatePass", c.candidatePass());
        f.put("baselineOnly", c.baselineOnly());
        f.put("candidateOnly", c.candidateOnly());
        f.put("flaky", c.flaky());
        f.put("errored", c.errored());
        f.put("pValue", c.pValue());
        f.put("notes", c.notes());
        audit.record("verdict", f);
    }

    private static String clip(String s) {
        if (s == null) return null;
        return s.length() <= MAX_TEXT ? s : s.substring(0, MAX_TEXT) + "...[truncated]";
    }

    @Override
    public synchronized void close() throws IOException {
        writer.close();
    }
}
