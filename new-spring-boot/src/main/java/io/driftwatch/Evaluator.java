package io.driftwatch;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns per-case outcomes into a single recommendation.
 *
 * <p>Decision order is deliberate. Evidence problems are checked <em>before</em> any
 * comparison is made, so the tool returns INCONCLUSIVE rather than a confident answer
 * built on flaky cases or a provider outage.
 */
public final class Evaluator {

    public enum Verdict {
        /** Statistically indistinguishable on the cases that ran. Safe to migrate. */
        SAFE,
        /** Candidate is significantly better. */
        IMPROVED,
        /** Candidate is significantly worse. Do not migrate. */
        REGRESSED,
        /** Not enough clean evidence. Do not act on this result. */
        INCONCLUSIVE
    }

    public record Config(int minCases, double maxFlakeRatio, double maxErrorRatio, double alpha) {
        public static Config defaults() {
            return new Config(20, 0.20, 0.05, 0.05);
        }
    }

    public record Comparison(
            Verdict verdict,
            int paired,
            int baselinePass,
            int candidatePass,
            int baselineOnly,
            int candidateOnly,
            int flaky,
            int errored,
            double pValue,
            double baselineRate,
            double candidateRate,
            double baselineLow,
            double baselineHigh,
            double candidateLow,
            double candidateHigh,
            List<String> regressedCaseIds,
            List<String> notes) {}

    private Evaluator() {}

    public static Comparison compare(
            List<Domain.CaseModelOutcome> baseline,
            List<Domain.CaseModelOutcome> candidate,
            Config cfg) {

        Map<String, Domain.CaseModelOutcome> b = index(baseline);
        Map<String, Domain.CaseModelOutcome> c = index(candidate);

        int total = 0;
        int flaky = 0;
        int errored = 0;
        int paired = 0;
        int bPass = 0;
        int cPass = 0;
        int bOnly = 0;
        int cOnly = 0;
        List<String> regressed = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        for (String caseId : b.keySet()) {
            Domain.CaseModelOutcome bo = b.get(caseId);
            Domain.CaseModelOutcome co = c.get(caseId);
            if (co == null) continue;
            total++;

            if (bo.error() != null || co.error() != null) {
                errored++;
                continue;
            }
            if (bo.flaky() || co.flaky()) {
                flaky++;
                continue;
            }
            if (!bo.usable() || !co.usable()) continue;

            paired++;
            boolean bp = bo.passed();
            boolean cp = co.passed();
            if (bp) bPass++;
            if (cp) cPass++;
            if (bp && !cp) {
                bOnly++;
                regressed.add(caseId);
            } else if (!bp && cp) {
                cOnly++;
            }
        }

        if (total == 0) {
            notes.add("no overlapping cases between the two models");
            return build(Verdict.INCONCLUSIVE, 0, 0, 0, 0, 0, 0, 0, 1.0, List.of(), notes);
        }

        double errorRatio = (double) errored / total;
        double flakeRatio = (double) flaky / total;

        if (errorRatio > cfg.maxErrorRatio()) {
            notes.add(String.format("%d of %d cases errored (%.0f%%), above the %.0f%% tolerance",
                    errored, total, errorRatio * 100, cfg.maxErrorRatio() * 100));
            return build(Verdict.INCONCLUSIVE, paired, bPass, cPass, bOnly, cOnly, flaky, errored,
                    1.0, regressed, notes);
        }
        if (flakeRatio > cfg.maxFlakeRatio()) {
            notes.add(String.format("%d of %d cases were flaky at temperature 0 (%.0f%%), above the %.0f%% tolerance",
                    flaky, total, flakeRatio * 100, cfg.maxFlakeRatio() * 100));
            return build(Verdict.INCONCLUSIVE, paired, bPass, cPass, bOnly, cOnly, flaky, errored,
                    1.0, regressed, notes);
        }
        if (paired < cfg.minCases()) {
            notes.add(String.format("only %d clean paired cases; at least %d are needed for a verdict",
                    paired, cfg.minCases()));
            return build(Verdict.INCONCLUSIVE, paired, bPass, cPass, bOnly, cOnly, flaky, errored,
                    1.0, regressed, notes);
        }

        double p = Stats.mcnemarExactP(bOnly, cOnly);
        Verdict verdict;
        if (bOnly + cOnly == 0) {
            verdict = Verdict.SAFE;
            notes.add("the two models agreed on every clean case");
        } else if (p < cfg.alpha()) {
            verdict = cOnly > bOnly ? Verdict.IMPROVED : Verdict.REGRESSED;
            notes.add(String.format("%d cases got worse, %d got better (McNemar exact p = %.4f)",
                    bOnly, cOnly, p));
        } else {
            verdict = Verdict.SAFE;
            notes.add(String.format("%d cases got worse, %d got better — not significant at alpha=%.2f (p = %.4f)",
                    bOnly, cOnly, cfg.alpha(), p));
        }
        return build(verdict, paired, bPass, cPass, bOnly, cOnly, flaky, errored, p, regressed, notes);
    }

    private static Comparison build(Verdict verdict, int paired, int bPass, int cPass,
                                    int bOnly, int cOnly, int flaky, int errored, double p,
                                    List<String> regressed, List<String> notes) {
        double br = paired == 0 ? 0 : (double) bPass / paired;
        double cr = paired == 0 ? 0 : (double) cPass / paired;
        return new Comparison(verdict, paired, bPass, cPass, bOnly, cOnly, flaky, errored, p,
                br, cr,
                Stats.wilsonLower(bPass, paired), Stats.wilsonUpper(bPass, paired),
                Stats.wilsonLower(cPass, paired), Stats.wilsonUpper(cPass, paired),
                List.copyOf(regressed), List.copyOf(notes));
    }

    private static Map<String, Domain.CaseModelOutcome> index(List<Domain.CaseModelOutcome> list) {
        Map<String, Domain.CaseModelOutcome> m = new LinkedHashMap<>();
        for (Domain.CaseModelOutcome o : list) m.put(o.caseId(), o);
        return m;
    }
}
