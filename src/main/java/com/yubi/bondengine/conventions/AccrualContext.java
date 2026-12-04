package com.yubi.bondengine.conventions;

import java.time.LocalDate;

/**
 * The enclosing coupon period for a day-count calculation.
 *
 * <p>Most conventions ignore it; ACT/ACT ISMA does not, since its
 * denominator is the length of the enclosing period times the coupon
 * frequency. Passing it explicitly keeps every DayCount a pure function of
 * its arguments, which is what makes the engine reproducible.
 */
public record AccrualContext(LocalDate periodStart, LocalDate periodEnd, int couponsPerYear) {

    public AccrualContext {
        if (periodStart == null || periodEnd == null) {
            throw new IllegalArgumentException("period bounds must not be null");
        }
        if (!periodEnd.isAfter(periodStart)) {
            throw new IllegalArgumentException(
                    "periodEnd (" + periodEnd + ") must be after periodStart (" + periodStart + ")");
        }
        if (couponsPerYear < 1) {
            throw new IllegalArgumentException("couponsPerYear must be >= 1, got " + couponsPerYear);
        }
    }

    public static AccrualContext none(LocalDate start, LocalDate end) {
        return new AccrualContext(start, end.isAfter(start) ? end : start.plusDays(1), 1);
    }
}
