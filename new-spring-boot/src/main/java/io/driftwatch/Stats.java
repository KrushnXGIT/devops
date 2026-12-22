package io.driftwatch;

/**
 * Statistics for paired binary outcomes.
 *
 * <p>The core mistake in naive model comparison is reporting "model A passed 87%, model B
 * passed 84%, B is worse". With 100 cases that difference is noise. This class refuses to
 * make that claim: it uses McNemar's exact test on the <em>discordant pairs</em>, which is
 * the correct test when the same cases are run against both models.
 */
public final class Stats {
    private Stats() {}

    public static final double Z_95 = 1.959963984540054;

    /** Wilson score interval, lower bound. Robust at small n and near 0/1. */
    public static double wilsonLower(int successes, int n) {
        if (n <= 0) return 0.0;
        double p = (double) successes / n;
        double z2 = Z_95 * Z_95;
        double denom = 1 + z2 / n;
        double centre = p + z2 / (2.0 * n);
        double margin = Z_95 * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n));
        return Math.max(0.0, (centre - margin) / denom);
    }

    public static double wilsonUpper(int successes, int n) {
        if (n <= 0) return 1.0;
        double p = (double) successes / n;
        double z2 = Z_95 * Z_95;
        double denom = 1 + z2 / n;
        double centre = p + z2 / (2.0 * n);
        double margin = Z_95 * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n));
        return Math.min(1.0, (centre + margin) / denom);
    }

    /**
     * Two-sided exact McNemar p-value for {@code b} baseline-only passes and {@code c}
     * candidate-only passes. Exact binomial rather than chi-square because discordant
     * counts are usually small.
     */
    public static double mcnemarExactP(int b, int c) {
        int n = b + c;
        if (n == 0) return 1.0;
        int k = Math.min(b, c);
        double tail = 0.0;
        for (int i = 0; i <= k; i++) {
            tail += binomialPmf(n, i);
        }
        return Math.min(1.0, 2.0 * tail);
    }

    static double binomialPmf(int n, int k) {
        return Math.exp(logChoose(n, k) - n * Math.log(2.0));
    }

    static double logChoose(int n, int k) {
        if (k < 0 || k > n) return Double.NEGATIVE_INFINITY;
        return logGamma(n + 1) - logGamma(k + 1) - logGamma(n - k + 1);
    }

    /** Lanczos approximation. Accurate enough for the small n used here. */
    static double logGamma(double x) {
        double[] g = {
                0.99999999999980993, 676.5203681218851, -1259.1392167224028,
                771.32342877765313, -176.61502916214059, 12.507343278686905,
                -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7
        };
        if (x < 0.5) {
            return Math.log(Math.PI / Math.sin(Math.PI * x)) - logGamma(1 - x);
        }
        x -= 1;
        double a = g[0];
        double t = x + 7.5;
        for (int i = 1; i < 9; i++) {
            a += g[i] / (x + i);
        }
        return 0.5 * Math.log(2 * Math.PI) + (x + 0.5) * Math.log(t) - t + Math.log(a);
    }
}
