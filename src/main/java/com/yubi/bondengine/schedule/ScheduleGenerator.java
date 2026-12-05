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
 * <p>A first_coupon_date that merely restates the date the backward roll
 * would have produced anyway does not make the first period odd, so it does
 * not mark a stub. Treating the column's presence as proof of irregularity
 * paid the first coupon as a measured year fraction instead of one over the
 * frequency, which under ACT/365F and ACT/360 pushed every exponent off
 * integer spacing and broke the exact-par invariant by up to 3.4e-4 of face.
 * The conventions whose regular periods really are one over the frequency hid
 * it completely.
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
            boolean frontStub = (i == 0 && b.frontStub());
            boolean backStub = (last && b.backStub());
            LocalDate quasiStart = start;
            LocalDate quasiEnd = end;
            if (!zeroCoupon && frontStub) {
                quasiStart = minusPeriod(end, months, eom, 1);
            } else if (!zeroCoupon && backStub) {
                quasiEnd = plusPeriod(start, months, eom, 1);
            }
            periods.add(new AccrualPeriod(start, end, quasiStart, quasiEnd,
                    ts.businessDayConvention().adjust(end, calendar), last,
                    frontStub || backStub, eom));
        }
        return List.copyOf(periods);
    }

    record Boundaries(List<LocalDate> dates, boolean frontStub, boolean backStub) {
    }

    static Boundaries boundaries(TermSheet ts) {
        if (ts.frequency().isZeroCoupon()) {
            return new Boundaries(List.of(ts.issueDate(), ts.maturityDate()), false, false);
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

        boolean naturalFirstPeriod = ts.firstCouponDate() != null
                && ts.issueDate().equals(minusPeriod(ts.firstCouponDate(), months, eom, 1));
        boolean frontStub = (ts.firstCouponDate() != null && !naturalFirstPeriod)
                || !cursor.equals(regularStart);
        boolean backStub = ts.penultimateCouponDate() != null;

        if (!regularStart.equals(dates.peekFirst())) {
            dates.addFirst(regularStart);
        }
        if (ts.firstCouponDate() != null && !ts.issueDate().equals(dates.peekFirst())) {
            dates.addFirst(ts.issueDate());
        }
        if (backStub && !ts.maturityDate().equals(dates.peekLast())) {
            dates.addLast(ts.maturityDate());
        }

        if (dates.size() < 2) {
            throw new IllegalStateException(ts.id() + ": schedule generation produced no periods");
        }
        return new Boundaries(List.copyOf(new ArrayList<>(dates)), frontStub, backStub);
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
