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
        List<AccrualPeriod> periods = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            LocalDate start = dates.get(i);
            LocalDate end = dates.get(i + 1);
            boolean last = (i == n - 1);
            boolean stub = (i == 0 && b.frontStub()) || (last && b.backStub());
            periods.add(new AccrualPeriod(start, end, ts.businessDayConvention().adjust(end, calendar), last, stub));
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

        LocalDate cursor = minusPeriod(regularEnd, months, eom);
        int guard = 0;
        while (cursor.isAfter(regularStart)) {
            dates.addFirst(cursor);
            cursor = minusPeriod(cursor, months, eom);
            if (++guard > MAX_PERIODS) {
                throw new IllegalStateException(
                        ts.id() + ": schedule exceeded " + MAX_PERIODS + " periods; check dates and frequency");
            }
        }

        boolean frontStub = ts.firstCouponDate() != null || !cursor.equals(regularStart);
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

    private static LocalDate minusPeriod(LocalDate anchor, int months, boolean endOfMonth) {
        LocalDate shifted = anchor.minusMonths(months);
        return endOfMonth ? shifted.withDayOfMonth(shifted.lengthOfMonth()) : shifted;
    }
}
