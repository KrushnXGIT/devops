package io.driftwatch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Content-addressed cache of model outputs.
 *
 * <p>The key is a hash of everything that determines the output: case id, pinned snapshot,
 * temperature, max tokens, seed, system prompt and run index. Two consequences:
 * <ul>
 *   <li>Re-running a report never re-charges the customer for work already done.</li>
 *   <li>A result is reproducible from the cache even after a provider deprecates the model.</li>
 * </ul>
 */
public final class IdempotencyStore {

    private final Path dir;

    public IdempotencyStore(Path dir) {
        this.dir = dir;
    }

    public static IdempotencyStore disabled() {
        return new IdempotencyStore(null);
    }

    public static String key(String caseId, Domain.ModelSpec model, Domain.CallConfig cfg, int runIndex) {
        String material = String.join("\u0000",
                caseId,
                model.key(),
                Double.toString(cfg.temperature()),
                Integer.toString(cfg.maxTokens()),
                Long.toString(cfg.seed()),
                String.valueOf(cfg.system()),
                Integer.toString(runIndex));
        return Json.sha256(material);
    }

    public Optional<Domain.Completion> get(String key) {
        if (dir == null) return Optional.empty();
        Path file = dir.resolve(key + ".json");
        if (!Files.isRegularFile(file)) return Optional.empty();
        try {
            return Optional.of(Json.MAPPER.readValue(Files.readString(file, StandardCharsets.UTF_8),
                    Domain.Completion.class));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public void put(String key, Domain.Completion completion) {
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(key + ".json"),
                    Json.MAPPER.writeValueAsString(completion),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            // A cache miss is not a correctness problem; swallow and carry on.
        }
    }
}
