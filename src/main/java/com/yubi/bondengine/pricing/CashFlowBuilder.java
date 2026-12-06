package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.domain.AmortizationSchedule;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.schedule.AccrualPeriod;
import com.yubi.bondengine.schedule.ScheduleGenerator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns a term sheet plus a settlement date into the remaining cash flows,
 * each tagged with its distance from settlement measured in coupon periods
 * rather than years.
 *
 * <p>Period-space time is the street convention, and it is not cosmetic. If
 * time were measured in calendar years, a bond settling exactly on a coupon
 * date would discount its next coupon by actual days over 365, which is not
 * exactly 0.5 for a semi-annual bond, and the par-price invariant would fail
 * in the eighth decimal place. In period space the exponents are exactly 1,
 * 2, 3 and so on, and par holds to about ten ulps, 1.3e-13 worst case across
 * the conventions tested, which is the rounding floor of the sum rather than
 * a convention error.
 *
 * <p>A coupon period can legitimately accrue nothing. A 30/360-family
 * convention assigns zero days to 30 March through 31 March, so a monthly
 * end-of-month bond issued on the 30th has a first period that pays no
 * interest at all. That is what the convention says, not a malformed term
 * sheet, so it yields a zero coupon at a zero exponent rather than an
 * internal error; seven instruments in the shipped stress portfolio are of
 * exactly that shape and used to throw when priced on their own issue date.
 *
 * <p>Regular periods advance the exponent by exactly one, as an integer
 * increment rather than a measured length, so the par invariant keeps its
 * full precision. A stub advances it by its own measured length in quasi-coupon
 * periods, which is the only way a 77-day final period sits 0.42 periods
 * after its predecessor instead of a full one.
 *
 * <p>The notional outstanding is tracked through the schedule rather than
 * assumed constant, because an amortizing bond pays each coupon on the
 * balance that survived the previous repayment. Getting this wrong overstates
 * every coupon after the first repayment, and the error compounds into the
 * price, the yield and every risk measure derived from them. The coupon rate
 * is likewise read per period from the coupon schedule, so a step-up changes
 * rate exactly where its contract says and nowhere else.
 */
public final class CashFlowBuilder {

    private CashFlowBuilder() {
    }

    public record Flows(
            List<CashFlow> flows,
            double accruedInterest,
            double accruedPeriodFraction,
            int periodsPerYear,
            double faceValue
    ) {
        public Flows {
            flows = List.copyOf(flows);
            if (flows.isEmpty()) {
                throw new IllegalArgumentException("no remaining cash flows at settlement");
            }
        }
    }

    public static Flows build(TermSheet ts, LocalDate settlement) {
        return build(ts, settlement, HolidayCalendar.weekendsOnly());
    }

    public static Flows build(TermSheet ts, LocalDate settlement, HolidayCalendar calendar) {
        if (settlement == null) {
            throw new IllegalArgumentException("settlement date is required and is never read from the clock");
        }
        if (settlement.isBefore(ts.issueDate())) {
            throw new IllegalArgumentException(
                    ts.id() + ": settlement " + settlement + " precedes issue date " + ts.issueDate());
        }
        if (!settlement.isBefore(ts.maturityDate())) {
            throw new IllegalArgumentException(
                    ts.id() + ": settlement " + settlement + " is on or after maturity " + ts.maturityDate());
        }

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts, calendar);
        DayCount dc = ts.dayCount();

        if (ts.frequency().isZeroCoupon()) {
            AccrualPeriod only = periods.get(0);

            double years = dc.yearFraction(settlement, ts.maturityDate(), only.context(1));
            CashFlow redemption = new CashFlow(
                    only.paymentDate(), only.start(), only.end(), 0.0, ts.faceValue(), years,
                    0.0, ts.faceValue());
            return new Flows(List.of(redemption), 0.0, 0.0, 1, ts.faceValue());
        }

        requireAmortizationOnScheduleDates(ts, periods);

        int m = ts.frequency().periodsPerYear();

        int firstFuture = -1;
        for (int i = 0; i < periods.size(); i++) {
            if (periods.get(i).end().isAfter(settlement)) {
                firstFuture = i;
                break;
            }
        }
        if (firstFuture < 0) {
            throw new IllegalStateException(ts.id() + ": no coupon period covers settlement " + settlement);
        }

        AccrualPeriod current = periods.get(firstFuture);
        double elapsed = current.accruedFraction(settlement, dc, m);
        double full = current.length(dc, m);
        double w = full <= 0.0 ? 0.0 : elapsed / full;

        double accrued = couponFor(ts, current, m) * w;

        AmortizationSchedule amortization = ts.amortization();
        List<CashFlow> flows = new ArrayList<>(periods.size() - firstFuture);
        double periodsFromSettle = current.isStub() ? m * (full - elapsed) : 1.0 - w;
        for (int i = firstFuture; i < periods.size(); i++) {
            AccrualPeriod p = periods.get(i);
            if (i > firstFuture) {
                periodsFromSettle += p.isStub() ? m * p.length(dc, m) : 1.0;
            }
            flows.add(new CashFlow(
                    p.paymentDate(),
                    p.start(),
                    p.end(),
                    couponFor(ts, p, m),
                    principalFor(ts, p),
                    periodsFromSettle,
                    ts.couponRateFor(p.start()),
                    ts.faceValue() * amortization.outstandingFractionAt(p.start())));
        }

        return new Flows(flows, accrued, w, m, ts.faceValue());
    }

    private static double couponFor(TermSheet ts, AccrualPeriod period, int m) {
        double notional = ts.faceValue() * ts.amortization().outstandingFractionAt(period.start());
        double rate = ts.couponRateFor(period.start());
        if (!period.isStub()) {
            return notional * rate / m;
        }
        return notional * rate * period.length(ts.dayCount(), m);
    }

    private static double principalFor(TermSheet ts, AccrualPeriod period) {
        return switch (ts.amortization()) {
            case AmortizationSchedule.None ignored -> period.isFinal() ? ts.faceValue() : 0.0;
            case AmortizationSchedule.Tranches tranches ->
                    ts.faceValue() * tranches.principalFractionDueIn(period.start(), period.end());
        };
    }

    private static void requireAmortizationOnScheduleDates(TermSheet ts, List<AccrualPeriod> periods) {
        if (!(ts.amortization() instanceof AmortizationSchedule.Tranches tranches)) {
            return;
        }
        Set<LocalDate> scheduleDates = new HashSet<>(periods.size());
        for (AccrualPeriod period : periods) {
            scheduleDates.add(period.end());
        }
        for (AmortizationSchedule.Tranche tranche : tranches.tranches()) {
            if (!scheduleDates.contains(tranche.date())) {
                throw new IllegalArgumentException(
                        ts.id() + ": amortization date " + tranche.date()
                                + " does not fall on a coupon schedule date");
            }
        }
    }
}
