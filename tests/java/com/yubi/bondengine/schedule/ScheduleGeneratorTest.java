package com.yubi.bondengine.schedule;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Schedule generation, including the irregular cases that out-of-sample data
 * is most likely to contain: explicit and implicit front stubs, back stubs,
 * and end-of-month rolls through February in leap and non-leap years.
 */
class ScheduleGeneratorTest {

    private static TermSheet semiAnnual(LocalDate issue, LocalDate maturity) {
        return TermSheet.regular("T", issue, maturity, 0.08, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 1000.0);
    }

    @Test
    @DisplayName("a regular 5-year semi-annual bond has exactly 10 periods and no stubs")
    void regularSchedule() {
        List<AccrualPeriod> periods = ScheduleGenerator.generate(
                semiAnnual(LocalDate.of(2024, 6, 15), LocalDate.of(2029, 6, 15)));

        assertEquals(10, periods.size());
        assertEquals(LocalDate.of(2024, 6, 15), periods.get(0).start());
        assertEquals(LocalDate.of(2029, 6, 15), periods.get(9).end());
        assertTrue(periods.get(9).isFinal());
        for (AccrualPeriod p : periods) {
            assertFalse(p.isStub(), "no period of a regular bond should be a stub: " + p.start());
        }
    }

    @Test
    @DisplayName("periods are contiguous: each period starts where the previous ended")
    void periodsAreContiguous() {
        List<AccrualPeriod> periods = ScheduleGenerator.generate(
                semiAnnual(LocalDate.of(2024, 6, 15), LocalDate.of(2029, 6, 15)));
        for (int i = 1; i < periods.size(); i++) {
            assertEquals(periods.get(i - 1).end(), periods.get(i).start(),
                    "gap or overlap between periods " + (i - 1) + " and " + i);
        }
    }

    @Test
    @DisplayName("exactly one period is final")
    void exactlyOneFinalPeriod() {
        List<AccrualPeriod> periods = ScheduleGenerator.generate(
                semiAnnual(LocalDate.of(2024, 6, 15), LocalDate.of(2029, 6, 15)));
        assertEquals(1, periods.stream().filter(AccrualPeriod::isFinal).count());
    }

    @Test
    @DisplayName("a zero-coupon bond has a single period from issue to maturity")
    void zeroCouponSchedule() {
        TermSheet ts = TermSheet.zeroCoupon("Z", LocalDate.of(2025, 2, 20),
                LocalDate.of(2027, 2, 20), DayCount.of("ACT/365F"), 100.0);
        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);

        assertEquals(1, periods.size());
        assertEquals(LocalDate.of(2025, 2, 20), periods.get(0).start());
        assertEquals(LocalDate.of(2027, 2, 20), periods.get(0).end());
        assertTrue(periods.get(0).isFinal());
    }

    @Test
    @DisplayName("an explicit first coupon date produces a front stub")
    void explicitFrontStub() {
        TermSheet ts = new TermSheet("FS", LocalDate.of(2025, 4, 10), LocalDate.of(2030, 9, 15),
                0.075, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0,
                LocalDate.of(2025, 9, 15), null, BusinessDayConvention.NONE, false);

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);

        assertEquals(11, periods.size());
        assertEquals(LocalDate.of(2025, 4, 10), periods.get(0).start());
        assertEquals(LocalDate.of(2025, 9, 15), periods.get(0).end());
        assertTrue(periods.get(0).isStub(), "first period must be flagged as a stub");
        assertFalse(periods.get(1).isStub());
        assertFalse(periods.get(10).isStub());
    }

    @Test
    @DisplayName("an issue date off the regular roll produces an implicit front stub")
    void implicitFrontStub() {

        List<AccrualPeriod> periods = ScheduleGenerator.generate(
                semiAnnual(LocalDate.of(2024, 7, 1), LocalDate.of(2029, 6, 15)));

        assertEquals(LocalDate.of(2024, 7, 1), periods.get(0).start());
        assertEquals(LocalDate.of(2024, 12, 15), periods.get(0).end());
        assertTrue(periods.get(0).isStub(), "short first period must be flagged as a stub");
    }

    @Test
    @DisplayName("an explicit penultimate coupon date produces a back stub")
    void explicitBackStub() {
        TermSheet ts = new TermSheet("BS", LocalDate.of(2024, 8, 20), LocalDate.of(2032, 11, 5),
                0.0825, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0,
                null, LocalDate.of(2032, 8, 20), BusinessDayConvention.NONE, false);

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);

        assertEquals(17, periods.size());
        AccrualPeriod last = periods.get(16);
        assertEquals(LocalDate.of(2032, 8, 20), last.start());
        assertEquals(LocalDate.of(2032, 11, 5), last.end());
        assertTrue(last.isStub(), "final short period must be flagged as a stub");
        assertTrue(last.isFinal());
    }

    @Test
    @DisplayName("end-of-month rolls every date to its month end, including February")
    void endOfMonthRoll() {
        TermSheet ts = new TermSheet("EOM", LocalDate.of(2025, 8, 31), LocalDate.of(2026, 8, 31),
                0.07, Frequency.QUARTERLY, DayCount.of("30E/360"), 1000.0,
                null, null, BusinessDayConvention.NONE, true);

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);

        assertEquals(4, periods.size());
        assertEquals(LocalDate.of(2025, 11, 30), periods.get(0).end());

        assertEquals(LocalDate.of(2026, 2, 28), periods.get(1).end());
        assertEquals(LocalDate.of(2026, 5, 31), periods.get(2).end());
        assertEquals(LocalDate.of(2026, 8, 31), periods.get(3).end());
    }

    @Test
    @DisplayName("a leap-year February end-of-month roll lands on the 29th")
    void endOfMonthLeapYear() {
        TermSheet ts = new TermSheet("EOML", LocalDate.of(2023, 11, 30), LocalDate.of(2024, 5, 31),
                0.07, Frequency.QUARTERLY, DayCount.of("30E/360"), 1000.0,
                null, null, BusinessDayConvention.NONE, true);

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);
        assertEquals(2, periods.size());
        assertEquals(LocalDate.of(2024, 2, 29), periods.get(0).end());
    }

    @Test
    @DisplayName("business day adjustment moves the payment date but never the accrual window")
    void adjustmentMovesPaymentNotAccrual() {

        TermSheet ts = new TermSheet("ADJ", LocalDate.of(2025, 11, 30), LocalDate.of(2026, 5, 31),
                0.07, Frequency.SEMI_ANNUAL, DayCount.of("30E/360"), 1000.0,
                null, null, BusinessDayConvention.FOLLOWING, false);

        AccrualPeriod only = ScheduleGenerator.generate(ts).get(0);

        assertEquals(LocalDate.of(2026, 5, 31), only.end(), "accrual end must stay unadjusted");
        assertEquals(LocalDate.of(2026, 6, 1), only.paymentDate(), "payment must roll to Monday");
    }

    @Test
    @DisplayName("monthly coupons over 30 years generate 360 periods")
    void longMonthlySchedule() {
        TermSheet ts = TermSheet.regular("M30", LocalDate.of(2000, 1, 15), LocalDate.of(2030, 1, 15),
                0.06, Frequency.MONTHLY, DayCount.of("ACT/ACT"), 1000.0);
        assertEquals(360, ScheduleGenerator.generate(ts).size());
    }
}
