package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.Objects;

public record CashFlow(
        LocalDate paymentDate,
        LocalDate accrualStart,
        LocalDate accrualEnd,
        double couponAmount,
        double principalAmount,
        double periodsFromSettle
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
    }

    public double totalAmount() {
        return couponAmount + principalAmount;
    }
}
