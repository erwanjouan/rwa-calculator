package com.training.rwa.domain;

// Peter Acklam rational approximation — max absolute error ~1.15e-9
final class NormalDistribution {

    private NormalDistribution() {}

    private static final double[] A = {
        -3.969683028665376e+01, 2.209460984245205e+02,
        -2.759285104469687e+02, 1.383577518672690e+02,
        -3.066479806614716e+01, 2.506628277459239e+00
    };
    private static final double[] B = {
        -5.447609879822406e+01, 1.615858368580409e+02,
        -1.556989798598866e+02, 6.680131188771972e+01,
        -1.328068155288572e+01
    };
    private static final double[] C = {
        -7.784894002430293e-03, -3.223964580411365e-01,
        -2.400758277161838e+00, -2.549732539343734e+00,
         4.374664141464968e+00,  2.938163982698783e+00
    };
    private static final double[] D = {
         7.784695709041462e-03,  3.224671290700398e-01,
         2.445134137142996e+00,  3.754408661907416e+00
    };

    static double cdf(double x) {
        // Abramowitz & Stegun 26.2.17 approximation
        if (x < -8.0) return 0.0;
        if (x >  8.0) return 1.0;
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(x));
        double poly = t * (0.319381530 + t * (-0.356563782
                + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))));
        double density = Math.exp(-0.5 * x * x) / Math.sqrt(2.0 * Math.PI);
        double result = 1.0 - density * poly;
        return x >= 0.0 ? result : 1.0 - result;
    }

    static double inverseCdf(double p) {
        if (p <= 0.0) return Double.NEGATIVE_INFINITY;
        if (p >= 1.0) return Double.POSITIVE_INFINITY;

        double pLow  = 0.02425;
        double pHigh = 1.0 - pLow;

        if (p < pLow) {
            double q = Math.sqrt(-2.0 * Math.log(p));
            return poly6(C, q) / (poly4(D, q) * q + 1.0);
        }
        if (p <= pHigh) {
            double q = p - 0.5;
            double r = q * q;
            return poly6(A, r) * q / (poly5(B, r) * r + 1.0);
        }
        double q = Math.sqrt(-2.0 * Math.log(1.0 - p));
        return -poly6(C, q) / (poly4(D, q) * q + 1.0);
    }

    // poly6: 6 coefficients (A, C arrays) — degree-5 Horner
    private static double poly6(double[] c, double x) {
        return ((((c[0] * x + c[1]) * x + c[2]) * x + c[3]) * x + c[4]) * x + c[5];
    }

    // poly5: 5 coefficients (B array) — degree-4 Horner; used as poly5(B, r)*r + 1 for denominator
    private static double poly5(double[] c, double x) {
        return (((c[0] * x + c[1]) * x + c[2]) * x + c[3]) * x + c[4];
    }

    // poly4: 4 coefficients (D array) — degree-3 Horner; used as poly4(D, q)*q + 1 for tail denominator
    private static double poly4(double[] c, double x) {
        return ((c[0] * x + c[1]) * x + c[2]) * x + c[3];
    }
}
