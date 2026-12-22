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
}
