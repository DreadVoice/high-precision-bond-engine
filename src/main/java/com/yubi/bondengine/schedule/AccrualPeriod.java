package com.yubi.bondengine.schedule;

import com.yubi.bondengine.conventions.AccrualContext;
import com.yubi.bondengine.conventions.DayCount;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
/**
 * One coupon period: the unadjusted accrual window, the quasi-coupon period
 * it is measured against, and the adjusted date on which cash actually moves.
 *
 * <p>Accrual and payment are kept separate because business-day adjustment
 * moves the payment, not the interest calculation, and conflating them is a
 * classic source of off-by-a-few-days valuation errors.
 *
 * <p>The quasi-coupon period is the third piece and the one that makes odd
 * periods correct. ICMA Rule 251 measures a period-relative day count
 * against the notional period the frequency would have produced, not against
 * the odd period itself. For a regular period the two coincide. For a stub
 * they do not, and measuring a stub against itself makes ACT/ACT ISMA return
 * identically one over the frequency, so the stub silently pays a full
 * regular coupon. Carrying the notional bounds explicitly is what prevents
 * that, and it is why the schedule generator derives them from the regular
 * boundary rather than from the stub.
 *
 * <p>A long odd period spans more than one notional period, and Rule 251
 * sums the fractions across them. yearFractionTo walks the notional periods
 * covering the accrual window and accumulates, which degenerates to a single
 * term for every regular period and for every short stub. Only a
 * period-relative convention is decomposed; the others are pure functions of
 * their two dates, so splitting the interval would be a no-op at best and an
 * end-of-month rounding artefact at worst.
 *
 * <p>Those conventions therefore measure the accrual window itself, not the
 * notional window, and the distinction is load-bearing in exactly one case: a
 * long first period begins before its notional period does. Handing such a
 * period the notional bounds as a single interval clamps the start forward and
 * drops the days in between, which on a 401-day first period under ACT/365F
 * silently pays a regular coupon instead of 401/365 of one. The year fraction
 * is accrual-window-driven and the notional period only ever supplies a
 * denominator.
 *
 * <p>endOfMonth is carried for one reason: extending the notional periods has
 * to roll exactly as the schedule generator rolled the real coupon dates. A
 * bare minusMonths clamps 29 February back to 29 August, where the
 * contractual roll gives 31 August, so the notional period comes out 184 days
 * instead of 182 and a long stub on an end-of-month bond is measured against
 * a period that was never contracted. Rolling real dates one way and notional
 * dates another is internally inconsistent whichever convention is preferred.
 *
 * <p>Every extension is measured from the regular boundary, never from the
 * notional bound next to it, for the same reason the schedule generator rolls
 * from its anchor. quasiStart is already one roll away from that boundary, and
 * month-end clamping does not compose: stepping back twice by six months from
 * 31 March reaches 30 March, where the contract says 31 March. Taking k+1
 * steps from the boundary in one go keeps the roll day contractual, and the
 * end-of-month path hides the difference entirely because the clamp is
 * idempotent there.
 *
 * <p>isStub is carried structurally rather than inferred by comparing period
 * lengths. An odd period pays a prorated coupon, and under conventions whose
 * regular periods are not exactly one over the frequency (ACT/365F, ACT/360)
 * length comparison cannot reliably distinguish a short period from an
 * ordinary one.
 */
public record AccrualPeriod(
        LocalDate start,
        LocalDate end,
        LocalDate quasiStart,
        LocalDate quasiEnd,
        LocalDate paymentDate,
        boolean isFinal,
        boolean isStub,
        boolean endOfMonth
) {

    private static final int MAX_QUASI_PERIODS = 400;

    public AccrualPeriod {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(quasiStart, "quasiStart");
        Objects.requireNonNull(quasiEnd, "quasiEnd");
        Objects.requireNonNull(paymentDate, "paymentDate");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("period end (" + end + ") must be after start (" + start + ")");
        }
        if (!quasiEnd.isAfter(quasiStart)) {
            throw new IllegalArgumentException(
                    "quasi-coupon end (" + quasiEnd + ") must be after start (" + quasiStart + ")");
        }
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(start) && date.isBefore(end);
    }

    public double length(DayCount dayCount, int couponsPerYear) {
        return yearFractionTo(end, dayCount, couponsPerYear);
    }

    public double accruedFraction(LocalDate date, DayCount dayCount, int couponsPerYear) {
        if (date.isBefore(start) || date.isAfter(end)) {
            throw new IllegalArgumentException(date + " lies outside period " + start + ".." + end);
        }
        return yearFractionTo(date, dayCount, couponsPerYear);
    }

    public double yearFractionTo(LocalDate upTo, DayCount dayCount, int couponsPerYear) {
        if (!upTo.isAfter(start)) {
            return 0.0;
        }
        List<LocalDate> bounds = quasiBounds(dayCount, couponsPerYear);
        double total = 0.0;
        for (int i = 0; i + 1 < bounds.size(); i++) {
            LocalDate quasiFrom = bounds.get(i);
            LocalDate quasiTo = bounds.get(i + 1);
            LocalDate from = quasiFrom.isBefore(start) ? start : quasiFrom;
            LocalDate to = quasiTo.isAfter(upTo) ? upTo : quasiTo;
            if (!to.isAfter(from)) {
                continue;
            }
            total += dayCount.yearFraction(from, to,
                    new AccrualContext(quasiFrom, quasiTo, couponsPerYear));
        }
        return total;
    }

    public AccrualContext context(int couponsPerYear) {
        return new AccrualContext(quasiStart, quasiEnd, couponsPerYear);
    }

    private List<LocalDate> quasiBounds(DayCount dayCount, int couponsPerYear) {
        if (!dayCount.isPeriodRelative()) {
            return List.of(start, end);
        }
        if (couponsPerYear < 1 || 12 % couponsPerYear != 0) {
            throw new IllegalStateException("a period-relative day count needs a frequency that "
                    + "divides 12 to derive notional periods, got " + couponsPerYear
                    + " coupons per year");
        }
        int months = 12 / couponsPerYear;
        Deque<LocalDate> bounds = new ArrayDeque<>();
        bounds.addLast(quasiStart);
        bounds.addLast(quasiEnd);
        for (int k = 1; bounds.peekFirst().isAfter(start); k++) {
            guard(k);
            bounds.addFirst(roll(quasiEnd.minusMonths((long) months * (k + 1))));
        }
        for (int k = 1; bounds.peekLast().isBefore(end); k++) {
            guard(k);
            bounds.addLast(roll(quasiStart.plusMonths((long) months * (k + 1))));
        }
        return new ArrayList<>(bounds);
    }

    private LocalDate roll(LocalDate shifted) {
        return endOfMonth ? shifted.withDayOfMonth(shifted.lengthOfMonth()) : shifted;
    }

    private void guard(int k) {
        if (k > MAX_QUASI_PERIODS) {
            throw new IllegalStateException("accrual window " + start + ".." + end
                    + " spans more than " + MAX_QUASI_PERIODS + " quasi-coupon periods");
        }
    }
}
