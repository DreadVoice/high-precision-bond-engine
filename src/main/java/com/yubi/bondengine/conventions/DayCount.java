package com.yubi.bondengine.conventions;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Day-count conventions: the contractual rule for converting a pair of dates
 * into a fraction of a year.
 *
 * <p>The highest-risk correctness surface in the engine. On 1bn notional at
 * 8%, one mis-counted day is roughly 219,000 of interest. Each convention is
 * implemented against its written definition and verified in DayCountTest
 * against hand-computed values rather than against another implementation.
 *
 * <p>Sealed on purpose: the compiler proves that every switch over
 * conventions is exhaustive, so adding one cannot silently fall through a
 * default branch.
 */
public sealed interface DayCount {

    double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx);

    String code();

    default boolean isPeriodRelative() {
        return false;
    }

    default double yearFraction(LocalDate start, LocalDate end) {
        return yearFraction(start, end, AccrualContext.none(start, end));
    }

    static DayCount of(String code) {
        String c = code == null ? "" : code.trim().toUpperCase().replace("-", "/").replace("_", "/");
        return switch (c) {
            case "ACT/360", "ACTUAL/360", "A/360" -> new Act360();
            case "ACT/365F", "ACT/365", "ACTUAL/365", "A/365F" -> new Act365F();
            case "30/360", "30/360BB", "30/360 BOND BASIS", "BOND BASIS" -> new Thirty360BondBasis();
            case "30/360US", "30/360 US", "30/360SIA", "30U/360" -> new Thirty360US();
            case "30E/360", "30/360E", "EUROBOND" -> new ThirtyE360();
            case "ACT/ACT", "ACT/ACT ISMA", "ACT/ACTISMA", "ACT/ACT/ISMA" -> new ActActISMA();
            default -> throw new IllegalArgumentException("Unknown day count convention: " + code);
        };
    }

    private static long actualDays(LocalDate start, LocalDate end) {
        return ChronoUnit.DAYS.between(start, end);
    }

    private static double thirty360(int d1, int m1, int y1, int d2, int m2, int y2) {
        return (360.0 * (y2 - y1) + 30.0 * (m2 - m1) + (d2 - d1)) / 360.0;
    }

    private static boolean isLastDayOfFebruary(LocalDate d) {
        return d.getMonthValue() == 2 && d.getDayOfMonth() == d.lengthOfMonth();
    }

    record Act360() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            return actualDays(start, end) / 360.0;
        }
        @Override public String code() { return "ACT/360"; }
    }

    record Act365F() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            return actualDays(start, end) / 365.0;
        }
        @Override public String code() { return "ACT/365F"; }
    }

    record Thirty360BondBasis() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            int d1 = start.getDayOfMonth();
            int d2 = end.getDayOfMonth();
            if (d2 == 31 && d1 >= 30) d2 = 30;
            if (d1 == 31) d1 = 30;
            return thirty360(d1, start.getMonthValue(), start.getYear(),
                             d2, end.getMonthValue(), end.getYear());
        }
        @Override public String code() { return "30/360"; }
    }

    record Thirty360US() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            int d1 = start.getDayOfMonth();
            int d2 = end.getDayOfMonth();
            boolean startEndFeb = isLastDayOfFebruary(start);
            if (startEndFeb && isLastDayOfFebruary(end)) d2 = 30;
            if (d2 == 31 && d1 >= 30) d2 = 30;
            if (startEndFeb) d1 = 30;
            if (d1 == 31) d1 = 30;
            return thirty360(d1, start.getMonthValue(), start.getYear(),
                             d2, end.getMonthValue(), end.getYear());
        }
        @Override public String code() { return "30/360US"; }
    }

    record ThirtyE360() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            int d1 = Math.min(start.getDayOfMonth(), 30);
            int d2 = Math.min(end.getDayOfMonth(), 30);
            return thirty360(d1, start.getMonthValue(), start.getYear(),
                             d2, end.getMonthValue(), end.getYear());
        }
        @Override public String code() { return "30E/360"; }
    }

    record ActActISMA() implements DayCount {
        @Override public double yearFraction(LocalDate start, LocalDate end, AccrualContext ctx) {
            long periodDays = actualDays(ctx.periodStart(), ctx.periodEnd());
            if (periodDays <= 0) {
                throw new IllegalStateException("degenerate coupon period in ACT/ACT ISMA");
            }
            return actualDays(start, end) / (periodDays * (double) ctx.couponsPerYear());
        }
        @Override public String code() { return "ACT/ACT"; }
        @Override public boolean isPeriodRelative() { return true; }
    }
}
