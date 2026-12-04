package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.AmortizationSchedule;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.CouponSchedule;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step-up coupons and amortizing principal.
 *
 * <p>Two properties carry most of the weight here. The first is that the new
 * machinery is invisible when it is not used: a single-step fixed schedule
 * with no amortization must reproduce the scalar-rate bullet path bit for
 * bit, because anything else means the generalisation silently moved every
 * existing valuation. The second is the par invariant, which generalises to
 * amortizing debt: an instrument paying its discount rate on whatever
 * notional is outstanding prices at exactly 100 whatever the repayment
 * schedule looks like. That is a closed-form fact about the arithmetic, not
 * a tolerance-matching exercise, so it pins the declining-balance logic in a
 * way that comparing against hand-computed cash flows cannot.
 */
class StepUpAmortizingTest {

    private static final LocalDate ISSUE = LocalDate.of(2024, 1, 10);
    private static final LocalDate MATURITY = LocalDate.of(2029, 1, 10);
    private static final LocalDate STEP_DATE = LocalDate.of(2027, 1, 10);
    private static final LocalDate SETTLEMENT = LocalDate.of(2026, 12, 7);
    private static final double FACE = 1_000_000.00;

    private static TermSheet axisBank() {
        return new TermSheet(
                "INE238A08468", ISSUE, MATURITY,
                CouponSchedule.stepUp(List.of(
                        new CouponSchedule.Step(ISSUE, STEP_DATE, 0.0810),
                        new CouponSchedule.Step(STEP_DATE, MATURITY, 0.0865))),
                Frequency.QUARTERLY, DayCount.of("ACT/ACT"), FACE,
                null, null, BusinessDayConvention.PRECEDING, false,
                AmortizationSchedule.tranches(List.of(
                        new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 10), 0.50),
                        new AmortizationSchedule.Tranche(MATURITY, 0.50))));
    }

    @Test
    @DisplayName("INVARIANT: a single-step fixed schedule reproduces the scalar-rate path exactly")
    void fixedScheduleReproducesScalarPath() {
        TermSheet scalar = TermSheet.regular("BULLET", ISSUE, MATURITY, 0.0810,
                Frequency.QUARTERLY, DayCount.of("ACT/ACT"), FACE);
        TermSheet viaSchedule = scalar.withCouponSchedule(
                CouponSchedule.stepUp(List.of(new CouponSchedule.Step(ISSUE, MATURITY, 0.0810))));

        PricingResult a = BondPricer.priceFromYield(scalar, SETTLEMENT, 0.0885);
        PricingResult b = BondPricer.priceFromYield(viaSchedule, SETTLEMENT, 0.0885);

        assertEquals(a.cleanPrice(), b.cleanPrice(), 0.0, "clean price must match to the last bit");
        assertEquals(a.accruedInterest(), b.accruedInterest(), 0.0);
        assertEquals(a.dirtyPrice(), b.dirtyPrice(), 0.0);
        assertEquals(a.modifiedDuration(), b.modifiedDuration(), 0.0);
        assertEquals(a.convexity(), b.convexity(), 0.0);
    }

    @Test
    @DisplayName("INVARIANT: an amortizing bond yielding its coupon rate still prices at exactly 100")
    void parHoldsForAmortizingBond() {
        TermSheet amortizing = new TermSheet(
                "AMORT-PAR", ISSUE, MATURITY, CouponSchedule.fixed(0.08),
                Frequency.QUARTERLY, DayCount.of("ACT/ACT"), 1000.0,
                null, null, BusinessDayConvention.NONE, false,
                AmortizationSchedule.tranches(List.of(
                        new AmortizationSchedule.Tranche(LocalDate.of(2027, 1, 10), 0.25),
                        new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 10), 0.25),
                        new AmortizationSchedule.Tranche(LocalDate.of(2028, 7, 10), 0.10),
                        new AmortizationSchedule.Tranche(MATURITY, 0.40))));

        PricingResult r = BondPricer.priceFromYield(amortizing, LocalDate.of(2026, 10, 10), 0.08);

        assertEquals(0.0, r.accruedInterest(), 1e-12, "settlement on a coupon date accrues nothing");
        assertEquals(100.0, r.cleanPrice(), 1e-9,
                "par must hold on the outstanding balance, not only on original face");
    }

    @Test
    @DisplayName("the step-up rate changes exactly on its contractual date and nowhere else")
    void stepUpRateChangesOnContractDate() {
        List<CashFlow> flows = BondPricer.priceFromYield(axisBank(), SETTLEMENT, 0.0885).cashFlows();

        for (CashFlow cf : flows) {
            double expected = cf.accrualStart().isBefore(STEP_DATE) ? 0.0810 : 0.0865;
            assertEquals(expected, cf.couponRate(), 1e-15,
                    "wrong rate on the period starting " + cf.accrualStart());
            assertEquals(cf.outstandingNotional() * cf.couponRate() / 4.0, cf.couponAmount(), 1e-9,
                    "coupon must be recomputable from the rate and notional on its own row");
        }
    }

    @Test
    @DisplayName("coupons after a principal repayment are computed on the reduced balance")
    void couponsFollowTheOutstandingBalance() {
        List<CashFlow> flows = BondPricer.priceFromYield(axisBank(), SETTLEMENT, 0.0885).cashFlows();
        LocalDate firstRepayment = LocalDate.of(2028, 1, 10);

        for (CashFlow cf : flows) {
            double expectedNotional = cf.accrualStart().isBefore(firstRepayment) ? FACE : FACE / 2.0;
            assertEquals(expectedNotional, cf.outstandingNotional(), 1e-9,
                    "wrong outstanding notional on the period starting " + cf.accrualStart());
        }

        CashFlow lastBeforeRepayment = flows.stream()
                .filter(cf -> cf.accrualEnd().equals(firstRepayment)).findFirst().orElseThrow();
        CashFlow firstAfterRepayment = flows.stream()
                .filter(cf -> cf.accrualStart().equals(firstRepayment)).findFirst().orElseThrow();

        assertEquals(FACE * 0.0865 / 4.0, lastBeforeRepayment.couponAmount(), 1e-9);
        assertEquals(FACE / 2.0 * 0.0865 / 4.0, firstAfterRepayment.couponAmount(), 1e-9);
        assertEquals(lastBeforeRepayment.couponAmount() / 2.0, firstAfterRepayment.couponAmount(), 1e-9,
                "halving the notional must halve the coupon");
    }

    @Test
    @DisplayName("INVARIANT: principal repayments sum to original face value and land on their tranche dates")
    void principalRepaymentsSumToFace() {
        List<CashFlow> flows = BondPricer.priceFromYield(axisBank(), SETTLEMENT, 0.0885).cashFlows();

        double totalPrincipal = 0.0;
        for (CashFlow cf : flows) {
            totalPrincipal += cf.principalAmount();
            if (cf.principalAmount() > 0.0) {
                assertEquals(FACE / 2.0, cf.principalAmount(), 1e-9);
                assertTrue(cf.accrualEnd().equals(LocalDate.of(2028, 1, 10))
                                || cf.accrualEnd().equals(MATURITY),
                        "principal appeared on an unscheduled date: " + cf.accrualEnd());
            }
        }
        assertEquals(FACE, totalPrincipal, 1e-9, "every rupee of principal must be repaid exactly once");
    }

    @Test
    @DisplayName("weighted average life is shorter than time to maturity for an amortizing bond")
    void weightedAverageLifeShortensWithAmortization() {
        PricingResult amortizing = BondPricer.priceFromYield(axisBank(), SETTLEMENT, 0.0885);
        PricingResult bullet = BondPricer.priceFromYield(
                axisBank().withAmortization(AmortizationSchedule.none()), SETTLEMENT, 0.0885);

        assertTrue(amortizing.weightedAverageLife() < bullet.weightedAverageLife(),
                "amortizing WAL " + amortizing.weightedAverageLife()
                        + " must be below bullet WAL " + bullet.weightedAverageLife());
        assertEquals(bullet.cashFlows().get(bullet.cashFlows().size() - 1).periodsFromSettle() / 4.0,
                bullet.weightedAverageLife(), 1e-12,
                "a bullet bond's WAL is its time to maturity");
        assertTrue(amortizing.modifiedDuration() < bullet.modifiedDuration(),
                "earlier principal must shorten duration too");
    }

    @Test
    @DisplayName("INVARIANT: the price identity and price/yield round trip survive both features")
    void identitiesSurviveStepUpAndAmortization() {
        TermSheet ts = axisBank();
        PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, 0.0885);

        r.assertPriceIdentity(BondPricer.ROUND_TRIP_TOLERANCE);
        assertEquals(0.0885, BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, r.cleanPrice()), 1e-10);
        assertTrue(BondPricer.cleanPriceFromYield(ts, SETTLEMENT, 0.0905) < r.cleanPrice(),
                "price must still be strictly decreasing in yield");
    }

    @Test
    @DisplayName("an amortization date that misses the coupon schedule is refused")
    void offScheduleAmortizationDateIsRefused() {
        TermSheet ts = axisBank().withAmortization(AmortizationSchedule.tranches(List.of(
                new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 15), 0.50),
                new AmortizationSchedule.Tranche(MATURITY, 0.50))));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BondPricer.priceFromYield(ts, SETTLEMENT, 0.0885));
        assertTrue(e.getMessage().contains("2028-01-15"), e.getMessage());
    }
}
