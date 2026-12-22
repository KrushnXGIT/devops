package io.driftwatch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StatsTest {

    @Test
    void wilsonIntervalIsSane() {
        double low = Stats.wilsonLower(50, 100);
        double high = Stats.wilsonUpper(50, 100);
        assertTrue(low < 0.5 && high > 0.5, "interval must straddle the point estimate");
        assertTrue(low > 0.39 && low < 0.42, "lower ~0.404, got " + low);
        assertTrue(high > 0.59 && high < 0.61, "upper ~0.596, got " + high);
    }

    @Test
    void wilsonHandlesEdges() {
        assertEquals(0.0, Stats.wilsonLower(0, 20));
        assertTrue(Stats.wilsonUpper(0, 20) > 0.0 && Stats.wilsonUpper(0, 20) < 0.2);
        assertTrue(Stats.wilsonLower(20, 20) > 0.8 && Stats.wilsonLower(20, 20) < 1.0);
        assertEquals(1.0, Stats.wilsonUpper(20, 20));
        assertEquals(0.0, Stats.wilsonLower(0, 0));
        assertEquals(1.0, Stats.wilsonUpper(0, 0));
    }

    @Test
    void mcnemarExactKnownValues() {
        // b=0, c=10: two-sided p = 2 * (1/2)^10
        assertEquals(2.0 / 1024.0, Stats.mcnemarExactP(0, 10), 1e-9);
        // b=0, c=5: 2 * (1/2)^5 = 0.0625
        assertEquals(0.0625, Stats.mcnemarExactP(0, 5), 1e-9);
        // b=1, c=0 gives the same p as b=0, c=1
        assertEquals(1.0, Stats.mcnemarExactP(1, 0), 1e-9);
        // symmetric in b and c
        assertEquals(Stats.mcnemarExactP(3, 11), Stats.mcnemarExactP(11, 3), 1e-12);
        // no discordant pairs means no evidence of a difference
        assertEquals(1.0, Stats.mcnemarExactP(0, 0), 1e-12);
    }

    @Test
    void mcnemarClampsAtOne() {
        assertEquals(1.0, Stats.mcnemarExactP(5, 5), 1e-12);
        assertTrue(Stats.mcnemarExactP(4, 4) <= 1.0);
    }
}
