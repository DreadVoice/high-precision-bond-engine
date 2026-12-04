package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public record PricingResult(
        String bondId,
        LocalDate valuationDate,
        double cleanPrice,
        double accruedInterest,
        double dirtyPrice,
        double yieldToMaturity,
        double macaulayDuration,
        double modifiedDuration,
        double dv01,
        double convexity,
        List<CashFlow> cashFlows
) {
    public PricingResult {
        Objects.requireNonNull(bondId, "bondId");
        Objects.requireNonNull(valuationDate, "valuationDate");
        cashFlows = List.copyOf(Objects.requireNonNull(cashFlows, "cashFlows"));
    }

    public void assertPriceIdentity(double tolerance) {
        double residual = Math.abs(dirtyPrice - (cleanPrice + accruedInterest));
        if (residual > tolerance) {
            throw new AssertionError(bondId + ": dirty != clean + accrued, residual " + residual);
        }
    }
}
