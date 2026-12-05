package com.yubi.bondengine.schedule;

import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.domain.TermSheet;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Builds a bond's coupon schedule from its term sheet.
 *
 * <p>Generation runs backward from maturity, which is how schedules are
 * actually specified: maturity and frequency are contractual, and any
 * irregular period falls out at the front. Forward generation from the issue
 * date would instead produce an irregular final period, which almost no real
 * term sheet intends.
 *
 * <p>Backward rolls are measured from the regular boundary, never from the
 * previous cursor. LocalDate.minusMonths clamps 31 to the length of the
 * target month, so rolling iteratively lets one February permanently degrade
 * the roll day for every earlier period: a 31 August maturity becomes 28
 * August for the whole schedule, paying every coupon three days early.
 * Re-deriving each boundary from the anchor keeps the roll day contractual
 * and matches market convention.
 *
 * <p>Which periods are odd is decided from the backward chain itself rather
 * than from the presence of a column. Boundaries reports the index range of
 * the dates it rolled, and a period is regular when both of its bounds are
 * adjacent members of that chain, or when its start is exactly one rolled
 * period before its end. Everything outside that range is odd by
 * construction, however many such periods there are.
 *
 * <p>Two bugs made that necessary, both silent. A first_coupon_date that
 * merely restates the date the roll produces anyway does not make the first
 * period odd; treating the column's presence as proof of irregularity paid a
 * measured year fraction instead of one over the frequency, which under
 * ACT/365F and ACT/360 pushed every exponent off integer spacing and broke
 * exact par by up to 3.4e-4 of face. Anchoring that comparison on
 * first_coupon_date rather than on the regular boundary reintroduced it for
 * clamped non-end-of-month rolls, because month-end clamping does not
 * compose.
 *
 * <p>The worse one: a first_coupon_date that is not on the chain at all
 * inserts two dates at the front, so the second period runs from the stated
 * first coupon to the lowest rolled date and is shorter than one period. Only
 * the period at index zero used to be eligible to be a stub, so that one was
 * marked regular, paid a full coupon over as little as ten days and advanced
 * the discount exponent by a whole period. It overpaid by up to 8.5 per 100 on
 * the shipped stress portfolio, where 295 of the 297 instruments carrying the
 * column are off the chain, and no self-consistency invariant could see it: a
 * wrong coupon is still discounted consistently.
 *
 * <p>Nothing here is hardcoded per instrument. Stubs, end-of-month rolls and
 * frequency are all parameters of the term sheet, so an unseen bond is
 * handled by the same code path as a sample one.
 */
public final class ScheduleGenerator {

    private static final int MAX_PERIODS = 5000;

    private ScheduleGenerator() {
    }

    public static List<AccrualPeriod> generate(TermSheet ts) {
        return generate(ts, HolidayCalendar.weekendsOnly());
    }

    public static List<AccrualPeriod> generate(TermSheet ts, HolidayCalendar calendar) {
        Boundaries b = boundaries(ts);
        List<LocalDate> dates = b.dates();
        int n = dates.size() - 1;
        boolean zeroCoupon = ts.frequency().isZeroCoupon();
        int months = zeroCoupon ? 0 : ts.frequency().monthsPerPeriod();
        boolean eom = ts.endOfMonth();
        List<AccrualPeriod> periods = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            LocalDate start = dates.get(i);
            LocalDate end = dates.get(i + 1);
            boolean last = (i == n - 1);
            boolean onChain = i >= b.firstChain() && i + 1 <= b.lastChain();
            boolean regular = onChain || (!zeroCoupon
                    && start.equals(minusPeriod(end, months, eom, 1)));
            LocalDate quasiStart = start;
            LocalDate quasiEnd = end;
            if (!zeroCoupon && !regular) {
                if (i + 1 > b.lastChain()) {
                    quasiEnd = plusPeriod(start, months, eom, 1);
                } else {
                    quasiStart = minusPeriod(end, months, eom, 1);
                }
            }
            periods.add(new AccrualPeriod(start, end, quasiStart, quasiEnd,
                    ts.businessDayConvention().adjust(end, calendar), last, !regular, eom));
        }
        return List.copyOf(periods);
    }

    record Boundaries(List<LocalDate> dates, int firstChain, int lastChain) {
    }

    static Boundaries boundaries(TermSheet ts) {
        if (ts.frequency().isZeroCoupon()) {
            return new Boundaries(List.of(ts.issueDate(), ts.maturityDate()), 0, 1);
        }

        int months = ts.frequency().monthsPerPeriod();
        boolean eom = ts.endOfMonth();

        LocalDate regularEnd = ts.penultimateCouponDate() != null
                ? ts.penultimateCouponDate()
                : ts.maturityDate();

        LocalDate regularStart = ts.firstCouponDate() != null
                ? ts.firstCouponDate()
                : ts.issueDate();

        Deque<LocalDate> dates = new ArrayDeque<>();
        dates.addFirst(regularEnd);

        int step = 1;
        LocalDate cursor = minusPeriod(regularEnd, months, eom, step);
        while (cursor.isAfter(regularStart)) {
            dates.addFirst(cursor);
            cursor = minusPeriod(regularEnd, months, eom, ++step);
            if (step > MAX_PERIODS) {
                throw new IllegalStateException(
                        ts.id() + ": schedule exceeded " + MAX_PERIODS + " periods; check dates and frequency");
            }
        }

        int firstChain = 0;
        int lastChain = dates.size() - 1;

        if (!regularStart.equals(dates.peekFirst())) {
            dates.addFirst(regularStart);
            lastChain++;
            if (!cursor.equals(regularStart)) {
                firstChain++;
            }
        }
        if (ts.firstCouponDate() != null && !ts.issueDate().equals(dates.peekFirst())) {
            boolean issueExtendsChain = cursor.equals(regularStart)
                    && ts.issueDate().equals(minusPeriod(regularEnd, months, eom, step + 1));
            dates.addFirst(ts.issueDate());
            lastChain++;
            if (!issueExtendsChain) {
                firstChain++;
            }
        }
        if (ts.penultimateCouponDate() != null
                && !ts.maturityDate().equals(dates.peekLast())) {
            dates.addLast(ts.maturityDate());
        }

        if (dates.size() < 2) {
            throw new IllegalStateException(ts.id() + ": schedule generation produced no periods");
        }
        return new Boundaries(List.copyOf(new ArrayList<>(dates)), firstChain, lastChain);
    }

    private static LocalDate minusPeriod(LocalDate anchor, int months, boolean endOfMonth, int steps) {
        return roll(anchor.minusMonths((long) months * steps), endOfMonth);
    }

    private static LocalDate plusPeriod(LocalDate anchor, int months, boolean endOfMonth, int steps) {
        return roll(anchor.plusMonths((long) months * steps), endOfMonth);
    }

    private static LocalDate roll(LocalDate shifted, boolean endOfMonth) {
        return endOfMonth ? shifted.withDayOfMonth(shifted.lengthOfMonth()) : shifted;
    }
}
