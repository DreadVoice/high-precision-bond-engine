package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.schedule.AccrualPeriod;
import com.yubi.bondengine.schedule.ScheduleGenerator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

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
                    only.paymentDate(), only.start(), only.end(), 0.0, ts.faceValue(), years);
            return new Flows(List.of(redemption), 0.0, 0.0, 1, ts.faceValue());
        }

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
        if (full <= 0.0) {
            throw new IllegalStateException(ts.id() + ": degenerate current coupon period");
        }
        double w = elapsed / full;

        double currentCoupon = couponFor(ts, current, m);
        double accrued = currentCoupon * w;

        List<CashFlow> flows = new ArrayList<>(periods.size() - firstFuture);
        for (int i = firstFuture; i < periods.size(); i++) {
            AccrualPeriod p = periods.get(i);
            double periodsFromSettle = (1.0 - w) + (i - firstFuture);
            flows.add(new CashFlow(
                    p.paymentDate(),
                    p.start(),
                    p.end(),
                    couponFor(ts, p, m),
                    p.isFinal() ? ts.faceValue() : 0.0,
                    periodsFromSettle));
        }

        return new Flows(flows, accrued, w, m, ts.faceValue());
    }

    private static double couponFor(TermSheet ts, AccrualPeriod period, int m) {
        if (!period.isStub()) {
            return ts.couponAmount();
        }
        return ts.faceValue() * ts.couponRate() * period.length(ts.dayCount(), m);
    }
}
