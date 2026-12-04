package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * A single contractual payment.
 *
 * <p>periodsFromSettle is the time to payment measured in coupon periods,
 * the exponent used by street-convention discounting.
 *
 * <p>Each flow carries the coupon rate that produced it and the notional
 * outstanding during its accrual period. Both are redundant for a plain
 * bullet bond, where they never change, and both are the whole story for a
 * step-up or amortizing issue: without them a reader of the cash-flow table
 * cannot tell a rate change from a principal repayment, and an auditor
 * cannot recompute the coupon from the row it appears in.
 */
public record CashFlow(
        LocalDate paymentDate,
        LocalDate accrualStart,
        LocalDate accrualEnd,
        double couponAmount,
        double principalAmount,
        double periodsFromSettle,
        double couponRate,
        double outstandingNotional
) {
    public CashFlow {
        Objects.requireNonNull(paymentDate, "paymentDate");
        Objects.requireNonNull(accrualStart, "accrualStart");
        Objects.requireNonNull(accrualEnd, "accrualEnd");
        if (!Double.isFinite(couponAmount) || !Double.isFinite(principalAmount)) {
            throw new IllegalArgumentException("cash flow amounts must be finite");
        }
        if (!Double.isFinite(periodsFromSettle) || periodsFromSettle < 0.0) {
            throw new IllegalArgumentException(
                    "periodsFromSettle must be finite and non-negative, got " + periodsFromSettle);
        }
        if (!Double.isFinite(couponRate) || couponRate < 0.0) {
            throw new IllegalArgumentException("couponRate must be finite and non-negative, got " + couponRate);
        }
        if (!Double.isFinite(outstandingNotional) || outstandingNotional < 0.0) {
            throw new IllegalArgumentException(
                    "outstandingNotional must be finite and non-negative, got " + outstandingNotional);
        }
    }

    public CashFlow(LocalDate paymentDate,
                    LocalDate accrualStart,
                    LocalDate accrualEnd,
                    double couponAmount,
                    double principalAmount,
                    double periodsFromSettle) {
        this(paymentDate, accrualStart, accrualEnd, couponAmount, principalAmount,
                periodsFromSettle, 0.0, 0.0);
    }

    public double totalAmount() {
        return couponAmount + principalAmount;
    }
}
