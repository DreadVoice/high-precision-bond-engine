package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.domain.TermSheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The root finder, including the cases that break a naive Newton iteration,
 * and the distinction between a price that is merely extreme and one
 * genuinely outside the discounting domain.
 */
class YieldSolverTest {

    private static final LocalDate SETTLEMENT = LocalDate.of(2025, 4, 20);

    @Test
    @DisplayName("Brent converges on a known root of a simple function")
    void brentFindsKnownRoot() {
        double root = YieldSolver.brent(x -> x * x - 2.0, new double[]{0.0, 2.0}, 1e-15);
        assertEquals(Math.sqrt(2.0), root, 1e-12);
    }

    @Test
    @DisplayName("Brent rejects an interval that does not bracket a root")
    void brentRejectsUnbracketedInterval() {
        assertThrows(ArithmeticException.class,
                () -> YieldSolver.brent(x -> x * x + 1.0, new double[]{0.0, 2.0}, 1e-12));
    }

    @Test
    @DisplayName("a deeply discounted 30-year low-coupon bond still solves")
    void deepDiscountLongBond() {

        TermSheet ts = TermSheet.regular("LONG", LocalDate.of(2020, 1, 15), LocalDate.of(2055, 1, 15),
                0.01, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        double clean = 22.5;
        double y = BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, clean);

        assertTrue(y > 0.0, "a deep discount implies a positive yield, got " + y);
        assertEquals(clean, BondPricer.cleanPriceFromYield(ts, SETTLEMENT, y), 1e-9);
    }

    @Test
    @DisplayName("an extremely high yield target solves and round-trips")
    void extremeHighYield() {
        TermSheet ts = TermSheet.regular("HY", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.05, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        double target = 0.85;
        double clean = BondPricer.cleanPriceFromYield(ts, SETTLEMENT, target);
        assertEquals(target, BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, clean), 1e-9);
    }

    @Test
    @DisplayName("a near-zero yield solves and round-trips")
    void nearZeroYield() {
        TermSheet ts = TermSheet.regular("LY", LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15),
                0.03, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        double target = 1e-7;
        double clean = BondPricer.cleanPriceFromYield(ts, SETTLEMENT, target);
        assertEquals(target, BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, clean), 1e-11);
    }

    @Test
    @DisplayName("a zero-coupon bond's yield inverts its closed form")
    void zeroCouponYield() {
        TermSheet ts = TermSheet.zeroCoupon("Z", LocalDate.of(2025, 1, 15),
                LocalDate.of(2032, 1, 15), DayCount.of("ACT/365F"), 100.0);

        double clean = BondPricer.cleanPriceFromYield(ts, SETTLEMENT, 0.0725);
        assertEquals(0.0725, BondPricer.yieldFromCleanPrice(ts, SETTLEMENT, clean), 1e-11);
    }

    @Test
    @DisplayName("a non-positive or non-finite target price is rejected")
    void invalidTargetRejected() {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.08, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, -10.0));
        assertThrows(IllegalArgumentException.class,
                () -> BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, Double.NaN));
    }

    @Test
    @DisplayName("a very high but reachable price solves to a negative yield and round-trips")
    void veryHighPriceSolvesToNegativeYield() {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.08, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        double target = 10_000.0;
        double y = BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, target);

        assertTrue(y < 0.0, "such a price can only arise from a negative yield, got " + y);
        assertEquals(target, BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, y), target * 1e-12);
    }

    @Test
    @DisplayName("a target beyond the discounting domain fails loudly instead of returning nonsense")
    void targetBeyondDomainFailsLoudly() {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.08, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        ArithmeticException e = assertThrows(ArithmeticException.class,
                () -> BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, 1.0e305));
        assertTrue(e.getMessage().contains("bracket"),
                "the failure should name bracketing as the cause, got: " + e.getMessage());
    }

    @Test
    @DisplayName("a price reachable only near the domain floor still solves, rather than aborting")
    void aTargetNearTheDomainFloorIsStillBracketed() {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.08, Frequency.SEMI_ANNUAL, DayCount.of("ACT/ACT"), 1000.0);

        double target = 1.0e20;
        double y = BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, target);

        assertTrue(y < -1.0, "such a price is only reachable well below -100%, got " + y);
        assertEquals(target, BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, y), target * 1e-9);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.50, -0.64, -0.70, -0.80, -0.90, -0.95})
    @DisplayName("REGRESSION: an annual-pay bond inverts at yields the doubling search used to skip")
    void annualPayBondInvertsAtDeeplyNegativeYields(double yield) {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2029, 1, 15),
                0.08, Frequency.ANNUAL, DayCount.of("ACT/ACT"), 100.0);

        double dirty = BondPricer.dirtyPriceFromYield(ts, SETTLEMENT, yield);
        double recovered = BondPricer.yieldFromDirtyPrice(ts, SETTLEMENT, dirty);

        assertEquals(yield, recovered, 1e-9,
                "the bracket search doubled its step from zero and overshot the domain floor at "
                        + "-1.28 for annual frequency, abandoning a bracket that existed between "
                        + "-0.64 and the floor");
    }
}
