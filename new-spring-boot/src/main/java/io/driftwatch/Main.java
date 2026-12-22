package io.driftwatch;

import com.fasterxml.jackson.core.type.TypeReference;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Command-line entry point. */
public final class Main {

    private Main() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception e) {
            System.err.println("driftwatch: " + e.getMessage());
            System.exit(2);
        }
    }

    static void run(String[] args) throws Exception {
        Map<String, String> a = parse(args);
        if (a.containsKey("help") || args.length == 0) {
            usage();
            return;
        }

        if (a.containsKey("self-test")) {
            selfTest(a);
            return;
        }

        Path casesPath = Path.of(required(a, "cases"));
        if (!Files.isRegularFile(casesPath)) {
            throw new IllegalArgumentException("cases file not found: " + casesPath
                    + " — check the file exists and the directory is mounted (e.g. -v /opt/driftwatch:/work)");
        }
        Domain.ModelSpec baseline = parseModel(required(a, "baseline"));
        Domain.ModelSpec candidate = parseModel(required(a, "candidate"));
        Domain.ModelSpec judge = a.containsKey("judge") ? parseModel(a.get("judge")) : null;

        List<Domain.Case> cases = loadCases(casesPath);

        Map<String, Provider> providers = new LinkedHashMap<>();
        for (Domain.ModelSpec m : new Domain.ModelSpec[]{baseline, candidate, judge}) {
            if (m != null && !providers.containsKey(m.provider())) {
                providers.put(m.provider(), buildProvider(m.provider()));
            }
        }

        Provider judgeProvider = judge == null ? null : providers.get(judge.provider());
        Runner.GraderFactory graders = spec -> Graders.create(spec, judgeProvider, judge);

        Runner.ModelCaller caller = new Runner.ModelCaller() {
            @Override
            public Domain.Completion call(Domain.ModelSpec model, String system, String user,
                                          Domain.CallConfig cfg) throws ProviderException {
                Provider p = providers.get(model.provider());
                if (p == null) throw new ProviderException("unknown provider: " + model.provider(), false);
                return p.complete(model, system, user, cfg);
            }

            @Override
            public long estimateMicroUsd(Domain.ModelSpec model, int inputTokens, int outputTokens) {
                Provider p = providers.get(model.provider());
                return p == null ? 0L : p.estimateMicroUsd(inputTokens, outputTokens);
            }
        };

        int runs = intArg(a, "runs", 3);
        long seed = longArg(a, "seed", 7L);
        int maxTokens = intArg(a, "max-tokens", 2048);
        String system = a.get("system");
        String runId = a.getOrDefault("run-id", "run-" + Long.toString(System.currentTimeMillis(), 36));

        Evaluator.Config evalCfg = new Evaluator.Config(
                intArg(a, "min-cases", 20),
                doubleArg(a, "flake-tolerance", 0.20),
                doubleArg(a, "error-tolerance", 0.05),
                doubleArg(a, "alpha", 0.05));

        BudgetGuard budget = a.containsKey("budget-usd")
                ? new BudgetGuard(Math.round(doubleArg(a, "budget-usd", 0) * 1_000_000.0))
                : BudgetGuard.unlimited();

        IdempotencyStore cache = a.containsKey("cache")
                ? new IdempotencyStore(Path.of(a.get("cache")))
                : IdempotencyStore.disabled();

        AuditLog audit = a.containsKey("audit") ? new AuditLog(Path.of(a.get("audit"))) : null;
        try {
            Runner runner = new Runner(caller, graders, cache, audit, budget, Resilience.defaults(),
                    new Runner.Config(runs, seed, maxTokens, system, runId));

            Runner.Result result = runner.run(cases, baseline, candidate, evalCfg);

            String judgeDesc = judge == null ? null : judge.key();
            String markdown = Report.markdown(runId, baseline.key(), candidate.key(),
                    cases, result, evalCfg, judgeDesc);

            if (a.containsKey("out")) {
                Path out = Path.of(a.get("out"));
                if (out.toAbsolutePath().getParent() != null) {
                    Files.createDirectories(out.toAbsolutePath().getParent());
                }
                Files.writeString(out, markdown, StandardCharsets.UTF_8);
            } else {
                System.out.print(markdown);
            }

            Evaluator.Comparison cmp = result.comparison();
            System.err.printf("verdict=%s paired=%d baselineOnly=%d candidateOnly=%d flaky=%d errored=%d p=%.4f%n",
                    cmp.verdict(), cmp.paired(), cmp.baselineOnly(), cmp.candidateOnly(),
                    cmp.flaky(), cmp.errored(), cmp.pValue());
        } finally {
            if (audit != null) audit.close();
        }
    }

    /**
     * Runs the full pipeline against a deterministic in-process provider. Needs no API
     * keys and no network; proves mount, permissions, cache, audit and report wiring.
     */
    static void selfTest(Map<String, String> a) throws Exception {
        List<Domain.Case> cases = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            cases.add(new Domain.Case("self-" + i, "Reply with exactly: ok", "ok",
                    new Domain.GraderSpec("exact", Map.of())));
        }

        MockProvider mock = new MockProvider("ok");
        Runner.GraderFactory graders = spec -> Graders.create(spec, null, null);
        Runner.ModelCaller caller = new Runner.ModelCaller() {
            @Override
            public Domain.Completion call(Domain.ModelSpec model, String system, String user,
                                          Domain.CallConfig cfg) {
                return mock.complete(model, system, user, cfg);
            }
        };

        BudgetGuard budget = a.containsKey("budget-usd")
                ? new BudgetGuard(Math.round(doubleArg(a, "budget-usd", 0) * 1_000_000.0))
                : BudgetGuard.unlimited();
        IdempotencyStore cache = a.containsKey("cache")
                ? new IdempotencyStore(Path.of(a.get("cache")))
                : IdempotencyStore.disabled();
        AuditLog audit = a.containsKey("audit") ? new AuditLog(Path.of(a.get("audit"))) : null;

        try {
            Runner runner = new Runner(caller, graders, cache, audit, budget, Resilience.defaults(),
                    new Runner.Config(3, 7L, 256, null, "self-test"));
            Domain.ModelSpec base = new Domain.ModelSpec("mock", "self-base", null);
            Domain.ModelSpec cand = new Domain.ModelSpec("mock", "self-cand", null);
            Evaluator.Config evalCfg = Evaluator.Config.defaults();

            Runner.Result result = runner.run(cases, base, cand, evalCfg);
            String markdown = Report.markdown("self-test", base.key(), cand.key(), cases, result, evalCfg, null);

            if (a.containsKey("out")) {
                Path out = Path.of(a.get("out"));
                if (out.toAbsolutePath().getParent() != null) {
                    Files.createDirectories(out.toAbsolutePath().getParent());
                }
                Files.writeString(out, markdown, StandardCharsets.UTF_8);
            } else {
                System.out.print(markdown);
            }

            if (result.comparison().verdict() != Evaluator.Verdict.SAFE) {
                throw new IllegalStateException("self-test expected SAFE, got " + result.comparison().verdict());
            }
            System.err.println("self-test passed: 20 cases x 3 runs x 2 models, report/audit/cache wiring OK (no API keys used)");
        } finally {
            if (audit != null) audit.close();
        }
    }

    static List<Domain.Case> loadCases(Path path) throws Exception {
        List<Domain.Case> cases = Json.MAPPER.readValue(
                Files.readString(path, StandardCharsets.UTF_8),
                new TypeReference<List<Domain.Case>>() {});
        if (cases == null || cases.isEmpty()) {
            throw new IllegalArgumentException("no cases in " + path);
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < cases.size(); i++) {
            Domain.Case c = cases.get(i);
            if (c.id() == null || c.id().isBlank()) {
                throw new IllegalArgumentException("case #" + i + " has no id");
            }
            if (c.prompt() == null || c.prompt().isBlank()) {
                throw new IllegalArgumentException("case " + c.id() + " has no prompt");
            }
            if (c.grader() == null || c.grader().type() == null) {
                throw new IllegalArgumentException("case " + c.id() + " has no grader");
            }
            if ("judge".equalsIgnoreCase(c.grader().type()) && (c.reference() == null || c.reference().isBlank())) {
                throw new IllegalArgumentException("judge case " + c.id() + " needs a reference answer");
            }
            if (!seen.add(c.id())) {
                throw new IllegalArgumentException("duplicate case id: " + c.id());
            }
        }
        return cases;
    }

    static Domain.ModelSpec parseModel(String raw) {
        String s = raw.strip();
        String snapshot = null;
        int at = s.indexOf('@');
        if (at > 0) {
            snapshot = s.substring(at + 1).strip();
            s = s.substring(0, at);
        }
        int colon = s.indexOf(':');
        if (colon <= 0 || colon == s.length() - 1) {
            throw new IllegalArgumentException("model must be provider:model[@snapshot], got: " + raw);
        }
        return new Domain.ModelSpec(s.substring(0, colon).strip(), s.substring(colon + 1).strip(),
                snapshot == null || snapshot.isBlank() ? null : snapshot);
    }

    static Provider buildProvider(String name) {
        return switch (name.toLowerCase()) {
            case "openai" -> HttpProviders.openAi(
                    env("OPENAI_API_KEY"), System.getenv("OPENAI_BASE_URL"),
                    doubleEnv("OPENAI_IN_PER_MTOK", 2.5), doubleEnv("OPENAI_OUT_PER_MTOK", 10.0));
            case "anthropic" -> HttpProviders.anthropic(
                    env("ANTHROPIC_API_KEY"), System.getenv("ANTHROPIC_BASE_URL"),
                    doubleEnv("ANTHROPIC_IN_PER_MTOK", 15.0), doubleEnv("ANTHROPIC_OUT_PER_MTOK", 75.0));
            default -> throw new IllegalArgumentException("unknown provider: " + name
                    + " (supported: openai, anthropic)");
        };
    }

    private static String env(String key) {
        String v = System.getenv(key);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("missing environment variable " + key);
        }
        return v;
    }

    private static double doubleEnv(String key, double fallback) {
        String v = System.getenv(key);
        if (v == null || v.isBlank()) return fallback;
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) throw new IllegalArgumentException("unexpected argument: " + arg);
            String key = arg.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                out.put(key, args[++i]);
            } else {
                out.put(key, "true");
            }
        }
        return out;
    }

    private static String required(Map<String, String> a, String key) {
        String v = a.get(key);
        if (v == null || v.isBlank()) throw new IllegalArgumentException("missing --" + key);
        return v;
    }

    private static int intArg(Map<String, String> a, String key, int fallback) {
        String v = a.get(key);
        return v == null ? fallback : Integer.parseInt(v);
    }

    private static long longArg(Map<String, String> a, String key, long fallback) {
        String v = a.get(key);
        return v == null ? fallback : Long.parseLong(v);
    }

    private static double doubleArg(Map<String, String> a, String key, double fallback) {
        String v = a.get(key);
        return v == null ? fallback : Double.parseDouble(v);
    }

    private static void usage() {
        System.out.println("""
                driftwatch - reproducible model-migration safety checks

                Usage:
                  driftwatch --cases <file.json> --baseline <provider:model[@snapshot]>
                             --candidate <provider:model[@snapshot]> [options]

                Options:
                  --self-test                run the whole pipeline against a built-in mock
                                             provider; needs no API keys or network
                  --judge <provider:model>   judge model for "judge" graders (default: none)
                  --runs <n>                 runs per case per model (default: 3)
                  --out <file.md>            write the Markdown report here (default: stdout)
                  --cache <dir>              content-addressed output cache (default: off)
                  --audit <file.jsonl>       append-only audit trail (default: off)
                  --budget-usd <amount>      hard spend cap in USD (default: unlimited)
                  --min-cases <n>            minimum clean paired cases for a verdict (default: 20)
                  --flake-tolerance <0-1>    max flaky case ratio (default: 0.20)
                  --error-tolerance <0-1>    max errored case ratio (default: 0.05)
                  --alpha <0-1>              significance level for McNemar (default: 0.05)
                  --seed <n>                 base seed; run i uses seed + i (default: 7)
                  --max-tokens <n>           max output tokens per call (default: 2048)
                  --system <text>            system prompt sent to every model
                  --run-id <id>              label recorded in the audit log

                Environment:
                  OPENAI_API_KEY, ANTHROPIC_API_KEY
                  OPENAI_BASE_URL, ANTHROPIC_BASE_URL          (optional overrides)
                  OPENAI_IN_PER_MTOK, OPENAI_OUT_PER_MTOK     (defaults 2.5 / 10.0)
                  ANTHROPIC_IN_PER_MTOK, ANTHROPIC_OUT_PER_MTOK (defaults 15.0 / 75.0)
                """);
    }
}
