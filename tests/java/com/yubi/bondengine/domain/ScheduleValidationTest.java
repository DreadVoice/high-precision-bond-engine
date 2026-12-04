package com.yubi.bondengine.domain;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The validation boundary around coupon and amortization schedules.
 *
 * <p>Every case here is a file a counterparty could plausibly send: a
 * step-up schedule with a gap in the middle, one that stops short of
 * maturity, repayment fractions that sum to 99 percent because someone
 * rounded. Each is arithmetically harmless and silently wrong, which is the
 * dangerous combination, so each is asserted to fail at construction with
 * the offending value named rather than to price.
 */
class ScheduleValidationTest {

    private static final LocalDate ISSUE = LocalDate.of(2024, 1, 10);
    private static final LocalDate MATURITY = LocalDate.of(2029, 1, 10);

    private static TermSheet with(CouponSchedule coupons, AmortizationSchedule amortization) {
        return new TermSheet("TEST", ISSUE, MATURITY, coupons, Frequency.QUARTERLY,
                DayCount.of("ACT/ACT"), 1_000_000.0, null, null,
                BusinessDayConvention.NONE, false, amortization);
    }

    @Test
    @DisplayName("a gap between coupon steps is refused")
    void nonContiguousStepsAreRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> CouponSchedule.stepUp(List.of(
                        new CouponSchedule.Step(ISSUE, LocalDate.of(2027, 1, 10), 0.08),
                        new CouponSchedule.Step(LocalDate.of(2027, 4, 10), MATURITY, 0.09))));
        assertTrue(e.getMessage().contains("contiguous"), e.getMessage());
    }

    @Test
    @DisplayName("a coupon schedule that stops short of maturity is refused")
    void shortCouponScheduleIsRefused() {
        CouponSchedule short1 = CouponSchedule.stepUp(List.of(
                new CouponSchedule.Step(ISSUE, LocalDate.of(2028, 1, 10), 0.08)));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> with(short1, AmortizationSchedule.none()));
        assertTrue(e.getMessage().contains("matures"), e.getMessage());
    }

    @Test
    @DisplayName("a coupon schedule that starts after issue is refused")
    void lateStartingCouponScheduleIsRefused() {
        CouponSchedule late = CouponSchedule.stepUp(List.of(
                new CouponSchedule.Step(LocalDate.of(2024, 4, 10), MATURITY, 0.08)));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> with(late, AmortizationSchedule.none()));
        assertTrue(e.getMessage().contains("issued"), e.getMessage());
    }

    @Test
    @DisplayName("amortization fractions that do not sum to one are refused")
    void incompleteAmortizationIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AmortizationSchedule.tranches(List.of(
                        new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 10), 0.49),
                        new AmortizationSchedule.Tranche(MATURITY, 0.50))));
        assertTrue(e.getMessage().contains("sum to exactly 1"), e.getMessage());
    }

    @Test
    @DisplayName("an amortization schedule whose last tranche is not at maturity is refused")
    void amortizationMustFinishAtMaturity() {
        AmortizationSchedule early = AmortizationSchedule.tranches(List.of(
                new AmortizationSchedule.Tranche(LocalDate.of(2027, 1, 10), 0.50),
                new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 10), 0.50)));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> with(CouponSchedule.fixed(0.08), early));
        assertTrue(e.getMessage().contains("final amortization tranche"), e.getMessage());
    }

    @Test
    @DisplayName("repeated and out-of-order amortization dates are refused")
    void duplicateAmortizationDatesAreRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> AmortizationSchedule.tranches(List.of(
                        new AmortizationSchedule.Tranche(MATURITY, 0.50),
                        new AmortizationSchedule.Tranche(MATURITY, 0.50))));
        assertTrue(e.getMessage().contains("strictly increase"), e.getMessage());
    }

    @Test
    @DisplayName("a zero or negative repayment fraction is refused")
    void nonPositiveFractionIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new AmortizationSchedule.Tranche(MATURITY, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new AmortizationSchedule.Tranche(MATURITY, -0.5));
        assertThrows(IllegalArgumentException.class,
                () -> new AmortizationSchedule.Tranche(MATURITY, 1.5));
    }

    @Test
    @DisplayName("a zero-coupon instrument cannot carry an amortization schedule")
    void zeroCouponCannotAmortize() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TermSheet("ZERO-AMORT", ISSUE, MATURITY, CouponSchedule.fixed(0.0),
                        Frequency.ZERO, DayCount.of("ACT/365F"), 1000.0, null, null,
                        BusinessDayConvention.NONE, false,
                        AmortizationSchedule.tranches(List.of(
                                new AmortizationSchedule.Tranche(MATURITY, 1.0)))));
        assertTrue(e.getMessage().contains("zero-coupon"), e.getMessage());
    }

    @Test
    @DisplayName("outstanding fraction steps down on each repayment date and never before")
    void outstandingFractionStepsDownOnRepaymentDates() {
        AmortizationSchedule schedule = AmortizationSchedule.tranches(List.of(
                new AmortizationSchedule.Tranche(LocalDate.of(2028, 1, 10), 0.50),
                new AmortizationSchedule.Tranche(MATURITY, 0.50)));

        assertEquals(1.0, schedule.outstandingFractionAt(LocalDate.of(2028, 1, 9)), 0.0);
        assertEquals(0.5, schedule.outstandingFractionAt(LocalDate.of(2028, 1, 10)), 0.0);
        assertEquals(0.5, schedule.outstandingFractionAt(LocalDate.of(2028, 12, 31)), 0.0);
        assertEquals(0.0, schedule.outstandingFractionAt(MATURITY), 0.0);
        assertEquals(1.0, AmortizationSchedule.none().outstandingFractionAt(MATURITY), 0.0);
    }

    @Test
    @DisplayName("the step-up rate lookup is right-open on each step")
    void rateLookupIsRightOpen() {
        CouponSchedule schedule = CouponSchedule.stepUp(List.of(
                new CouponSchedule.Step(ISSUE, LocalDate.of(2027, 1, 10), 0.0810),
                new CouponSchedule.Step(LocalDate.of(2027, 1, 10), MATURITY, 0.0865)));

        assertEquals(0.0810, schedule.rateFor(ISSUE), 0.0);
        assertEquals(0.0810, schedule.rateFor(LocalDate.of(2027, 1, 9)), 0.0);
        assertEquals(0.0865, schedule.rateFor(LocalDate.of(2027, 1, 10)), 0.0);
        assertEquals(0.0865, schedule.rateFor(MATURITY), 0.0);
        assertEquals(0.0810, schedule.initialRate(), 0.0);
        assertTrue(schedule.isStepUp());
        assertTrue(!CouponSchedule.fixed(0.08).isStepUp());
    }
}
