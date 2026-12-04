package com.yubi.bondengine.pricing;

import com.yubi.bondengine.domain.CashFlow;

import java.util.List;

public final class RiskMeasures {

    private RiskMeasures() {
    }

    public record Risk(double macaulayDuration, double modifiedDuration, double dv01, double convexity) {
    }

    public static Risk compute(List<CashFlow> flows, int periodsPerYear, double yield, double dirtyPricePer100) {
        double growth = 1.0 + yield / periodsPerYear;
        if (growth < Discounting.MIN_GROWTH_FACTOR) {
            throw new ArithmeticException("risk measures undefined: 1 + y/m is non-positive");
        }

        double pvTotal = 0.0;
        double weightedTime = 0.0;
        double weightedConvexity = 0.0;

        for (CashFlow cf : flows) {
            double n = cf.periodsFromSettle();
            double years = n / periodsPerYear;
            double pv = cf.totalAmount() * Math.pow(growth, -n);
            pvTotal += pv;
            weightedTime += years * pv;
            weightedConvexity += years * (years + 1.0 / periodsPerYear) * pv;
        }

        if (pvTotal <= 0.0) {
            throw new ArithmeticException("risk measures undefined: non-positive present value");
        }

        double macaulay = weightedTime / pvTotal;
        double modified = macaulay / growth;
        double convexity = weightedConvexity / (pvTotal * growth * growth);
        double dv01 = modified * dirtyPricePer100 * 1e-4;

        return new Risk(macaulay, modified, dv01, convexity);
    }
}
