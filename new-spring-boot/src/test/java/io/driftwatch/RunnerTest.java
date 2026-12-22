package io.driftwatch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RunnerTest {

    private static final Domain.ModelSpec BASE = new Domain.ModelSpec("mock", "base", "snap-1");
    private static final Domain.ModelSpec CAND = new Domain.ModelSpec("mock", "cand", "snap-2");

    private static List<Domain.Case> cases(int n) {
        List<Domain.Case> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new Domain.Case("c" + i, "q-" + i, "ok", new Domain.GraderSpec("exact", Map.of())));
        }
        return out;
    }

    private static Runner runner(ScriptedCaller caller, IdempotencyStore cache, BudgetGuard budget, int runs) {
        Runner.GraderFactory graders = spec -> Graders.create(spec, null, null);
        return new Runner(caller, graders, cache, null, budget, new Resilience(2, 1, 2, 10, 60_000),
                new Runner.Config(runs, 7L, 200, null, "test-run"));
    }

    @Test
    void detectsRegressionAcrossCases() {
        ScriptedCaller caller = new ScriptedCaller();
        for (int i = 0; i < 20; i++) {
            caller.script(BASE.key() + "|q-" + i, "ok", "ok", "ok");
            caller.script(CAND.key() + "|q-" + i, "bad", "bad", "bad");
        }
        var result = runner(caller, null, null, 3)
                .run(cases(20), BASE, CAND, Evaluator.Config.defaults());

        assertEquals(Evaluator.Verdict.REGRESSED, result.comparison().verdict());
        assertEquals(20, result.comparison().paired());
        assertEquals(20, result.comparison().baselineOnly());
        assertTrue(result.comparison().pValue() < 0.001);
    }

    @Test
    void repeatedRunsThatDisagreeAreFlakyAndExcluded() {
        ScriptedCaller caller = new ScriptedCaller();
        caller.script(BASE.key() + "|q-0", "ok", "bad", "ok");
        var outcomes = runner(caller, null, null, 3).runModel(cases(1), BASE);

        Domain.CaseModelOutcome o = outcomes.get(0);
        assertTrue(o.flaky());
        assertFalse(o.usable());
        assertEquals(3, o.runs().size());
        assertEquals(2.0 / 3.0, o.agreement(), 1e-9);
    }

    @Test
    void cacheMakesRerunsFreeAndIdentical(@TempDir Path tmp) {
        ScriptedCaller caller = new ScriptedCaller();
        for (int i = 0; i < 3; i++) {
            caller.script(BASE.key() + "|q-" + i, "ok", "ok", "ok");
        }
        IdempotencyStore cache = new IdempotencyStore(tmp.resolve("cache"));

        var first = runner(caller, cache, null, 3).runModel(cases(3), BASE);
        int callsAfterFirst = caller.calls.get();
        assertEquals(9, callsAfterFirst);

        var second = runner(caller, cache, null, 3).runModel(cases(3), BASE);
        assertEquals(callsAfterFirst, caller.calls.get(), "second run must be served from cache");
        assertEquals(first, second);
    }

    @Test
    void budgetCapStopsFurtherCalls() {
        ScriptedCaller caller = new ScriptedCaller();
        caller.estimate = 1_000_000L; // $1 per call
        caller.script(BASE.key() + "|q-0", "ok", "ok", "ok");

        BudgetGuard budget = new BudgetGuard(1_500_000L); // $1.50 cap
        var outcomes = runner(caller, null, budget, 3).runModel(cases(1), BASE);

        Domain.CaseModelOutcome o = outcomes.get(0);
        assertNotNull(o.error());
        assertTrue(o.error().startsWith("budget:"), "got: " + o.error());
        assertEquals(1, caller.calls.get(), "only the first call fits under the cap");
    }

    @Test
    void providerFailureBecomesCaseErrorNotCrash() {
        ScriptedCaller caller = new ScriptedCaller();
        caller.failFor = BASE.key() + "|q-0";
        var outcomes = runner(caller, null, null, 1).runModel(cases(1), BASE);
        assertNotNull(outcomes.get(0).error());
        assertTrue(outcomes.get(0).error().startsWith("provider:"));
    }

    // ------------------------------------------------------------------ fake

    static final class ScriptedCaller implements Runner.ModelCaller {
        final Map<String, Queue<String>> scripts = new ConcurrentHashMap<>();
        final AtomicInteger calls = new AtomicInteger();
        long estimate = 0L;
        volatile String failFor;

        void script(String key, String... outputs) {
            scripts.put(key, new ConcurrentLinkedQueue<>(List.of(outputs)));
        }

        @Override
        public Domain.Completion call(Domain.ModelSpec model, String system, String user,
                                      Domain.CallConfig cfg) throws ProviderException {
            calls.incrementAndGet();
            String key = model.key() + "|" + user;
            if (key.equals(failFor)) {
                throw new ProviderException("mock outage", true, 503, null);
            }
            Queue<String> q = scripts.get(key);
            String text = "";
            if (q != null) {
                text = q.size() > 1 ? q.poll() : q.peek();
            }
            return new Domain.Completion(text == null ? "" : text, "req-" + calls.get(),
                    model.snapshot() == null ? model.model() : model.snapshot(), 10, 5, 10);
        }

        @Override
        public long estimateMicroUsd(Domain.ModelSpec model, int inputTokens, int outputTokens) {
            return estimate;
        }
    }
}
