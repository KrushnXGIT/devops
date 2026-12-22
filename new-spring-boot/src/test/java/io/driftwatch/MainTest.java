package io.driftwatch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MainTest {

    @Test
    void parsesPinnedSnapshotAndPlainModels() {
        var pinned = Main.parseModel("anthropic:claude-opus-5-6@20261221");
        assertEquals("anthropic", pinned.provider());
        assertEquals("claude-opus-5-6", pinned.model());
        assertEquals("20261221", pinned.snapshot());
        assertEquals("anthropic:20261221", pinned.key());

        var plain = Main.parseModel("openai:gpt-5.4");
        assertNull(plain.snapshot());
        assertEquals("openai:gpt-5.4", plain.key());
    }

    @Test
    void rejectsMalformedModelSpec() {
        assertThrows(IllegalArgumentException.class, () -> Main.parseModel("gpt-5"));
        assertThrows(IllegalArgumentException.class, () -> Main.parseModel(":gpt-5"));
        assertThrows(IllegalArgumentException.class, () -> Main.parseModel("openai:"));
    }

    @Test
    void loadsValidCases(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("cases.json");
        Files.writeString(file, """
                [
                  {"id":"a","prompt":"p","reference":"r","grader":{"type":"exact","config":{}}},
                  {"id":"b","prompt":"p2","reference":"r2","grader":{"type":"json","config":{"required":["x"]}}}
                ]
                """, StandardCharsets.UTF_8);
        List<Domain.Case> cases = Main.loadCases(file);
        assertEquals(2, cases.size());
        assertEquals("a", cases.get(0).id());
        assertEquals("json", cases.get(1).grader().type());
    }

    @Test
    void rejectsDuplicateIds(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("dup.json");
        Files.writeString(file, """
                [
                  {"id":"a","prompt":"p","reference":"r","grader":{"type":"exact","config":{}}},
                  {"id":"a","prompt":"q","reference":"r","grader":{"type":"exact","config":{}}}
                ]
                """, StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> Main.loadCases(file));
    }

    @Test
    void rejectsJudgeCaseWithoutReference(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("judge.json");
        Files.writeString(file, """
                [{"id":"a","prompt":"p","grader":{"type":"judge","config":{}}}]
                """, StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> Main.loadCases(file));
    }

    @Test
    void missingCasesFileGivesActionableError(@TempDir Path tmp) {
        String missing = tmp.resolve("nope.json").toString();
        var e = assertThrows(IllegalArgumentException.class, () -> Main.run(new String[]{
                "--cases", missing,
                "--baseline", "openai:gpt-5.4",
                "--candidate", "openai:gpt-5.5"}));
        assertTrue(e.getMessage().contains("cases file not found"), e.getMessage());
        assertTrue(e.getMessage().contains(missing), e.getMessage());
        assertTrue(e.getMessage().contains("mounted"), e.getMessage());
    }

    @Test
    void selfTestNeedsNoKeysAndProducesSafeReport(@TempDir Path tmp) throws Exception {
        Path out = tmp.resolve("report.md");
        Path audit = tmp.resolve("audit.jsonl");
        Path cache = tmp.resolve("cache");

        Main.run(new String[]{
                "--self-test",
                "--out", out.toString(),
                "--audit", audit.toString(),
                "--cache", cache.toString()});

        String report = Files.readString(out, StandardCharsets.UTF_8);
        assertTrue(report.contains("SAFE TO MIGRATE"), report);
        assertTrue(report.contains("| Passed | 20 / 20 | 20 / 20 |"), report);
        assertTrue(Files.size(audit) > 0, "audit log should be written");
        assertTrue(Files.list(cache).findAny().isPresent(), "cache should contain entries");
    }
}
