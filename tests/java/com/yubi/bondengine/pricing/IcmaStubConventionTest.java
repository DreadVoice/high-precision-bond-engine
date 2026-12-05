package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.schedule.AccrualPeriod;
import com.yubi.bondengine.schedule.ScheduleGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
/**
 * ICMA Rule 251 odd periods, pinned against coupon amounts that debt
 * management offices published themselves.
 *
 * <p>This file exists because of a specific failure of method. The engine's
 * invariant suite is self-consistency throughout: par at coupon equals
 * yield, dirty equals clean plus accrued, monotonicity in yield, the
 * price/yield round trip, batch equals reference, parallel equals serial, the
 * golden hash. Every one of those held while ACT/ACT ISMA measured a stub
 * against itself and so paid a full regular coupon on a 77-day final period.
 * A wrong stub coupon is perfectly self-consistent, and the stress portfolio
 * exercised the code path without ever asserting the amount, so more of the
 * same coverage could not have found it either.
 *
 * <p>The lesson is that self-consistency invariants have to be paired with a
 * small number of externally anchored fixtures, and that the anchors have to
 * come from outside the conventions already covered. The engine's other
 * external corpus is US Treasuries and Treasury auctions, which are
 * semi-annual and never exercise a quasi-coupon period, which is exactly why
 * the defect survived a cross-check against 59 real instruments.
 *
 * <p>Spain's Tesoro publishes the gross stub coupon for a newly issued
 * Obligacion directly, so the headline vector needs no derivation at all:
 * ES0000012S22, 3.40% maturing 31 October 2036, issued 3 June 2026 with its
 * first coupon on 31 October 2026, has a published first coupon of
 * 1.397260% of face. The same instrument also happens to price correctly
 * under ACT/365F, which localises the defect to the denominator rather than
 * to the proration.
 *
 * <p>End-of-month bonds get their own vector on each stub side. Extending the
 * notional periods has to roll exactly as the real coupon dates were rolled,
 * and 166 of the 1248 stress-portfolio instruments combine an end-of-month
 * roll with a stub date while asserting only self-consistency properties, so
 * nothing in the generated corpus could ever have caught the difference. The
 * expected figures are hand-derived from the contractual dates rather than
 * published, which is the honest description of them.
 *
 * <p>Three of the vectors below exist because a fix for this convention was
 * itself wrong twice. Notional periods must be extended from the regular
 * boundary rather than from the notional bound beside it, since month-end
 * clamping does not compose; a period that accrues zero days under a
 * 30/360-family convention is legal rather than an internal error; and a
 * first_coupon_date that merely restates the natural date must not mark a
 * stub, which had been breaking the exact-par invariant under the two
 * conventions whose regular periods are not one over the frequency. Each was
 * found by varying a dimension the published vectors hold fixed.
 *
 * <p>Two further vectors cover a first_coupon_date that is not on the chain
 * the backward roll produces. That inserts a second odd period, and because
 * only the period at index zero used to be eligible to be a stub, the second
 * one paid a full coupon over as little as ten days. The companion vector
 * pins the opposite error: a clamped first_coupon_date that is on the chain
 * must stay regular, which fails if the issue date is compared against one
 * step back from first_coupon_date rather than against the regular boundary.
 * Both are asserted under several day counts, because the conventions whose
 * regular periods really are one over the frequency hide the difference
 * completely.
 *
 * <p>One published number is deliberately not asserted. The BOE's clean
 * price of 100.146 is not reproducible to its printed precision from its own
 * published yield of 3.383%: pure Rule 251 gives 100.1571, a residual of
 * 0.011 that three decimals of yield cannot account for. An independent
 * reviewer's pricer, written from the regulation without reference to this
 * repository, produced the same 100.1571, so the residual belongs to the
 * Tesoro's price/yield reporting rather than to either implementation. The
 * pre-fix engine happened to land on 100.146 because its stub coupon was too
 * large and its discount exponent too long, and the two errors cancelled in
 * the clean price. That is precisely why the settlement amount is the anchor
 * here: the cancellation does not survive into the cash, where the defect
 * was out by 0.263 per 100 against a tolerance of 0.01.
 *
 * <p>The German vector covers the other half of Rule 251, a long first
 * period that spans more than one quasi-coupon period and therefore has to
 * be decomposed across them. It is checked under five day counts rather than
 * one, because only the period-relative convention is decomposed and the
 * others take a single-interval path where it is possible to clamp the
 * accrual start forward onto the notional start and lose the days in
 * between. DE000BU2Z072 accrues from 10 July 2026 to a
 * first coupon on 15 August 2027, a 401-day period at annual frequency, and
 * the Bundesbank's published dirty and clean prices for 1 October 2026 imply
 * accrued interest of 0.715 per 100.
 */
class IcmaStubConventionTest {

    @Test
    @DisplayName("a first_coupon_date off the backward chain leaves two odd periods, not one")
    void aFirstCouponDateOffTheChainMakesTheSecondPeriodOddToo() {
        TermSheet offChain = new TermSheet("OFFCHAIN", LocalDate.of(2026, 9, 15),
                LocalDate.of(2031, 6, 15), 0.04, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/365F"), 100.0, LocalDate.of(2027, 3, 15), null,
                BusinessDayConvention.NONE, false);

        List<CashFlow> flows = CashFlowBuilder.build(offChain, LocalDate.of(2026, 9, 15)).flows();

        assertEquals(2.0, flows.get(0).couponAmount(), 1e-12,
                "15 September 2026 is exactly one rolled period before the stated first coupon, "
                        + "so that period is regular even though it is not on the chain");
        assertEquals(1.0, flows.get(0).periodsFromSettle(), 1e-12);
        assertEquals(0.04 * 92.0 / 365.0 * 100.0, flows.get(1).couponAmount(), 1e-10,
                "15 March to 15 June 2027 is 92 days, not half a year. The backward roll from "
                        + "maturity reaches 15 December and 15 June, so a stated first coupon of "
                        + "15 March inserts a second odd period. Only index zero used to be "
                        + "eligible to be a stub, so this one paid a full semi-annual coupon");
        assertTrue(flows.get(1).periodsFromSettle() < 2.0,
                "a period shorter than one notional period must advance the discount exponent by "
                        + "less than one, not by a whole period");
        assertEquals(19.008219178082, flows.stream().mapToDouble(CashFlow::couponAmount).sum(),
                1e-9, "ACT/365F over the instrument's actual life, not a period more");
    }

    @ParameterizedTest(name = "par stays exact under {0} when a clamped first_coupon_date is on the chain")
    @CsvSource({"ACT/ACT", "ACT/365F", "ACT/360", "30/360", "30E/360"})
    @DisplayName("a clamped first_coupon_date on the chain does not make a stub")
    void aClampedFirstCouponDateOnTheChainIsStillRegular(String dayCount) {
        TermSheet clamped = new TermSheet("CLAMP", LocalDate.of(2021, 8, 31),
                LocalDate.of(2031, 8, 31), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of(dayCount), 100.0, LocalDate.of(2022, 2, 28), null,
                BusinessDayConvention.NONE, false);

        PricingResult priced = BondPricer.priceFromYield(clamped, LocalDate.of(2021, 8, 31), 0.05);
        List<CashFlow> flows = CashFlowBuilder.build(clamped, LocalDate.of(2021, 8, 31)).flows();

        assertEquals(100.0, priced.cleanPrice(), 1e-10,
                dayCount + ": 28 February 2022 is the date the roll from 31 August 2031 produces, "
                        + "and 31 August 2021 is the chain date before it, so the first period is "
                        + "regular and par must stay exact. Comparing the issue date against one "
                        + "step back from first_coupon_date instead of against the regular "
                        + "boundary reaches 28 August, because month-end clamping does not "
                        + "compose, and marked a regular period as a stub");
        assertEquals(2.5, flows.get(0).couponAmount(), 1e-12, dayCount + ": a regular coupon");
        assertEquals(1.0, flows.get(0).periodsFromSettle(), 1e-12,
                dayCount + ": exponents must stay integers on a regular schedule");
    }

    private static final double PUBLISHED_COUPON_TOLERANCE = 1e-6;

    private static TermSheet frontStub(String id, LocalDate issue, LocalDate maturity,
                                       double couponPercent, Frequency frequency,
                                       String dayCount, LocalDate firstCoupon) {
        return new TermSheet(id, issue, maturity, couponPercent / 100.0, frequency,
                DayCount.of(dayCount), 100.0, firstCoupon, null, BusinessDayConvention.NONE, false);
    }

    private static TermSheet spanishObligacion(String dayCount) {
        return frontStub("ES0000012S22", LocalDate.of(2026, 6, 3), LocalDate.of(2036, 10, 31),
                3.40, Frequency.ANNUAL, dayCount, LocalDate.of(2026, 10, 31));
    }

    private static CashFlow firstFlow(TermSheet ts, LocalDate settlement) {
        return CashFlowBuilder.build(ts, settlement).flows().get(0);
    }

    @Test
    @DisplayName("Spain's published 1.397260% stub coupon is reproduced under ACT/ACT ISMA")
    void spanishStubCouponMatchesPublishedAmount() {
        CashFlow stub = firstFlow(spanishObligacion("ACT/ACT"), LocalDate.of(2026, 6, 23));

        assertEquals(LocalDate.of(2026, 6, 3), stub.accrualStart());
        assertEquals(LocalDate.of(2026, 10, 31), stub.accrualEnd());
        assertEquals(1.397260, stub.couponAmount(), PUBLISHED_COUPON_TOLERANCE,
                "the Tesoro publishes this stub coupon as 1.397260% of face");
    }

    @Test
    @DisplayName("the stub coupon is prorated, not a full regular coupon")
    void stubCouponIsNotAFullRegularCoupon() {
        CashFlow stub = firstFlow(spanishObligacion("ACT/ACT"), LocalDate.of(2026, 6, 23));

        assertNotEquals(3.40, stub.couponAmount(), 1e-9,
                "measuring a stub against itself makes ACT/ACT ISMA return exactly one over the "
                        + "frequency, which pays a full coupon on a 150-day period");
        assertTrue(stub.couponAmount() < 3.40,
                "a 150-day period inside a 365-day quasi-coupon period must pay less than a year");
    }

    @Test
    @DisplayName("the defect was the denominator alone: ACT/365F already agreed")
    void actualThreeSixtyFiveAgreesWithTheIcmaAmount() {
        double icma = firstFlow(spanishObligacion("ACT/ACT"), LocalDate.of(2026, 6, 23)).couponAmount();
        double act365 = firstFlow(spanishObligacion("ACT/365F"), LocalDate.of(2026, 6, 23)).couponAmount();

        assertEquals(act365, icma, PUBLISHED_COUPON_TOLERANCE,
                "a 150-day stub inside a 365-day quasi-coupon period is 150/365 under both, so the "
                        + "two conventions coincide here and only the ISMA denominator was ever wrong");
    }

    @Test
    @DisplayName("the stub discount exponent is measured in quasi-coupon periods")
    void stubExponentIsMeasuredAgainstTheQuasiCouponPeriod() {
        CashFlow stub = firstFlow(spanishObligacion("ACT/ACT"), LocalDate.of(2026, 6, 23));

        assertEquals(130.0 / 365.0, stub.periodsFromSettle(), 1e-9,
                "130 of the quasi-coupon period's 365 days remain after settlement, so the first "
                        + "payment sits 0.3562 periods away and not the 0.8667 the stub's own length "
                        + "would imply");
    }

    @Test
    @DisplayName("Spain's published settlement amount is reproduced from its yield")
    void spanishAuctionSettlementAmountIsReproducedFromThePublishedYield() {
        PricingResult priced = BondPricer.priceFromYield(
                spanishObligacion("ACT/ACT"), LocalDate.of(2026, 6, 23), 0.03383);

        assertEquals(0.19, priced.accruedInterest(), 5e-3,
                "the BOE publishes cupon corrido to two decimals");
        assertEquals(100.336, priced.dirtyPrice(), 1e-2,
                "the BOE's precio de adjudicacion; the pre-fix engine returned 100.599, out by "
                        + "0.263 per 100, which is 2,633 on a million of nominal");
    }

    @Test
    @DisplayName("a long first period is decomposed across quasi-coupon periods")
    void longFirstPeriodIsDecomposedAcrossQuasiCouponPeriods() {
        TermSheet bund = frontStub("DE000BU2Z072", LocalDate.of(2026, 7, 10),
                LocalDate.of(2036, 8, 15), 3.00, Frequency.ANNUAL, "ACT/ACT",
                LocalDate.of(2027, 8, 15));

        CashFlow stub = firstFlow(bund, LocalDate.of(2026, 10, 5));
        PricingResult priced = BondPricer.priceFromYield(bund, LocalDate.of(2026, 10, 5), 0.036);

        assertEquals(3.00 * (36.0 / 365.0 + 1.0), stub.couponAmount(), PUBLISHED_COUPON_TOLERANCE,
                "a 401-day period is one whole quasi-coupon period plus 36 days of the one before");
        assertEquals(0.715, priced.accruedInterest(), 5e-4,
                "the Bundesbank's published dirty less clean price implies 0.715 per 100");
        assertTrue(stub.couponAmount() > 3.00,
                "a long first period pays more than a regular coupon, not the same one");
    }

    @ParameterizedTest(name = "a long first period under {0} accrues from the period start")
    @CsvSource({
            "ACT/ACT,3.2958904109589",
            "ACT/365F,3.2958904109589",
            "ACT/360,3.3416666666667",
            "30E/360,3.2916666666667",
            "30/360,3.2916666666667"
    })
    @DisplayName("a long first period never loses the days before its notional period")
    void longFirstPeriodAccruesFromThePeriodStartUnderEveryConvention(String dayCount,
                                                                      double expected) {
        TermSheet bund = frontStub("LONG-" + dayCount, LocalDate.of(2026, 7, 10),
                LocalDate.of(2036, 8, 15), 3.00, Frequency.ANNUAL, dayCount,
                LocalDate.of(2027, 8, 15));

        CashFlow stub = firstFlow(bund, LocalDate.of(2026, 10, 5));

        assertEquals(LocalDate.of(2026, 7, 10), stub.accrualStart());
        assertEquals(expected, stub.couponAmount(), PUBLISHED_COUPON_TOLERANCE,
                dayCount + ": a 401-day first period begins 36 days before its notional period, "
                        + "and measuring it against the notional bounds as one interval would "
                        + "clamp the start forward and pay a regular coupon instead");
        assertTrue(stub.couponAmount() > 3.00,
                dayCount + ": a 401-day period must pay more than a 365-day one");
    }

    @Test
    @DisplayName("a back stub pays a prorated final coupon")
    void backStubPaysAProratedFinalCoupon() {
        TermSheet ts = new TermSheet("STUB-BACK", LocalDate.of(2024, 8, 20),
                LocalDate.of(2032, 11, 5), 0.0825, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 1000.0, null, LocalDate.of(2032, 8, 20),
                BusinessDayConvention.NONE, false);

        List<CashFlow> flows = CashFlowBuilder.build(ts, LocalDate.of(2026, 6, 15)).flows();
        CashFlow last = flows.get(flows.size() - 1);
        CashFlow previous = flows.get(flows.size() - 2);

        assertEquals(1000.0 * 0.0825 * (77.0 / (184.0 * 2.0)), last.couponAmount(), 1e-6,
                "77 days inside a 184-day quasi-coupon period, not a full 41.25");
        assertEquals(77.0 / 184.0, last.periodsFromSettle() - previous.periodsFromSettle(), 1e-9,
                "the final payment sits 0.418 periods after its predecessor, not a full period");
    }

    @Test
    @DisplayName("notional periods are extended from the regular boundary, not the previous bound")
    void notionalExtensionDoesNotRatchetOffTheRollDay() {
        TermSheet front = new TermSheet("RATCHET-FRONT", LocalDate.of(2024, 5, 20),
                LocalDate.of(2028, 3, 31), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 100.0, LocalDate.of(2025, 3, 31), null,
                BusinessDayConvention.NONE, false);

        CashFlow stub = firstFlow(front, LocalDate.of(2024, 11, 15));

        assertEquals(5.0 * (133.0 / 366.0 + 0.5), stub.couponAmount(), PUBLISHED_COUPON_TOLERANCE,
                "the notional period before 30 September 2024 is 31 March 2024, one roll from the "
                        + "31 March boundary. Stepping back six months from the notional bound "
                        + "instead reaches 30 March, because month-end clamping does not compose, "
                        + "and a 183-day period becomes 184");
    }

    @Test
    @DisplayName("a back stub spanning whole notional periods is bit-exact")
    void backStubSpanningWholeNotionalPeriodsIsBitExact() {
        TermSheet back = new TermSheet("RATCHET-BACK", LocalDate.of(2024, 5, 20),
                LocalDate.of(2028, 3, 31), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 100.0, null, LocalDate.of(2026, 3, 31),
                BusinessDayConvention.NONE, false);

        List<CashFlow> flows = CashFlowBuilder.build(back, LocalDate.of(2024, 11, 15)).flows();
        CashFlow last = flows.get(flows.size() - 1);

        assertEquals(10.0, last.couponAmount(),
                "31 March 2026 to 31 March 2028 is exactly four semi-annual notional periods, so "
                        + "the coupon is exactly two years of interest and the assertion is an "
                        + "equality. A roll day degrading to the 30th makes none of the four "
                        + "fractions exactly one half and the total stops being bit-exact");
    }

    @Test
    @DisplayName("a period that accrues nothing under its own convention is not an error")
    void aZeroLengthPeriodYieldsAZeroCouponRatherThanThrowing() {
        TermSheet monthly = new TermSheet("DEGENERATE", LocalDate.of(2026, 1, 30),
                LocalDate.of(2031, 1, 30), 0.05, Frequency.MONTHLY,
                DayCount.of("30E/360"), 100.0, null, null,
                BusinessDayConvention.NONE, true);

        List<CashFlow> flows = CashFlowBuilder.build(monthly, LocalDate.of(2026, 1, 30)).flows();

        assertEquals(0.0, flows.get(0).couponAmount(),
                "30E/360 assigns zero days to 30 January through 31 January, so the first period "
                        + "of an end-of-month monthly bond issued on the 30th pays nothing. That "
                        + "is the convention, not a malformed term sheet");
        assertEquals(0.0, flows.get(0).periodsFromSettle());
        assertEquals(1.0, flows.get(1).periodsFromSettle(),
                "the following period is still a whole one, so exponents stay strictly increasing");
    }

    @ParameterizedTest(name = "par stays exact under {0} when first_coupon_date is redundant")
    @CsvSource({"ACT/ACT", "ACT/365F", "ACT/360", "30/360", "30/360US", "30E/360"})
    @DisplayName("a first_coupon_date that restates the natural date does not make a stub")
    void redundantFirstCouponDateDoesNotBreakPar(String dayCount) {
        TermSheet stated = new TermSheet("STATED", LocalDate.of(2024, 1, 15),
                LocalDate.of(2029, 1, 15), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of(dayCount), 100.0, LocalDate.of(2024, 7, 15), null,
                BusinessDayConvention.NONE, false);

        PricingResult priced = BondPricer.priceFromYield(stated, LocalDate.of(2024, 1, 15), 0.05);
        List<CashFlow> flows = CashFlowBuilder.build(stated, LocalDate.of(2024, 1, 15)).flows();

        assertEquals(100.0, priced.cleanPrice(), 1e-10,
                dayCount + ": 15 July 2024 is the date the backward roll produces anyway, so the "
                        + "first period is regular and par must stay exact. Treating the column's "
                        + "presence as proof of irregularity paid a measured year fraction instead "
                        + "of one over the frequency");
        assertEquals(2.5, flows.get(0).couponAmount(), 1e-12, dayCount + ": a regular coupon");
        assertEquals(1.0, flows.get(0).periodsFromSettle(), 1e-12,
                dayCount + ": exponents must stay integers on a regular schedule");
    }

    @Test
    @DisplayName("month-end rolls are re-derived from the anchor rather than ratcheting")
    void monthEndRollsDoNotRatchetBackward() {
        TermSheet ts = TermSheet.regular("AUG31", LocalDate.of(2022, 8, 31),
                LocalDate.of(2032, 8, 31), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 100.0);

        List<AccrualPeriod> periods = ScheduleGenerator.generate(ts);
        List<LocalDate> ends = periods.stream().map(AccrualPeriod::end).toList();

        assertEquals(LocalDate.of(2032, 8, 31), ends.get(ends.size() - 1));
        for (LocalDate end : ends) {
            int day = end.getDayOfMonth();
            int expected = end.getMonthValue() == 2 ? end.lengthOfMonth() : 31;
            assertEquals(expected, day, "coupon date " + end + " has drifted off the 31st roll "
                    + "day; rolling from the previous cursor degrades 31 August to 28 August at "
                    + "the first February and never recovers, paying every later coupon early");
        }
        assertTrue(ends.contains(LocalDate.of(2027, 8, 31)));
        assertTrue(ends.contains(LocalDate.of(2028, 2, 29)));
    }

    @ParameterizedTest(name = "{0} on an end-of-month bond accrues {2}")
    @CsvSource({
            "EOM-FRONT,FRONT,3.1181318681318",
            "EOM-BACK,BACK,6.8922651933702"
    })
    @DisplayName("notional periods on an end-of-month bond roll to month ends too")
    void endOfMonthStubsAreMeasuredAgainstRolledNotionalPeriods(String id, String side,
                                                                double expected) {
        boolean front = "FRONT".equals(side);
        TermSheet ts = new TermSheet(id,
                front ? LocalDate.of(2024, 1, 15) : LocalDate.of(2024, 2, 29),
                front ? LocalDate.of(2028, 2, 29) : LocalDate.of(2027, 1, 15),
                0.05, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 100.0,
                front ? LocalDate.of(2024, 8, 31) : null,
                front ? null : LocalDate.of(2025, 8, 31),
                BusinessDayConvention.NONE, true);

        List<CashFlow> flows = CashFlowBuilder.build(ts, LocalDate.of(2024, 5, 15)).flows();
        CashFlow stub = front ? flows.get(0) : flows.get(flows.size() - 1);

        assertEquals(expected, stub.couponAmount(), PUBLISHED_COUPON_TOLERANCE,
                id + ": a bare minusMonths clamps 29 February back to 29 August where the "
                        + "contractual roll gives 31 August, making the notional period 184 days "
                        + "instead of 182 and the stub coupon wrong in the third decimal");
    }
}
