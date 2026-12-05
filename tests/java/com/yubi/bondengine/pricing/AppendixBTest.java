package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The US Treasury auction convention, 31 CFR Part 356 Appendix B, pinned
 * against prices Treasury itself published.
 *
 * <p>Appendix B discounts the fractional first period with simple interest
 * and compounds only whole periods. The textbook form compounds the fraction
 * too. The two agree exactly on a coupon date, which is why a par-value
 * check cannot see the difference and why this engine priced mid-period
 * auction settlements wrongly until the convention was made explicit.
 *
 * <p>The ten vectors below are real auction results from TreasuryDirect:
 * CUSIP, dated date, maturity, coupon, the auction high yield and the high
 * price Treasury awarded at it. Reproducing a published price from a
 * published yield is the strongest form of test available here, because
 * neither number came from this repository.
 *
 * <p>Appendix B is written for a settlement inside the coupon period, so
 * every published vector here has a fractional first period shorter than one
 * period. A long odd period puts the first flow more than one period away,
 * and the adjustment then has to compound the whole periods and give simple
 * interest to the remainder only. Passing the whole exponent to the
 * adjustment applied simple interest across more than a year, which made the
 * correction larger than one and priced simple interest above compounded,
 * the opposite of the direction this convention is documented to take. The
 * ten published prices could not see it, because none of them has a first
 * period longer than one period.
 *
 * <p>Everything else in this file exists because a second convention is a
 * second chance to be subtly wrong: the analytic first and second
 * derivatives of the simple-interest price function are cross-validated
 * against finite differences exactly as the compounded ones are, the two
 * conventions are asserted to coincide on a coupon date, and the price
 * identity and the price/yield round trip are re-checked under the new path
 * rather than assumed to carry over.
 */
class AppendixBTest {

    @Test
    @DisplayName("a first period longer than one period compounds the whole ones and simple-discounts the rest")
    void anExponentAboveOneCompoundsWholePeriodsAndDiscountsOnlyTheFraction() {
        TermSheet textbook = new TermSheet("LONGSTUB", LocalDate.of(2026, 3, 15),
                LocalDate.of(2031, 6, 15), 0.05, Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 100.0, LocalDate.of(2027, 6, 15), null,
                BusinessDayConvention.NONE, false);
        TermSheet longStub = textbook.withStubDiscounting(StubDiscounting.SIMPLE);
        LocalDate settlement = LocalDate.of(2026, 7, 1);

        List<CashFlow> flows = CashFlowBuilder.build(longStub, settlement).flows();
        double i = 0.06 / 2.0;
        double expected = 0.0;
        for (CashFlow cf : flows) {
            double n = cf.periodsFromSettle();
            double whole = Math.floor(n);
            expected += cf.totalAmount() / (Math.pow(1.0 + i, whole) * (1.0 + i * (n - whole)));
        }

        double simple = BondPricer.priceFromYield(longStub, settlement, 0.06).dirtyPrice();
        double compounded = BondPricer.priceFromYield(textbook, settlement, 0.06).dirtyPrice();

        assertTrue(flows.get(0).periodsFromSettle() > 1.0,
                "the fixture has to put the first flow more than one period away, which is the "
                        + "case this test exists for");
        assertEquals(expected, simple, 1e-9,
                "Appendix B compounds whole periods and gives simple interest to the remaining "
                        + "fraction only. Feeding the whole exponent to (1+i)^w / (1 + i*w) "
                        + "applies simple interest across more than a year, which inflates the "
                        + "adjustment instead of discounting it");
        assertTrue(simple < compounded,
                "(1+i)^f <= 1 + i*f for f in (0,1), so Appendix B must discount the odd period "
                        + "harder than the textbook form however long the first period is. The "
                        + "unreduced exponent reversed that for w above 1, pricing simple "
                        + "interest above compounded by 0.27 per 100 and contradicting the "
                        + "direction this file and the benchmark both document");
    }

    private static final double PUBLISHED_PRICE_TOLERANCE = 1e-5;

    private static TermSheet treasury(String cusip, LocalDate dated, LocalDate maturity, double couponPercent) {
        return TermSheet.regular(cusip, dated, maturity, couponPercent / 100.0,
                        Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 100.0)
                .withStubDiscounting(StubDiscounting.SIMPLE);
    }

    @ParameterizedTest(name = "{0} settling {4} prices to {6}")
    @CsvSource({
            "912810UW6,2026-08-15,2056-08-15,5.125,2026-10-15,5.618,92.889131",
            "912810UW6,2026-08-15,2056-08-15,5.125,2026-09-15,5.308,97.262274",
            "912810UW6,2026-08-15,2056-08-15,5.125,2026-08-17,5.216,98.627017",
            "912810UV8,2026-05-15,2046-05-15,5.000,2026-07-24,5.163,97.977958",
            "912810UV8,2026-05-15,2046-05-15,5.000,2026-06-22,4.927,100.909218",
            "912810UV8,2026-05-15,2046-05-15,5.000,2026-06-01,5.122,98.481099",
            "912810UT3,2026-02-15,2046-02-15,4.625,2026-04-30,4.883,96.735962",
            "912810UT3,2026-02-15,2046-02-15,4.625,2026-03-31,4.817,97.551352",
            "912810UT3,2026-02-15,2046-02-15,4.625,2026-03-02,4.664,99.492967",
            "91282CQB0,2026-02-28,2028-02-29,3.375,2026-03-02,3.455,99.846770"
    })
    @DisplayName("published Treasury auction prices are reproduced from published yields")
    void publishedAuctionPricesReproduce(String cusip, LocalDate dated, LocalDate maturity,
                                         double couponPercent, LocalDate settlement,
                                         double yieldPercent, double publishedPrice) {
        TermSheet ts = treasury(cusip, dated, maturity, couponPercent);
        double clean = BondPricer.cleanPriceFromYield(ts, settlement, yieldPercent / 100.0);

        assertEquals(publishedPrice, clean, PUBLISHED_PRICE_TOLERANCE,
                cusip + " settling " + settlement + " does not reproduce the published auction price");
    }

    @ParameterizedTest(name = "{0} settling {4}")
    @CsvSource({
            "912810UW6,2026-08-15,2056-08-15,5.125,2026-10-15,5.618,92.889131",
            "912810UV8,2026-05-15,2046-05-15,5.000,2026-07-24,5.163,97.977958",
            "912810UT3,2026-02-15,2046-02-15,4.625,2026-04-30,4.883,96.735962"
    })
    @DisplayName("the compounded convention misprices the same auctions, so the fix is load-bearing")
    void compoundedConventionDisagreesMidPeriod(String cusip, LocalDate dated, LocalDate maturity,
                                                double couponPercent, LocalDate settlement,
                                                double yieldPercent, double publishedPrice) {
        TermSheet compounded = TermSheet.regular(cusip, dated, maturity, couponPercent / 100.0,
                Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 100.0);
        double clean = BondPricer.cleanPriceFromYield(compounded, settlement, yieldPercent / 100.0);

        assertTrue(Math.abs(clean - publishedPrice) > 1e-4,
                cusip + ": the compounded convention is expected to miss the published price "
                        + "by more than the printing floor, got " + clean);
    }

    @ParameterizedTest(name = "frequency {0}, yield {1}")
    @CsvSource({
            "SEMI_ANNUAL,0.02", "SEMI_ANNUAL,0.05", "SEMI_ANNUAL,0.12",
            "ANNUAL,0.04", "QUARTERLY,0.07", "MONTHLY,0.03"
    })
    @DisplayName("the two conventions coincide exactly when settlement falls on a coupon date")
    void conventionsCoincideOnCouponDate(String frequency, double yield) {
        LocalDate issue = LocalDate.of(2020, 1, 15);
        LocalDate maturity = LocalDate.of(2035, 1, 15);
        LocalDate couponDate = LocalDate.of(2025, 1, 15);
        TermSheet compounded = TermSheet.regular("C", issue, maturity, 0.0625,
                Frequency.of(frequency), DayCount.of("ACT/ACT"), 1000.0);
        TermSheet simple = compounded.withStubDiscounting(StubDiscounting.SIMPLE);

        assertEquals(BondPricer.dirtyPriceFromYield(compounded, couponDate, yield),
                BondPricer.dirtyPriceFromYield(simple, couponDate, yield), 0.0,
                "a full first period makes the simple and compounded stub factors identically one");
    }

    @ParameterizedTest(name = "settling {0} at yield {1}")
    @CsvSource({
            "2025-02-20,0.02", "2025-04-20,0.05", "2025-06-10,0.09",
            "2025-10-31,0.13", "2025-07-14,-0.005"
    })
    @DisplayName("modified duration under the simple convention matches a central finite difference")
    void modifiedDurationMatchesFiniteDifference(LocalDate settlement, double yield) {
        TermSheet ts = simpleBond();
        PricingResult r = BondPricer.priceFromYield(ts, settlement, yield);

        double h = 1e-6;
        double up = BondPricer.dirtyPriceFromYield(ts, settlement, yield + h);
        double down = BondPricer.dirtyPriceFromYield(ts, settlement, yield - h);
        double expected = -((up - down) / (2.0 * h)) / r.dirtyPrice();

        assertEquals(expected, r.modifiedDuration(), Math.abs(expected) * 1e-6,
                "analytic modified duration disagrees with the numerical derivative");
    }

    @ParameterizedTest(name = "settling {0} at yield {1}")
    @CsvSource({
            "2025-02-20,0.02", "2025-04-20,0.05", "2025-06-10,0.09",
            "2025-10-31,0.13", "2025-07-14,-0.005"
    })
    @DisplayName("convexity under the simple convention matches a central second difference")
    void convexityMatchesFiniteDifference(LocalDate settlement, double yield) {
        TermSheet ts = simpleBond();
        PricingResult r = BondPricer.priceFromYield(ts, settlement, yield);

        double h = 1e-5;
        double up = BondPricer.dirtyPriceFromYield(ts, settlement, yield + h);
        double mid = BondPricer.dirtyPriceFromYield(ts, settlement, yield);
        double down = BondPricer.dirtyPriceFromYield(ts, settlement, yield - h);
        double expected = ((up - 2.0 * mid + down) / (h * h)) / r.dirtyPrice();

        assertEquals(expected, r.convexity(), Math.abs(expected) * 1e-4,
                "analytic convexity disagrees with the numerical second derivative");
    }

    @ParameterizedTest(name = "settling {0} at yield {1}")
    @CsvSource({
            "2025-02-20,0.02", "2025-04-20,0.05", "2025-06-10,0.09", "2025-10-31,0.13"
    })
    @DisplayName("Macaulay duration keeps the conventional relation to modified duration")
    void macaulayKeepsConventionalRelation(LocalDate settlement, double yield) {
        TermSheet ts = simpleBond();
        PricingResult r = BondPricer.priceFromYield(ts, settlement, yield);

        double growth = 1.0 + yield / ts.frequency().periodsPerYear();
        assertEquals(r.modifiedDuration() * growth, r.macaulayDuration(), 1e-12,
                "Macaulay duration should be modified duration scaled by 1 + y/m");
    }

    @ParameterizedTest(name = "settling {0} at yield {1}")
    @CsvSource({
            "2025-02-20,0.02", "2025-04-20,0.05", "2025-06-10,0.09",
            "2025-10-31,0.13", "2025-07-14,-0.005"
    })
    @DisplayName("dirty equals clean plus accrued and the price/yield round trip closes")
    void priceIdentityAndRoundTripHold(LocalDate settlement, double yield) {
        TermSheet ts = simpleBond();
        PricingResult r = BondPricer.priceFromYield(ts, settlement, yield);

        assertEquals(r.dirtyPrice(), r.cleanPrice() + r.accruedInterest(), 1e-12,
                "the price identity must hold under the simple convention too");
        assertEquals(yield, BondPricer.yieldFromCleanPrice(ts, settlement, r.cleanPrice()), 1e-10,
                "the yield solver must invert the simple-convention price function");
        assertEquals(yield, BondPricer.yieldFromDirtyPrice(ts, settlement, r.dirtyPrice()), 1e-10,
                "inverting from the dirty price must agree as well");
    }

    @ParameterizedTest(name = "settling {0}")
    @CsvSource({"2025-02-20", "2025-04-20", "2025-06-10", "2025-10-31"})
    @DisplayName("the simple convention prices strictly below the compounded one between coupon dates")
    void simpleFallsBelowCompoundedMidPeriod(LocalDate settlement) {
        TermSheet simple = simpleBond();
        TermSheet compounded = simple.withStubDiscounting(StubDiscounting.COMPOUNDED);
        double yield = 0.055;

        double withSimple = BondPricer.dirtyPriceFromYield(simple, settlement, yield);
        double withCompounding = BondPricer.dirtyPriceFromYield(compounded, settlement, yield);

        assertNotEquals(withCompounding, withSimple,
                "the conventions must differ away from a coupon date");
        assertTrue(withSimple < withCompounding,
                "(1+i)^w is at most 1+i*w for w in (0,1), so dividing by the larger simple factor "
                        + "discounts the stub harder: " + withSimple + " against " + withCompounding);
    }

    @Test
    @DisplayName("the convention is rejected on an instrument with no coupon period")
    void zeroCouponRejectsSimpleStub() {
        TermSheet zero = TermSheet.zeroCoupon("Z", LocalDate.of(2024, 1, 10),
                LocalDate.of(2030, 1, 10), DayCount.of("ACT/365F"), 1000.0);

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> zero.withStubDiscounting(StubDiscounting.SIMPLE));
        assertTrue(thrown.getMessage().contains("SIMPLE"),
                "the rejection should name the convention it refuses, got: " + thrown.getMessage());
    }

    @ParameterizedTest(name = "'{0}' parses to {1}")
    @CsvSource({
            "COMPOUNDED,COMPOUNDED", "compounded,COMPOUNDED", "textbook,COMPOUNDED", "MARKET,COMPOUNDED",
            "SIMPLE,SIMPLE", "simple,SIMPLE", "treasury,SIMPLE", "appendix-b,SIMPLE",
            "US_TREASURY,SIMPLE", "' simple_first_period ',SIMPLE"
    })
    @DisplayName("the convention parses from the spellings a term sheet might carry")
    void conventionParsesFromText(String raw, StubDiscounting expected) {
        assertEquals(expected, StubDiscounting.of(raw));
    }

    @Test
    @DisplayName("a blank or absent convention defaults to the compounded form")
    void blankDefaultsToCompounded() {
        assertEquals(StubDiscounting.COMPOUNDED, StubDiscounting.of(null));
        assertEquals(StubDiscounting.COMPOUNDED, StubDiscounting.of(""));
        assertEquals(StubDiscounting.COMPOUNDED, StubDiscounting.of("   "));
    }

    @Test
    @DisplayName("an unrecognised convention is refused rather than silently defaulted")
    void unknownConventionThrows() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> StubDiscounting.of("ACT/ACT"));
        assertTrue(thrown.getMessage().contains("ACT/ACT"),
                "the rejection should quote the offending value, got: " + thrown.getMessage());
    }

    private static TermSheet simpleBond() {
        return TermSheet.regular("S", LocalDate.of(2020, 1, 15), LocalDate.of(2035, 1, 15),
                        0.075, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0)
                .withStubDiscounting(StubDiscounting.SIMPLE);
    }
}
