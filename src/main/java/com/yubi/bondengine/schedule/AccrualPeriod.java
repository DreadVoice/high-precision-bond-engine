package com.yubi.bondengine.schedule;

import com.yubi.bondengine.conventions.AccrualContext;
import com.yubi.bondengine.conventions.DayCount;

import java.time.LocalDate;
import java.util.Objects;

public record AccrualPeriod(
        LocalDate start,
        LocalDate end,
        LocalDate paymentDate,
        boolean isFinal,
        boolean isStub
) {

    public AccrualPeriod {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(paymentDate, "paymentDate");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("period end (" + end + ") must be after start (" + start + ")");
        }
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(start) && date.isBefore(end);
    }

    public double length(DayCount dayCount, int couponsPerYear) {
        return dayCount.yearFraction(start, end, context(couponsPerYear));
    }

    public double accruedFraction(LocalDate date, DayCount dayCount, int couponsPerYear) {
        if (date.isBefore(start) || date.isAfter(end)) {
            throw new IllegalArgumentException(date + " lies outside period " + start + ".." + end);
        }
        return dayCount.yearFraction(start, date, context(couponsPerYear));
    }

    public AccrualContext context(int couponsPerYear) {
        return new AccrualContext(start, end, couponsPerYear);
    }
}
