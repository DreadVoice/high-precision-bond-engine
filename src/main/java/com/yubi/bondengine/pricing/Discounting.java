package com.yubi.bondengine.pricing;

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
}
