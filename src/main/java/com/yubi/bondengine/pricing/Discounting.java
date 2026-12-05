package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.CashFlow;

import java.util.List;

/**
 * Street-convention discounting primitives.
 *
 * <p>All summation runs over the cash-flow list in ascending date order on a
 * single thread. That is a determinism requirement, not an oversight:
 * floating-point addition is not associative, so a parallel reduction would
 * produce run-to-run differences in the final decimal places and break bit-
 * level reproducibility of a valuation.
 *
 * <p>The {@link StubDiscounting#SIMPLE} convention is implemented as a scalar
 * factor on the compounded present value rather than as a second summation
 * loop, which is exact rather than an approximation. Because
 * {@code CashFlowBuilder} sets {@code n_k = w + (k - 1)} with {@code w} the
 * unelapsed fraction of the current period, the exponents differ by exactly
 * one, so {@code k - 1 = n_k - w} and
 *
 * <p>{@code sum CF_k (1+i)^-(k-1) = (1+i)^w * sum CF_k (1+i)^-n_k}
 *
 * <p>giving {@code D_simple = PV_compounded * (1+i)^w / (1 + i*w)}. One extra
 * multiply, no second pass, and the compounded path is left byte-identical so
 * the golden hash and every existing assertion are untouched.
 */
public final class Discounting {

    private Discounting() {
    }

    static final double MIN_GROWTH_FACTOR = 1e-9;

    public static double discountFactor(double yield, int periodsPerYear, double periods) {
        double growth = 1.0 + yield / periodsPerYear;
        if (growth < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        return Math.pow(growth, -periods);
    }

    public static double presentValue(List<CashFlow> flows, double yield, int periodsPerYear) {
        double growth = 1.0 + yield / periodsPerYear;
        if (growth < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        double pv = 0.0;
        for (CashFlow cf : flows) {
            pv += cf.totalAmount() * Math.pow(growth, -cf.periodsFromSettle());
        }
        return pv;
    }

    public static double presentValueDerivative(List<CashFlow> flows, double yield, int periodsPerYear) {
        double growth = 1.0 + yield / periodsPerYear;
        if (growth < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        double d = 0.0;
        for (CashFlow cf : flows) {
            double n = cf.periodsFromSettle();
            d += cf.totalAmount() * (-n) * Math.pow(growth, -n - 1.0);
        }
        return d / periodsPerYear;
    }

    public static double presentValueSecondDerivative(List<CashFlow> flows, double yield, int periodsPerYear) {
        double growth = 1.0 + yield / periodsPerYear;
        if (growth < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        double d = 0.0;
        for (CashFlow cf : flows) {
            double n = cf.periodsFromSettle();
            d += cf.totalAmount() * n * (n + 1.0) * Math.pow(growth, -n - 2.0);
        }
        return d / ((double) periodsPerYear * periodsPerYear);
    }

    public static double firstPeriodFraction(List<CashFlow> flows) {
        if (flows.isEmpty()) {
            return 1.0;
        }
        return flows.get(0).periodsFromSettle();
    }

    public static double presentValue(List<CashFlow> flows, double yield, int periodsPerYear,
                                      StubDiscounting stub) {
        double pv = presentValue(flows, yield, periodsPerYear);
        if (stub != StubDiscounting.SIMPLE || !Double.isFinite(pv)) {
            return pv;
        }
        double factor = stubFactor(yield, periodsPerYear, firstPeriodFraction(flows));
        return Double.isFinite(factor) ? pv * factor : Double.NaN;
    }

    public static double presentValueDerivative(List<CashFlow> flows, double yield, int periodsPerYear,
                                                StubDiscounting stub) {
        double d = presentValueDerivative(flows, yield, periodsPerYear);
        if (stub != StubDiscounting.SIMPLE || !Double.isFinite(d)) {
            return d;
        }
        double w = firstPeriodFraction(flows);
        double pv = presentValue(flows, yield, periodsPerYear);
        double f = stubFactor(yield, periodsPerYear, w);
        double f1 = stubFactorDerivative(yield, periodsPerYear, w);
        if (!Double.isFinite(pv) || !Double.isFinite(f) || !Double.isFinite(f1)) {
            return Double.NaN;
        }
        return d * f + pv * f1;
    }

    public static double presentValueSecondDerivative(List<CashFlow> flows, double yield, int periodsPerYear,
                                                       StubDiscounting stub) {
        double d2 = presentValueSecondDerivative(flows, yield, periodsPerYear);
        if (stub != StubDiscounting.SIMPLE || !Double.isFinite(d2)) {
            return d2;
        }
        double w = firstPeriodFraction(flows);
        double pv = presentValue(flows, yield, periodsPerYear);
        double d1 = presentValueDerivative(flows, yield, periodsPerYear);
        double f = stubFactor(yield, periodsPerYear, w);
        double f1 = stubFactorDerivative(yield, periodsPerYear, w);
        double f2 = stubFactorSecondDerivative(yield, periodsPerYear, w);
        if (!Double.isFinite(pv) || !Double.isFinite(d1)
                || !Double.isFinite(f) || !Double.isFinite(f1) || !Double.isFinite(f2)) {
            return Double.NaN;
        }
        return d2 * f + 2.0 * d1 * f1 + pv * f2;
    }

    static double stubFactor(double yield, int periodsPerYear, double w) {
        w -= Math.floor(w);
        double i = yield / periodsPerYear;
        double growth = 1.0 + i;
        double simple = 1.0 + i * w;
        if (growth < MIN_GROWTH_FACTOR || Math.abs(simple) < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        return Math.pow(growth, w) / simple;
    }

    static double stubFactorDerivative(double yield, int periodsPerYear, double w) {
        w -= Math.floor(w);
        double i = yield / periodsPerYear;
        double growth = 1.0 + i;
        double simple = 1.0 + i * w;
        if (growth < MIN_GROWTH_FACTOR || Math.abs(simple) < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        double di = w * i * (w - 1.0) * Math.pow(growth, w - 1.0) / (simple * simple);
        return di / periodsPerYear;
    }

    static double stubFactorSecondDerivative(double yield, int periodsPerYear, double w) {
        w -= Math.floor(w);
        double i = yield / periodsPerYear;
        double growth = 1.0 + i;
        double simple = 1.0 + i * w;
        if (growth < MIN_GROWTH_FACTOR || Math.abs(simple) < MIN_GROWTH_FACTOR) {
            return Double.NaN;
        }
        double s2 = simple * simple;
        double s3 = s2 * simple;
        double term1 = w * (w - 1.0) * Math.pow(growth, w - 1.0) / s2;
        double term2 = w * i * (w - 1.0) * (w - 1.0) * Math.pow(growth, w - 2.0) / s2;
        double term3 = 2.0 * w * w * i * (w - 1.0) * Math.pow(growth, w - 1.0) / s3;
        double di2 = term1 + term2 - term3;
        return di2 / ((double) periodsPerYear * periodsPerYear);
    }
}
