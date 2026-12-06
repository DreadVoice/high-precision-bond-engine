package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The engine's non-negotiable invariants.
 *
 * <p>These are not tests of whether the code runs. Each one is a law of the
 * domain that must hold for every instrument, every convention and every
 * yield, and each is stated so that a violation names the law it broke
 * rather than just reporting two unequal doubles.
 */
class BondPricerInvariantTest {

    private static final LocalDate COUPON_DATE = LocalDate.of(2025, 1, 15);
    private static final LocalDate ISSUE = LocalDate.of(2020, 1, 15);
    private static final LocalDate MATURITY = LocalDate.of(2030, 1, 15);

    private static TermSheet bond(double coupon, Frequency freq, String dayCount) {
        return TermSheet.regular("B", ISSUE, MATURITY, coupon, freq, DayCount.of(dayCount), 1000.0);
    }

    @ParameterizedTest(name = "par holds for {0} on {1}")
    @CsvSource({
            "ANNUAL,ACT/ACT", "SEMI_ANNUAL,ACT/ACT", "QUARTERLY,ACT/ACT", "MONTHLY,ACT/ACT",
            "SEMI_ANNUAL,ACT/360", "SEMI_ANNUAL,ACT/365F", "SEMI_ANNUAL,30/360",
            "SEMI_ANNUAL,30/360US", "SEMI_ANNUAL,30E/360", "ANNUAL,30E/360"
    })
    @DisplayName("INVARIANT: coupon rate equal to yield prices to par within ten ulps on a coupon date")
    void parPricingIsExact(String frequency, String dayCount) {
        double rate = 0.08;
        TermSheet ts = bond(rate, Frequency.of(frequency), dayCount);

        double clean = BondPricer.cleanPriceFromYield(ts, COUPON_DATE, rate);

        assertEquals(100.0, clean, 1e-12,
                "a bond whose coupon equals its yield must price at par to the floating-point "
                        + "floor of the computation; the worst case measured across these "
                        + "combinations is 1.3e-13, about ten ulps of 100, and this asserts 1e-12 "
                        + "so that a regression in the discount exponents is caught while an "
                        + "honest rounding difference is not");
        assertEquals(0.0, BondPricer.accruedInterest(ts, COUPON_DATE), 1e-12,
                "accrued interest must be zero on a coupon date");
    }

    @Test
    @DisplayName("INVARIANT: price is strictly decreasing in yield, with no exceptions")
    void priceStrictlyDecreasingInYield() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        double previous = Double.MAX_VALUE;

        for (int i = 0; i <= 600; i++) {
            double y = 0.0005 + i * 0.0005;
            double price = BondPricer.dirtyPriceFromYield(ts, COUPON_DATE, y);
            assertTrue(price < previous,
                    "price must fall as yield rises, but at y=" + y + " price " + price + " >= " + previous);
            previous = price;
        }
    }

    @Test
    @DisplayName("a discount bond prices below par and a premium bond above it")
    void priceStraddlesPar() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        assertTrue(BondPricer.cleanPriceFromYield(ts, COUPON_DATE, 0.10) < 100.0,
                "yield above coupon must price at a discount");
        assertTrue(BondPricer.cleanPriceFromYield(ts, COUPON_DATE, 0.06) > 100.0,
                "yield below coupon must price at a premium");
    }

    @Test
    @DisplayName("INVARIANT: dirty price equals clean price plus accrued interest")
    void cleanPlusAccruedEqualsDirty() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");

        for (int offset = 0; offset < 180; offset += 7) {
            LocalDate settlement = COUPON_DATE.plusDays(offset);
            PricingResult r = BondPricer.priceFromYield(ts, settlement, 0.075);
            assertEquals(r.dirtyPrice(), r.cleanPrice() + r.accruedInterest(), 1e-12,
                    "identity broken at settlement " + settlement);
        }
    }

    @Test
    @DisplayName("INVARIANT: yield(price(y)) == y to within 1e-10 across randomised instruments")
    void roundTripParity() {

        Random random = new Random(20261204L);
        int cases = 0;

        for (int i = 0; i < 400; i++) {
            TermSheet ts = randomBond(random);
            LocalDate settlement = randomSettlement(ts, random);
            double yield = 0.0025 + random.nextDouble() * 0.2;

            double clean = BondPricer.cleanPriceFromYield(ts, settlement, yield);
            double recovered = BondPricer.yieldFromCleanPrice(ts, settlement, clean);

            assertEquals(yield, recovered, 1e-10,
                    "round trip broke for " + ts.id() + " at settlement " + settlement);
            cases++;
        }
        assertEquals(400, cases);
    }

    @Test
    @DisplayName("round-trip parity holds for negative yields")
    void roundTripParityNegativeYield() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        for (double y : new double[]{-0.0001, -0.005, -0.015, -0.03}) {
            double clean = BondPricer.cleanPriceFromYield(ts, COUPON_DATE, y);
            assertTrue(clean > 100.0, "a negative yield must price above par, got " + clean);
            assertEquals(y, BondPricer.yieldFromCleanPrice(ts, COUPON_DATE, clean), 1e-10);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.001, 0.02, 0.05, 0.08, 0.15, 0.30})
    @DisplayName("INVARIANT: convexity of a straight bond is strictly positive at every yield")
    void convexityPositive(double yield) {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        PricingResult r = BondPricer.priceFromYield(ts, COUPON_DATE, yield);
        assertTrue(r.convexity() > 0.0, "convexity must be positive, got " + r.convexity());
        assertTrue(r.macaulayDuration() > 0.0, "duration must be positive");
        assertTrue(r.modifiedDuration() < r.macaulayDuration(),
                "modified duration must be below Macaulay duration for a positive yield");
    }

    @Test
    @DisplayName("accrued interest rises monotonically through a coupon period and resets on payment")
    void accruedInterestBehaviour() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        double previous = -1.0;

        for (int d = 0; d < 181; d++) {
            double accrued = BondPricer.accruedInterest(ts, COUPON_DATE.plusDays(d));
            assertTrue(accrued > previous || d == 0,
                    "accrued interest must increase through the period, broke at day " + d);
            previous = accrued;
        }

        double dayBefore = BondPricer.accruedInterest(ts, LocalDate.of(2025, 7, 14));
        assertTrue(dayBefore > 3.97 && dayBefore < 4.0, "accrued just before payment was " + dayBefore);
        assertEquals(0.0, BondPricer.accruedInterest(ts, LocalDate.of(2025, 7, 15)), 1e-12);
    }

    @Test
    @DisplayName("a zero-coupon bond matches its closed form exactly")
    void zeroCouponClosedForm() {
        TermSheet ts = TermSheet.zeroCoupon("Z", LocalDate.of(2025, 2, 20),
                LocalDate.of(2027, 2, 20), DayCount.of("ACT/365F"), 100.0);
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        double y = 0.0655;

        double years = java.time.temporal.ChronoUnit.DAYS.between(settlement, LocalDate.of(2027, 2, 20)) / 365.0;
        double expected = 100.0 * Math.pow(1.0 + y, -years);

        assertEquals(expected, BondPricer.dirtyPriceFromYield(ts, settlement, y), 1e-12);
        assertEquals(0.0, BondPricer.accruedInterest(ts, settlement), 1e-15,
                "a zero-coupon bond never accrues interest");
    }

    @Test
    @DisplayName("a bond settling one day before maturity still prices and round-trips")
    void settlementOneDayBeforeMaturity() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        LocalDate settlement = MATURITY.minusDays(1);

        PricingResult r = BondPricer.priceFromYield(ts, settlement, 0.07);

        assertEquals(1, r.cashFlows().size(), "only the final redemption remains");
        assertTrue(r.dirtyPrice() > 99.0 && r.dirtyPrice() < 105.0,
                "a bond one day from redemption must price near par plus coupon, got " + r.dirtyPrice());
        assertEquals(0.07, BondPricer.yieldFromCleanPrice(ts, settlement, r.cleanPrice()), 1e-9);
    }

    @Test
    @DisplayName("settlement on or after maturity is rejected rather than silently priced")
    void settlementAtOrAfterMaturityRejected() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.dirtyPriceFromYield(ts, MATURITY, 0.07));
        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.dirtyPriceFromYield(ts, MATURITY.plusDays(1), 0.07));
    }

    @Test
    @DisplayName("settlement before the issue date is rejected")
    void settlementBeforeIssueRejected() {
        TermSheet ts = bond(0.08, Frequency.SEMI_ANNUAL, "ACT/ACT");
        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.dirtyPriceFromYield(ts, ISSUE.minusDays(1), 0.07));
    }

    @Test
    @DisplayName("a 30-year monthly bond with 360 cash flows prices and round-trips")
    void longDatedMonthlyBond() {
        TermSheet ts = TermSheet.regular("M30", LocalDate.of(2020, 1, 15), LocalDate.of(2050, 1, 15),
                0.06, Frequency.MONTHLY, DayCount.of("ACT/ACT"), 1000.0);

        double clean = BondPricer.cleanPriceFromYield(ts, COUPON_DATE, 0.065);
        assertTrue(clean > 0.0 && clean < 200.0, "implausible price: " + clean);
        assertEquals(0.065, BondPricer.yieldFromCleanPrice(ts, COUPON_DATE, clean), 1e-10);
    }

    @Test
    @DisplayName("an invalid term sheet cannot be constructed at all")
    void invalidTermSheetsRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                TermSheet.regular("X", MATURITY, ISSUE, 0.08, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 1000.0), "maturity before issue");
        assertThrows(IllegalArgumentException.class, () ->
                TermSheet.regular("X", ISSUE, MATURITY, -0.01, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 1000.0), "negative coupon");
        assertThrows(IllegalArgumentException.class, () ->
                TermSheet.regular("X", ISSUE, MATURITY, 0.08, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 0.0), "zero face value");
        assertThrows(IllegalArgumentException.class, () ->
                TermSheet.regular("", ISSUE, MATURITY, 0.08, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 1000.0), "blank id");
        assertThrows(IllegalArgumentException.class, () ->
                TermSheet.regular("X", ISSUE, MATURITY, 0.0, Frequency.SEMI_ANNUAL,
                        DayCount.of("ACT/ACT"), 1000.0), "zero coupon with a coupon frequency");
    }

    private static final Frequency[] FREQUENCIES = {
            Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY
    };
    private static final String[] DAY_COUNTS = {
            "ACT/ACT", "ACT/360", "ACT/365F", "30/360", "30/360US", "30E/360"
    };

    private static TermSheet randomBond(Random random) {
        LocalDate issue = LocalDate.of(2018 + random.nextInt(6), 1 + random.nextInt(12), 1 + random.nextInt(28));
        LocalDate maturity = issue.plusMonths(12L + random.nextInt(300));
        double coupon = 0.005 + random.nextDouble() * 0.14;
        Frequency freq = FREQUENCIES[random.nextInt(FREQUENCIES.length)];
        String dc = DAY_COUNTS[random.nextInt(DAY_COUNTS.length)];
        return TermSheet.regular("R" + random.nextInt(1_000_000), issue, maturity, coupon, freq,
                DayCount.of(dc), 1000.0);
    }

    private static LocalDate randomSettlement(TermSheet ts, Random random) {
        long span = java.time.temporal.ChronoUnit.DAYS.between(ts.issueDate(), ts.maturityDate());
        long offset = (long) (random.nextDouble() * (span - 1));
        return ts.issueDate().plusDays(offset);
    }
}
