package io.driftwatch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GradersTest {

    private static Domain.Case caseWith(String reference, Domain.GraderSpec spec) {
        return new Domain.Case("c1", "prompt", reference, spec);
    }

    @Test
    void exactNormalizesWhitespaceAndCase() {
        var g = Graders.create(new Domain.GraderSpec("exact", Map.of()), null, null);
        assertTrue(g.grade(caseWith("Hello   World", null), " hello world ").pass());
        assertFalse(g.grade(caseWith("Hello World", null), "Goodbye World").pass());
    }

    @Test
    void exactCanBeCaseSensitive() {
        var g = Graders.create(new Domain.GraderSpec("exact", Map.of("caseSensitive", true)), null, null);
        assertTrue(g.grade(caseWith("Hello", null), "Hello").pass());
        assertFalse(g.grade(caseWith("Hello", null), "hello").pass());
    }

    @Test
    void containsMatchesNeedle() {
        var g = Graders.create(new Domain.GraderSpec("contains", Map.of("value", "refund approved")), null, null);
        assertTrue(g.grade(caseWith(null, null), "Your REFUND   approved today").pass());
        assertFalse(g.grade(caseWith(null, null), "refund denied").pass());
    }

    @Test
    void regexRespectsFlagsAndMustMatch() {
        var g = Graders.create(new Domain.GraderSpec("regex", Map.of("pattern", "id=\\d+")), null, null);
        assertTrue(g.grade(caseWith(null, null), "result id=42 ok").pass());
        assertFalse(g.grade(caseWith(null, null), "result id=abc").pass());

        var mustNot = Graders.create(new Domain.GraderSpec("regex",
                Map.of("pattern", "secret", "mustMatch", "false")), null, null);
        assertTrue(mustNot.grade(caseWith(null, null), "nothing sensitive here").pass());
        assertFalse(mustNot.grade(caseWith(null, null), "the secret leaked").pass());

        var insensitive = Graders.create(new Domain.GraderSpec("regex",
                Map.of("pattern", "secret", "flags", "i")), null, null);
        assertTrue(insensitive.grade(caseWith(null, null), "the SECRET leaked").pass());
    }

    @Test
    void jsonShapeChecksRequiredFieldsAndFences() {
        var g = Graders.create(new Domain.GraderSpec("json",
                Map.of("required", List.of("refund_id", "items[0].sku"))), null, null);
        assertTrue(g.grade(caseWith(null, null),
                "{\"refund_id\":\"r1\",\"items\":[{\"sku\":\"abc\"}]}").pass());
        assertTrue(g.grade(caseWith(null, null),
                "```json\n{\"refund_id\":\"r1\",\"items\":[{\"sku\":\"abc\"}]}\n```").pass());
        assertFalse(g.grade(caseWith(null, null), "{\"refund_id\":\"r1\",\"items\":[]}").pass());
        assertFalse(g.grade(caseWith(null, null), "not json at all").pass());
    }

    @Test
    void judgeParsesJsonScoreAndAppliesThreshold() {
        var provider = new StaticProvider("{\"score\": 4, \"reason\": \"good\"}");
        var model = new Domain.ModelSpec("mock", "judge", null);
        var g = Graders.create(new Domain.GraderSpec("judge", Map.of("threshold", "4")), provider, model);

        assertTrue(g.grade(caseWith("the reference", null), "candidate answer").pass());
    }

    @Test
    void judgeFailsBelowThreshold() {
        var provider = new StaticProvider("```json\n{\"score\": 2, \"reason\": \"weak\"}\n```");
        var model = new Domain.ModelSpec("mock", "judge", null);
        var g = Graders.create(new Domain.GraderSpec("judge", Map.of("threshold", "4")), provider, model);

        assertFalse(g.grade(caseWith("the reference", null), "candidate answer").pass());
    }

    @Test
    void judgeUnparseableIsUnusableNotFailure() {
        var provider = new StaticProvider("I think it's pretty good!");
        var model = new Domain.ModelSpec("mock", "judge", null);
        var g = Graders.create(new Domain.GraderSpec("judge", Map.of()), provider, model);

        assertThrows(Graders.Unusable.class,
                () -> g.grade(caseWith("the reference", null), "candidate answer"));
    }

    @Test
    void judgeWithoutProviderIsUnusable() {
        var g = Graders.create(new Domain.GraderSpec("judge", Map.of()), null, null);
        assertThrows(Graders.Unusable.class, () -> g.grade(caseWith("ref", null), "candidate"));
    }

    @Test
    void unknownGraderTypeIsRejectedUpFront() {
        assertThrows(IllegalArgumentException.class,
                () -> Graders.create(new Domain.GraderSpec("vibes", Map.of()), null, null));
    }

    static final class StaticProvider implements Provider {
        private final String reply;
        final AtomicReference<String> lastUser = new AtomicReference<>();

        StaticProvider(String reply) {
            this.reply = reply;
        }

        @Override
        public String name() {
            return "mock";
        }

        @Override
        public Domain.Completion complete(Domain.ModelSpec model, String system, String user,
                                          Domain.CallConfig config) {
            lastUser.set(user);
            return new Domain.Completion(reply, "req", model.key(), 1, 1, 1);
        }
    }
}
