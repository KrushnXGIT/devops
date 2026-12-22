package io.driftwatch;

import java.util.ArrayList;
import java.util.List;

/**
 * Executes cases against a model and turns runs into outcomes.
 *
 * <p>Guarantees, in order of importance:
 * <ol>
 *   <li><b>Deterministic:</b> temperature 0, fixed seed per run, pinned snapshot recorded.</li>
 *   <li><b>Repeatable:</b> each case runs N times; disagreement marks the case flaky and
 *       it is excluded rather than reported as a regression.</li>
 *   <li><b>Idempotent:</b> completed calls are cached by content hash, so reruns cost
 *       nothing and results survive model deprecation.</li>
 *   <li><b>Bounded:</b> every call is reserved against a hard budget before it happens.</li>
 *   <li><b>Auditable:</b> every call, grade and verdict is written to the audit log.</li>
 * </ol>
 */
public final class Runner {

    public interface ModelCaller {
        Domain.Completion call(Domain.ModelSpec model, String system, String user, Domain.CallConfig cfg)
                throws ProviderException;

        default long estimateMicroUsd(Domain.ModelSpec model, int inputTokens, int outputTokens) {
            return 0L;
        }
    }

    public interface GraderFactory {
        Graders.Grader create(Domain.GraderSpec spec);
    }

    public record Config(int runs, long baseSeed, int maxTokens, String system, String runId) {
        public Config {
            if (runs < 1) throw new IllegalArgumentException("runs must be >= 1");
            if (runId == null || runId.isBlank()) runId = "run";
        }

        public static Config defaults() {
            return new Config(3, 7L, 2048, null, "run-" + Long.toString(System.currentTimeMillis(), 36));
        }
    }

    public record Result(
            List<Domain.CaseModelOutcome> baseline,
            List<Domain.CaseModelOutcome> candidate,
            Evaluator.Comparison comparison) {}

    private final ModelCaller caller;
    private final GraderFactory graderFactory;
    private final IdempotencyStore cache;
    private final AuditLog audit;
    private final BudgetGuard budget;
    private final Resilience resilience;
    private final Config config;

    public Runner(ModelCaller caller, GraderFactory graderFactory, IdempotencyStore cache,
                  AuditLog audit, BudgetGuard budget, Resilience resilience, Config config) {
        this.caller = caller;
        this.graderFactory = graderFactory;
        this.cache = cache == null ? IdempotencyStore.disabled() : cache;
        this.audit = audit;
        this.budget = budget == null ? BudgetGuard.unlimited() : budget;
        this.resilience = resilience == null ? Resilience.defaults() : resilience;
        this.config = config == null ? Config.defaults() : config;
    }

    public Result run(List<Domain.Case> cases, Domain.ModelSpec baseline, Domain.ModelSpec candidate,
                      Evaluator.Config evalConfig) {
        List<Domain.CaseModelOutcome> b = runModel(cases, baseline);
        List<Domain.CaseModelOutcome> c = runModel(cases, candidate);
        Evaluator.Comparison cmp = Evaluator.compare(b, c,
                evalConfig == null ? Evaluator.Config.defaults() : evalConfig);
        AuditLog.logVerdict(audit, config.runId(), baseline.key(), candidate.key(), cmp);
        return new Result(List.copyOf(b), List.copyOf(c), cmp);
    }

    public List<Domain.CaseModelOutcome> runModel(List<Domain.Case> cases, Domain.ModelSpec model) {
        List<Domain.CaseModelOutcome> out = new ArrayList<>();
        for (Domain.Case c : cases) {
            out.add(runCase(c, model));
        }
        return out;
    }

    private Domain.CaseModelOutcome runCase(Domain.Case c, Domain.ModelSpec model) {
        List<Domain.Grade> grades = new ArrayList<>();
        String error = null;

        for (int i = 0; i < config.runs(); i++) {
            Domain.CallConfig cfg = new Domain.CallConfig(
                    0.0, config.maxTokens(), config.baseSeed() + i, config.system());
            try {
                Domain.Completion comp = complete(c, model, cfg, i);
                Domain.Grade grade = grade(c, comp);
                grades.add(grade);
                AuditLog.logGrade(audit, c.id(), config.runId(), model.key(), grade);
            } catch (BudgetGuard.BudgetExceeded e) {
                error = "budget: " + e.getMessage();
                break;
            } catch (Graders.Unusable e) {
                error = "grader unusable: " + e.getMessage();
                break;
            } catch (ProviderException e) {
                error = "provider: " + e.getMessage();
                break;
            } catch (RuntimeException e) {
                error = "unexpected: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                break;
            }
        }

        boolean flaky = error == null && grades.size() == config.runs() && isFlaky(grades);
        return new Domain.CaseModelOutcome(c.id(), model.key(), List.copyOf(grades), flaky, error);
    }

    private Domain.Completion complete(Domain.Case c, Domain.ModelSpec model,
                                       Domain.CallConfig cfg, int runIndex) throws ProviderException {
        String cacheKey = IdempotencyStore.key(c.id(), model, cfg, runIndex);
        Domain.Completion cached = cache.get(cacheKey).orElse(null);
        if (cached != null) return cached;

        int estIn = estimateTokens(cfg.system()) + estimateTokens(c.prompt()) + 64;
        int estOut = cfg.maxTokens();
        long estimate = caller.estimateMicroUsd(model, estIn, estOut);
        budget.reserve(estimate);

        Domain.Completion comp;
        try {
            comp = resilience.call(model.provider() + ":" + model.model(),
                    () -> caller.call(model, cfg.system(), c.prompt(), cfg));
        } catch (ProviderException e) {
            budget.settle(estimate, 0);
            throw e;
        }

        long actual = caller.estimateMicroUsd(model, comp.inputTokens(), comp.outputTokens());
        budget.settle(estimate, actual);
        cache.put(cacheKey, comp);
        AuditLog.logCall(audit, c.id(), config.runId(), model, cfg, comp);
        return comp;
    }

    private Domain.Grade grade(Domain.Case c, Domain.Completion comp) {
        Graders.Grader grader = graderFactory.create(c.grader());
        return grader.grade(c, comp.text());
    }

    private static boolean isFlaky(List<Domain.Grade> grades) {
        if (grades.size() < 2) return false;
        long pass = grades.stream().filter(Domain.Grade::pass).count();
        return pass > 0 && pass < grades.size();
    }

    static int estimateTokens(String s) {
        return s == null ? 0 : (s.length() + 3) / 4;
    }
}
