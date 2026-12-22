package io.driftwatch;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EvaluatorTest {

    private static Domain.CaseModelOutcome outcome(String id, String model, int passes, int runs) {
        List<Domain.Grade> grades = new ArrayList<>();
        for (int i = 0; i < passes; i++) grades.add(new Domain.Grade(true, "pass"));
        for (int i = passes; i < runs; i++) grades.add(new Domain.Grade(false, "fail"));
        boolean flaky = passes > 0 && passes < runs;
        return new Domain.CaseModelOutcome(id, model, grades, flaky, null);
    }

    private static Domain.CaseModelOutcome error(String id, String model, String msg) {
        return new Domain.CaseModelOutcome(id, model, List.of(), false, msg);
    }

    private static List<Domain.CaseModelOutcome> series(String model, int n, int passes, int runs) {
        List<Domain.CaseModelOutcome> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(outcome("c" + i, model, passes, runs));
        return out;
    }

    @Test
    void regressedWhenCandidateFailsCasesBaselinePassed() {
        var b = series("base", 25, 3, 3);
        var c = series("cand", 25, 0, 3);
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.REGRESSED, cmp.verdict());
        assertEquals(25, cmp.baselineOnly());
        assertEquals(0, cmp.candidateOnly());
        assertTrue(cmp.pValue() < 0.00001);
        assertEquals(25, cmp.regressedCaseIds().size());
    }

    @Test
    void improvedWhenCandidatePassesCasesBaselineFailed() {
        var b = series("base", 25, 0, 3);
        var c = series("cand", 25, 3, 3);
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.IMPROVED, cmp.verdict());
        assertEquals(25, cmp.candidateOnly());
    }

    @Test
    void safeWhenModelsAgree() {
        var b = series("base", 30, 3, 3);
        var c = series("cand", 30, 3, 3);
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.SAFE, cmp.verdict());
        assertEquals(30, cmp.paired());
        assertTrue(cmp.notes().stream().anyMatch(n -> n.contains("agreed")));
    }

    @Test
    void singleRegressionIsNotSignificant() {
        var b = new ArrayList<Domain.CaseModelOutcome>();
        var c = new ArrayList<Domain.CaseModelOutcome>();
        for (int i = 0; i < 30; i++) {
            b.add(outcome("c" + i, "base", 3, 3));
            c.add(outcome("c" + i, "cand", i == 0 ? 0 : 3, 3));
        }
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.SAFE, cmp.verdict());
        assertEquals(1, cmp.baselineOnly());
        assertEquals(1.0, cmp.pValue(), 1e-9);
        assertTrue(cmp.notes().stream().anyMatch(n -> n.contains("not significant")));
    }

    @Test
    void tooFewCasesIsInconclusive() {
        var b = series("base", 5, 3, 3);
        var c = series("cand", 5, 0, 3);
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.INCONCLUSIVE, cmp.verdict());
        assertTrue(cmp.notes().stream().anyMatch(n -> n.contains("at least 20")));
    }

    @Test
    void tooManyFlakyCasesIsInconclusive() {
        var b = series("base", 25, 3, 3);
        var c = new ArrayList<Domain.CaseModelOutcome>();
        for (int i = 0; i < 25; i++) {
            c.add(outcome("c" + i, "cand", i < 10 ? 2 : 3, 3));
        }
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.INCONCLUSIVE, cmp.verdict());
        assertEquals(10, cmp.flaky());
        assertTrue(cmp.notes().stream().anyMatch(n -> n.contains("flaky")));
    }

    @Test
    void tooManyErrorsIsInconclusive() {
        var b = series("base", 25, 3, 3);
        var c = new ArrayList<Domain.CaseModelOutcome>();
        for (int i = 0; i < 25; i++) {
            c.add(i < 3 ? error("c" + i, "cand", "boom") : outcome("c" + i, "cand", 3, 3));
        }
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.INCONCLUSIVE, cmp.verdict());
        assertEquals(3, cmp.errored());
        assertTrue(cmp.notes().stream().anyMatch(n -> n.contains("errored")));
    }

    @Test
    void errorsAreExcludedFromPairedCountWhenUnderTolerance() {
        var b = series("base", 25, 3, 3);
        var c = new ArrayList<Domain.CaseModelOutcome>();
        for (int i = 0; i < 25; i++) {
            c.add(i == 0 ? error("c" + i, "cand", "boom") : outcome("c" + i, "cand", 3, 3));
        }
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(1, cmp.errored());
        assertEquals(24, cmp.paired());
        assertEquals(Evaluator.Verdict.SAFE, cmp.verdict());
    }

    @Test
    void noOverlapIsInconclusive() {
        var b = List.of(outcome("a", "base", 3, 3));
        var c = List.of(outcome("b", "cand", 3, 3));
        var cmp = Evaluator.compare(b, c, Evaluator.Config.defaults());
        assertEquals(Evaluator.Verdict.INCONCLUSIVE, cmp.verdict());
        assertEquals(0, cmp.paired());
    }
}
