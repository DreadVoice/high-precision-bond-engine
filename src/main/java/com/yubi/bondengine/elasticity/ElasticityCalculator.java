package com.yubi.bondengine.elasticity;

/**
 * Numerical elasticity and revenue optimisation over an arbitrary demand
 * curve.
 *
 * <p>The estimator is deliberately model-agnostic: it only evaluates the
 * demand curve, so it works on a fitted empirical curve exactly as it does
 * on a parametric one. Where a closed form exists the test suite asserts the
 * two agree, which is how the numerical path earns trust.
 *
 * <p>Elasticity uses a central difference rather than a forward difference,
 * which on a curve this smooth would be a needless loss of several digits.
 * Revenue optimisation uses golden-section search, which is derivative-free
 * because an empirically fitted curve has no analytic derivative, and needs
 * only unimodality, a property revenue satisfies for any downward-sloping
 * demand.
 */
public final class ElasticityCalculator {

    private static final double RELATIVE_STEP = 1e-6;

    private static final double GOLDEN_RATIO_INVERSE = 0.6180339887498949;
    private static final int GOLDEN_SECTION_ITERATIONS = 200;

    private ElasticityCalculator() {
    }

    public static double elasticity(DemandCurve demand, double price) {
        if (!Double.isFinite(price) || price <= 0.0) {
            throw new IllegalArgumentException("price must be positive and finite, got " + price);
        }
        double h = price * RELATIVE_STEP;
        double qUp = demand.quantity(price + h);
        double qDown = demand.quantity(price - h);
        double q = demand.quantity(price);
        if (q <= 0.0) {
            throw new ArithmeticException("elasticity undefined where quantity demanded is zero");
        }
        double dQdP = (qUp - qDown) / (2.0 * h);
        return -dQdP * price / q;
    }

    public static double revenue(DemandCurve demand, double price) {
        return price * demand.quantity(price);
    }

    public static boolean isElastic(DemandCurve demand, double price) {
        return elasticity(demand, price) > 1.0;
    }

    public static double revenueMaximisingPrice(DemandCurve demand, double lo, double hi) {
        if (!(Double.isFinite(lo) && Double.isFinite(hi)) || lo <= 0.0 || hi <= lo) {
            throw new IllegalArgumentException("require 0 < lo < hi, got lo=" + lo + " hi=" + hi);
        }
        double a = lo;
        double b = hi;
        double c = b - GOLDEN_RATIO_INVERSE * (b - a);
        double d = a + GOLDEN_RATIO_INVERSE * (b - a);

        for (int i = 0; i < GOLDEN_SECTION_ITERATIONS && (b - a) > 1e-12 * Math.max(1.0, Math.abs(b)); i++) {
            if (revenue(demand, c) > revenue(demand, d)) {
                b = d;
            } else {
                a = c;
            }
            c = b - GOLDEN_RATIO_INVERSE * (b - a);
            d = a + GOLDEN_RATIO_INVERSE * (b - a);
        }
        return 0.5 * (a + b);
    }
}
