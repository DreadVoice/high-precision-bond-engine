package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * The complete valuation of one instrument as of one settlement date.
 *
 * <p>The identity dirty == clean + accrued holds by construction;
 * assertPriceIdentity states it as an executable invariant. Prices are per
 * 100 of face value, the market quoting convention.
 *
 * <p>weightedAverageLife is the principal-weighted average time in years to
 * principal repayment. For a bullet bond it is simply the time to maturity
 * and carries no information, which is exactly why it is reported: for an
 * amortizing bond it is the single number that says how much earlier the
 * principal actually comes back, and comparing it against time to maturity
 * is the quickest check that an amortization schedule was applied at all.
 */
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
        double weightedAverageLife,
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
