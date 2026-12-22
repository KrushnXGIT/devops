package io.driftwatch;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Renders a verdict as a human-readable Markdown report. */
public final class Report {

    private Report() {}

    public static String markdown(String runId, String baselineKey, String candidateKey,
                                  List<Domain.Case> cases, Runner.Result result,
                                  Evaluator.Config evalCfg, String judgeDescription) {
        Evaluator.Comparison cmp = result.comparison();
        StringBuilder sb = new StringBuilder();

        sb.append("# Driftwatch migration report\n\n");
        sb.append("- **Run:** `").append(runId).append("`\n");
        sb.append("- **Baseline:** `").append(baselineKey).append("`\n");
        sb.append("- **Candidate:** `").append(candidateKey).append("`\n");
        sb.append("- **Cases:** ").append(cases.size()).append("\n");
        sb.append("- **Runs per case per model:** ").append(configuredRuns(result)).append("\n");
        if (judgeDescription != null) sb.append("- **Judge:** `").append(judgeDescription).append("`\n");
        sb.append("\n## Verdict: ").append(banner(cmp.verdict())).append("\n\n");

        sb.append("| Metric | Baseline | Candidate |\n");
        sb.append("|---|---:|---:|\n");
        sb.append("| Pass rate (clean paired cases) | ")
                .append(pct(cmp.baselineRate())).append(" | ").append(pct(cmp.candidateRate())).append(" |\n");
        sb.append("| 95% Wilson CI | ")
                .append(pct(cmp.baselineLow())).append(" – ").append(pct(cmp.baselineHigh()))
                .append(" | ").append(pct(cmp.candidateLow())).append(" – ").append(pct(cmp.candidateHigh())).append(" |\n");
        sb.append("| Passed | ").append(cmp.baselinePass()).append(" / ").append(cmp.paired())
                .append(" | ").append(cmp.candidatePass()).append(" / ").append(cmp.paired()).append(" |\n");
        sb.append("\n");
        sb.append("- Paired clean cases: **").append(cmp.paired()).append("**\n");
        sb.append("- Regressed on: **").append(cmp.baselineOnly()).append("** case(s)\n");
        sb.append("- Improved on: **").append(cmp.candidateOnly()).append("** case(s)\n");
        sb.append("- Flaky (excluded): **").append(cmp.flaky()).append("**\n");
        sb.append("- Errored (excluded): **").append(cmp.errored()).append("**\n");
        sb.append(String.format("- McNemar exact p-value: **%.4f** (alpha %.2f)\n", cmp.pValue(), evalCfg.alpha()));

        if (!cmp.notes().isEmpty()) {
            sb.append("\n### Notes\n\n");
            for (String n : cmp.notes()) sb.append("- ").append(n).append("\n");
        }

        if (!cmp.regressedCaseIds().isEmpty()) {
            sb.append("\n### Cases that got worse\n\n");
            for (String id : cmp.regressedCaseIds()) sb.append("- `").append(id).append("`\n");
        }

        Map<String, Domain.CaseModelOutcome> b = index(result.baseline());
        Map<String, Domain.CaseModelOutcome> c = index(result.candidate());

        sb.append("\n## Case results\n\n");
        sb.append("| Case | Baseline | Candidate |\n");
        sb.append("|---|---|---|\n");
        for (Domain.Case cs : cases) {
            sb.append("| `").append(cs.id()).append("` | ")
                    .append(cell(b.get(cs.id()))).append(" | ")
                    .append(cell(c.get(cs.id()))).append(" |\n");
        }

        sb.append("\n## Method\n\n");
        sb.append("- Each case is run the configured number of times per model at temperature 0 with a fixed, recorded seed.\n");
        sb.append("- The provider's returned model snapshot (`response.model`) is recorded, not assumed from the request.\n");
        sb.append("- A case whose repeated runs disagree with themselves is marked flaky and excluded from the verdict.\n");
        sb.append("- The verdict compares only the cases that were clean on both models, using McNemar's exact test on discordant pairs.\n");
        sb.append("- Fewer than ").append(evalCfg.minCases()).append(" clean paired cases, more than ")
                .append(pct(evalCfg.maxFlakeRatio())).append(" flaky cases, or more than ")
                .append(pct(evalCfg.maxErrorRatio())).append(" errored cases yields INCONCLUSIVE.\n");
        sb.append("- All calls and grades are written to the audit log; raw outputs are content-addressed and cached for reproducibility.\n");
        sb.append("\n_Statistical evidence, not a guarantee. Treat INCONCLUSIVE as a request for more cases._\n");

        return sb.toString();
    }

    private static int configuredRuns(Runner.Result result) {
        for (Domain.CaseModelOutcome o : result.baseline()) {
            if (o.runs() != null && !o.runs().isEmpty()) return o.runs().size();
        }
        return 0;
    }

    private static Map<String, Domain.CaseModelOutcome> index(List<Domain.CaseModelOutcome> list) {
        Map<String, Domain.CaseModelOutcome> m = new LinkedHashMap<>();
        for (Domain.CaseModelOutcome o : list) m.put(o.caseId(), o);
        return m;
    }

    private static String cell(Domain.CaseModelOutcome o) {
        if (o == null) return "—";
        if (o.error() != null) return "ERROR: " + oneLine(o.error());
        long pass = o.runs().stream().filter(Domain.Grade::pass).count();
        if (o.flaky()) return "FLAKY " + pass + "/" + o.runs().size();
        return (o.passed() ? "PASS " : "FAIL ") + pass + "/" + o.runs().size();
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        String t = s.replace("|", "\\|").replaceAll("\\s+", " ").strip();
        return t.length() <= 80 ? t : t.substring(0, 80) + "…";
    }

    private static String banner(Evaluator.Verdict v) {
        return switch (v) {
            case SAFE -> "**SAFE TO MIGRATE** — no statistically detectable regression";
            case IMPROVED -> "**MIGRATE** — candidate is significantly better";
            case REGRESSED -> "**DO NOT MIGRATE** — candidate is significantly worse";
            case INCONCLUSIVE -> "**INCONCLUSIVE — DO NOT ACT** — not enough clean evidence";
        };
    }

    private static String pct(double v) {
        return String.format("%.1f%%", v * 100.0);
    }
}
