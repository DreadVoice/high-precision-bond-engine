package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.curves.DiscountCurve;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;

import java.time.LocalDate;
import java.util.List;

/**
 * The engine's public pricing surface.
 *
 * <p>All prices are quoted per 100 of face value, the market convention, so
 * a bond trading at par prices to 100.0 regardless of its notional.
 *
 * <p>Invariants guaranteed here, each asserted in the test suite: dirty
 * equals clean plus accrued, exactly, by construction; a coupon rate equal
 * to the yield implies a clean price of 100 on a coupon date, to within
 * 1.3e-13 and asserted at 1e-12; price is strictly decreasing in yield; and
 * the price/yield round trip returns the original yield to within 1e-10.
 *
 * <p>Each instrument's {@code stubDiscounting} convention is read from its
 * term sheet and threaded through pricing, inversion and sensitivities
 * together, so a single instrument is never valued under one convention and
 * risk-managed under another.
 */
public final class BondPricer {

    public static final double ROUND_TRIP_TOLERANCE = 1e-10;

    private BondPricer() {
    }

    public static double dirtyPriceFromYield(TermSheet ts, LocalDate settlement, double yield) {
        return dirtyPriceFromYield(ts, settlement, yield, HolidayCalendar.weekendsOnly());
    }

    public static double dirtyPriceFromYield(TermSheet ts, LocalDate settlement, double yield,
                                             HolidayCalendar calendar) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement, calendar);
        return per100(Discounting.presentValue(
                flows.flows(), yield, flows.periodsPerYear(), ts.stubDiscounting()), ts);
    }

    public static double cleanPriceFromYield(TermSheet ts, LocalDate settlement, double yield) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement);
        double dirty = per100(Discounting.presentValue(
                flows.flows(), yield, flows.periodsPerYear(), ts.stubDiscounting()), ts);
        return dirty - per100(flows.accruedInterest(), ts);
    }

    public static double accruedInterest(TermSheet ts, LocalDate settlement) {
        return per100(CashFlowBuilder.build(ts, settlement).accruedInterest(), ts);
    }

    public static double yieldFromCleanPrice(TermSheet ts, LocalDate settlement, double cleanPricePer100) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement);
        double accrued100 = per100(flows.accruedInterest(), ts);
        double targetDirtyCurrency = toCurrency(cleanPricePer100 + accrued100, ts);
        return YieldSolver.solve(flows.flows(), flows.periodsPerYear(), targetDirtyCurrency,
                ts.stubDiscounting());
    }

    public static double yieldFromDirtyPrice(TermSheet ts, LocalDate settlement, double dirtyPricePer100) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement);
        return YieldSolver.solve(flows.flows(), flows.periodsPerYear(), toCurrency(dirtyPricePer100, ts),
                ts.stubDiscounting());
    }

    public static double dirtyPriceFromCurve(TermSheet ts, LocalDate settlement, DiscountCurve curve) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement);
        double pv = 0.0;
        for (CashFlow cf : flows.flows()) {
            double years = DiscountCurve.yearsBetween(settlement, cf.paymentDate());
            pv += cf.totalAmount() * curve.discountFactor(years);
        }
        return per100(pv, ts);
    }

    public static PricingResult priceFromYield(TermSheet ts, LocalDate settlement, double yield) {
        return priceFromYield(ts, settlement, yield, HolidayCalendar.weekendsOnly());
    }

    public static PricingResult priceFromYield(TermSheet ts, LocalDate settlement, double yield,
                                               HolidayCalendar calendar) {
        CashFlowBuilder.Flows flows = CashFlowBuilder.build(ts, settlement, calendar);
        List<CashFlow> cfs = flows.flows();
        int m = flows.periodsPerYear();

        double dirtyCurrency = Discounting.presentValue(cfs, yield, m, ts.stubDiscounting());
        if (!Double.isFinite(dirtyCurrency)) {
            throw new ArithmeticException(ts.id() + ": yield " + yield + " is outside the discounting domain");
        }

        double dirty = per100(dirtyCurrency, ts);
        double accrued = per100(flows.accruedInterest(), ts);
        double clean = dirty - accrued;

        RiskMeasures.Risk risk = RiskMeasures.compute(cfs, m, yield, dirty, ts.stubDiscounting());

        PricingResult result = new PricingResult(
                ts.id(), settlement, clean, accrued, dirty, yield,
                risk.macaulayDuration(), risk.modifiedDuration(), risk.dv01(), risk.convexity(),
                RiskMeasures.weightedAverageLife(cfs, m), cfs);
        result.assertPriceIdentity(ROUND_TRIP_TOLERANCE);
        return result;
    }

    public static PricingResult priceFromCleanPrice(TermSheet ts, LocalDate settlement, double cleanPricePer100) {
        double yield = yieldFromCleanPrice(ts, settlement, cleanPricePer100);
        return priceFromYield(ts, settlement, yield);
    }

    private static double per100(double currencyAmount, TermSheet ts) {
        return currencyAmount * 100.0 / ts.faceValue();
    }

    private static double toCurrency(double pricePer100, TermSheet ts) {
        return pricePer100 * ts.faceValue() / 100.0;
    }
}
