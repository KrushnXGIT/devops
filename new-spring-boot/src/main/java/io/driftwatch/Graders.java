package io.driftwatch;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Grading ladder. Cheapest and most deterministic checks run first; the LLM judge is only
 * used when the case explicitly asks for it.
 *
 * <p>A grader either returns a {@link Domain.Grade} or throws {@link Unusable}. Unusable
 * means "we could not form an opinion" — never "it failed". That distinction is what stops
 * a broken judge from being reported as a regression.
 */
public final class Graders {

    /** Raised when a grade cannot be produced reliably. The case is excluded, not failed. */
    public static final class Unusable extends RuntimeException {
        public Unusable(String message) {
            super(message);
        }
    }

    public interface Grader {
        Domain.Grade grade(Domain.Case c, String output);
    }

    private Graders() {}

    public static Grader create(Domain.GraderSpec spec, Provider judgeProvider, Domain.ModelSpec judgeModel) {
        if (spec == null || spec.type() == null) {
            throw new IllegalArgumentException("case is missing a grader");
        }
        Map<String, Object> cfg = spec.config() == null ? Map.of() : spec.config();
        return switch (spec.type().toLowerCase(Locale.ROOT)) {
            case "exact" -> new Exact(cfg);
            case "contains" -> new Contains(cfg);
            case "regex" -> new Regex(cfg);
            case "json" -> new JsonShape(cfg);
            case "judge" -> new Judge(cfg, judgeProvider, judgeModel);
            default -> throw new IllegalArgumentException("unknown grader type: " + spec.type());
        };
    }

    static String normalize(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    // ---------------------------------------------------------------- exact

    static final class Exact implements Grader {
        private final boolean caseSensitive;

        Exact(Map<String, Object> cfg) {
            this.caseSensitive = Boolean.parseBoolean(String.valueOf(cfg.getOrDefault("caseSensitive", "false")));
        }

        @Override
        public Domain.Grade grade(Domain.Case c, String output) {
            String a = normalize(output);
            String b = normalize(c.reference());
            boolean pass = caseSensitive ? a.equals(b) : a.equalsIgnoreCase(b);
            return new Domain.Grade(pass, pass ? "exact match" : "expected: " + b);
        }
    }

    // ------------------------------------------------------------- contains

    static final class Contains implements Grader {
        private final String needle;

        Contains(Map<String, Object> cfg) {
            this.needle = String.valueOf(cfg.get("value"));
        }

        @Override
        public Domain.Grade grade(Domain.Case c, String output) {
            boolean pass = normalize(output).toLowerCase(Locale.ROOT)
                    .contains(normalize(needle).toLowerCase(Locale.ROOT));
            return new Domain.Grade(pass, pass ? "contains required text" : "missing: " + needle);
        }
    }

    // ---------------------------------------------------------------- regex

    static final class Regex implements Grader {
        private final Pattern pattern;
        private final boolean mustMatch;

        Regex(Map<String, Object> cfg) {
            String p = String.valueOf(cfg.get("pattern"));
            int flags = 0;
            Object f = cfg.get("flags");
            if (f != null) {
                String fs = String.valueOf(f).toLowerCase(Locale.ROOT);
                if (fs.contains("i")) flags |= Pattern.CASE_INSENSITIVE;
                if (fs.contains("m")) flags |= Pattern.MULTILINE;
                if (fs.contains("s")) flags |= Pattern.DOTALL;
            }
            try {
                this.pattern = Pattern.compile(p, flags);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("invalid regex in case grader: " + p, e);
            }
            this.mustMatch = !"false".equalsIgnoreCase(String.valueOf(cfg.getOrDefault("mustMatch", "true")));
        }

        @Override
        public Domain.Grade grade(Domain.Case c, String output) {
            boolean found = pattern.matcher(output == null ? "" : output).find();
            boolean pass = found == mustMatch;
            return new Domain.Grade(pass, pass
                    ? (mustMatch ? "pattern matched" : "pattern absent as required")
                    : (mustMatch ? "pattern not found: " + pattern : "unexpected pattern: " + pattern));
        }
    }

    // ----------------------------------------------------------- json shape

    static final class JsonShape implements Grader {
        private final List<String> required;

        JsonShape(Map<String, Object> cfg) {
            Object r = cfg.getOrDefault("required", List.of());
            this.required = r instanceof List<?> list
                    ? list.stream().map(String::valueOf).toList()
                    : List.of();
        }

        @Override
        public Domain.Grade grade(Domain.Case c, String output) {
            JsonNode root;
            try {
                root = Json.MAPPER.readTree(stripFences(output));
            } catch (Exception e) {
                return new Domain.Grade(false, "output is not valid JSON");
            }
            for (String path : required) {
                if (!hasPath(root, path)) {
                    return new Domain.Grade(false, "missing required field: " + path);
                }
            }
            return new Domain.Grade(true, "valid JSON with all required fields");
        }

        private static String stripFences(String s) {
            if (s == null) return "";
            String t = s.strip();
            if (t.startsWith("```")) {
                int nl = t.indexOf('\n');
                if (nl > 0) t = t.substring(nl + 1);
                if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
            }
            return t.strip();
        }

        private static boolean hasPath(JsonNode root, String path) {
            JsonNode node = root;
            for (String part : path.split("\\.")) {
                if (node == null || node.isMissingNode()) return false;
                if (part.endsWith("]")) {
                    int br = part.indexOf('[');
                    String field = part.substring(0, br);
                    int idx = Integer.parseInt(part.substring(br + 1, part.length() - 1));
                    node = node.path(field);
                    if (!node.isArray() || node.size() <= idx) return false;
                    node = node.get(idx);
                } else {
                    node = node.path(part);
                }
            }
            return node != null && !node.isMissingNode() && !node.isNull();
        }
    }

    // ---------------------------------------------------------------- judge

    /**
     * Rubric scoring against a reference answer. Absolute scoring (not pairwise) on purpose:
     * pairwise judging is sensitive to answer order, and swapping positions doubles cost
     * without removing the bias. A fixed reference plus a fixed judge is more stable.
     */
    static final class Judge implements Grader {
        private static final String SYSTEM = """
                You are a strict evaluator. You are given a task, a reference answer, and a
                candidate answer. Score the candidate from 1 to 5 on how well it satisfies the
                task and matches the intent of the reference. 1 = wrong or unusable,
                3 = partially correct, 5 = fully correct and well-formed.
                Reply with JSON only, exactly: {"score": <integer 1-5>, "reason": "<short>"}
                """;

        private final String rubric;
        private final int threshold;
        private final Provider provider;
        private final Domain.ModelSpec model;

        Judge(Map<String, Object> cfg, Provider provider, Domain.ModelSpec model) {
            this.rubric = cfg.get("rubric") == null ? "" : String.valueOf(cfg.get("rubric"));
            this.threshold = Integer.parseInt(String.valueOf(cfg.getOrDefault("threshold", "4")));
            this.provider = provider;
            this.model = model;
        }

        @Override
        public Domain.Grade grade(Domain.Case c, String output) {
            if (provider == null || model == null) {
                throw new Unusable("judge grader requires a judge model");
            }
            String user = "TASK:\n" + c.prompt()
                    + "\n\nREFERENCE:\n" + (c.reference() == null ? "(none)" : c.reference())
                    + "\n\nRUBRIC:\n" + (rubric.isBlank() ? "(use the default rubric)" : rubric)
                    + "\n\nCANDIDATE:\n" + output;

            RuntimeException last = null;
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    Domain.Completion comp = provider.complete(
                            model, SYSTEM, user, new Domain.CallConfig(0.0, 256, 42L, null));
                    int score = parseScore(comp.text());
                    boolean pass = score >= threshold;
                    return new Domain.Grade(pass, "judge score " + score + "/5 (threshold " + threshold + ")");
                } catch (ProviderException e) {
                    last = new Unusable("judge call failed: " + e.getMessage());
                } catch (RuntimeException e) {
                    last = e;
                }
            }
            if (last instanceof Unusable u) throw u;
            throw new Unusable("judge output unparseable after 2 attempts");
        }

        private static int parseScore(String text) {
            String t = text == null ? "" : text.strip();
            if (t.startsWith("```")) {
                int nl = t.indexOf('\n');
                if (nl > 0) t = t.substring(nl + 1);
                if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
            }
            try {
                JsonNode node = Json.MAPPER.readTree(t.strip());
                JsonNode score = node.get("score");
                if (score == null || !score.canConvertToInt()) {
                    throw new Unusable("judge reply missing integer score");
                }
                int v = score.asInt();
                if (v < 1 || v > 5) throw new Unusable("judge score out of range: " + v);
                return v;
            } catch (Unusable u) {
                throw u;
            } catch (Exception e) {
                throw new Unusable("judge reply is not JSON");
            }
        }
    }
}
