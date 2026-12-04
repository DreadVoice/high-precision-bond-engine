package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Analytic risk measures cross-validated against brute-force finite
 * differences.
 *
 * <p>The analytic forms are what the engine ships, because they are one pass
 * over the cash flows instead of three repricings. But an analytic
 * derivative nobody checked is just a plausible-looking formula, so every
 * one of them is verified here against the definition it claims to
 * implement.
 */
class RiskMeasuresTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2025, 4, 20);

    private static TermSheet bond(double coupon, Frequency freq, String dayCount) {
        return TermSheet.regular("B", LocalDate.of(2020, 1, 15), LocalDate.of(2035, 1, 15),
                coupon, freq, DayCount.of(dayCount), 1000.0);
    }

    @ParameterizedTest(name = "{0} {1} at yield {2}")
    @CsvSource({
            "SEMI_ANNUAL,ACT/ACT,0.02", "SEMI_ANNUAL,ACT/ACT,0.08", "SEMI_ANNUAL,ACT/ACT,0.18",
            "ANNUAL,30E/360,0.05", "QUARTERLY,ACT/365F,0.09", "MONTHLY,ACT/360,0.07"
    })
    @DisplayName("modified duration matches a central finite difference of the price curve")
    void modifiedDurationMatchesFiniteDifference(String frequency, String dayCount, double yield) {
        TermSheet ts = bond(0.075, Frequency.of(frequency), dayCount);
        PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, yield);

        double h = 1e-6;
        double up = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield + h);
        double down = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield - h);
        double derivative = (up - down) / (2.0 * h);
        double expected = -derivative / r.dirtyPrice();

        assertEquals(expected, r.modifiedDuration(), Math.abs(expected) * 1e-7,
                "analytic modified duration disagrees with the numerical derivative");
    }

    @ParameterizedTest(name = "{0} {1} at yield {2}")
    @CsvSource({
            "SEMI_ANNUAL,ACT/ACT,0.02", "SEMI_ANNUAL,ACT/ACT,0.08", "SEMI_ANNUAL,ACT/ACT,0.18",
            "ANNUAL,30E/360,0.05", "QUARTERLY,ACT/365F,0.09"
    })
    @DisplayName("convexity matches a central second difference of the price curve")
    void convexityMatchesSecondDifference(String frequency, String dayCount, double yield) {
        TermSheet ts = bond(0.075, Frequency.of(frequency), dayCount);
        PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, yield);

        double h = 1e-4;
        double up = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield + h);
        double mid = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield);
        double down = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield - h);
        double secondDerivative = (up - 2.0 * mid + down) / (h * h);
        double expected = secondDerivative / r.dirtyPrice();

        assertEquals(expected, r.convexity(), Math.abs(expected) * 1e-5,
                "analytic convexity disagrees with the numerical second derivative");
    }

    @Test
    @DisplayName("DV01 and convexity together reproduce an actual 1bp reprice to second order")
    void dv01AndConvexityReproduceOneBasisPointMove() {
        TermSheet ts = bond(0.075, Frequency.SEMI_ANNUAL, "ACT/ACT");
        double yield = 0.08;
        double h = 0.0001;
        PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, yield);

        double actualDrop = r.dirtyPrice() - BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield + h);

        double predictedDrop = r.dv01() - 0.5 * r.convexity() * r.dirtyPrice() * h * h;

        assertEquals(predictedDrop, actualDrop, 1e-7,
                "a 1bp reprice must equal DV01 less the convexity correction");

        assertTrue(actualDrop < r.dv01(),
                "positive convexity means the actual drop is smaller than the linear estimate");
        assertEquals(r.dv01(), actualDrop, 1e-4,
                "DV01 should still be a good first-order estimate of a 1bp move");
    }

    @Test
    @DisplayName("Macaulay duration equals modified duration scaled by one plus the periodic yield")
    void macaulayVersusModified() {
        TermSheet ts = bond(0.075, Frequency.SEMI_ANNUAL, "ACT/ACT");
        double yield = 0.09;
        PricingResult r = BondPricer.priceFromYield(ts, SETTLEMENT, yield);

        assertEquals(r.macaulayDuration(), r.modifiedDuration() * (1.0 + yield / 2.0), 1e-12);
    }

    @Test
    @DisplayName("a zero-coupon bond's Macaulay duration equals its time to maturity")
    void zeroCouponDurationEqualsMaturity() {
        TermSheet ts = TermSheet.zeroCoupon("Z", LocalDate.of(2025, 1, 15),
                LocalDate.of(2030, 1, 15), DayCount.of("ACT/365F"), 100.0);
        LocalDate settlement = LocalDate.of(2025, 1, 15);

        PricingResult r = BondPricer.priceFromYield(ts, settlement, 0.07);
        double years = java.time.temporal.ChronoUnit.DAYS.between(settlement, ts.maturityDate()) / 365.0;

        assertEquals(years, r.macaulayDuration(), 1e-12,
                "all of a zero-coupon bond's value sits at maturity, so duration is its tenor");
    }

    @Test
    @DisplayName("duration falls as the coupon rises, at a fixed yield")
    void higherCouponMeansLowerDuration() {
        double yield = 0.08;
        double previous = Double.MAX_VALUE;
        for (double coupon : new double[]{0.01, 0.04, 0.08, 0.12, 0.18}) {
            TermSheet ts = bond(coupon, Frequency.SEMI_ANNUAL, "ACT/ACT");
            double duration = BondPricer.priceFromYield(ts, SETTLEMENT, yield).macaulayDuration();
            assertTrue(duration < previous,
                    "a larger coupon front-loads cash flows and must shorten duration; coupon "
                            + coupon + " gave " + duration);
            previous = duration;
        }
    }
}
