package com.yubi.bondengine.curves;

import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Curve construction and the no-arbitrage property it exists to protect:
 * discount factors must decrease strictly, since a rise between pillars
 * implies a negative forward rate.
 */
class ZeroCurveTest {

    private static final double[] TENORS = {0.5, 1.0, 2.0, 5.0, 10.0, 30.0};
    private static final double[] RATES = {0.0620, 0.0645, 0.0668, 0.0702, 0.0731, 0.0745};

    @Test
    @DisplayName("a flat curve reproduces continuous discounting exactly")
    void flatCurveMatchesClosedForm() {
        FlatZeroCurve curve = new FlatZeroCurve(0.07);
        for (double t : new double[]{0.25, 1.0, 3.5, 12.0}) {
            assertEquals(Math.exp(-0.07 * t), curve.discountFactor(t), 1e-15);
        }
        assertEquals(1.0, curve.discountFactor(0.0), 1e-15);
    }

    @Test
    @DisplayName("the curve reproduces its own pillars exactly")
    void pillarsAreReproducedExactly() {
        ZeroCurve curve = new ZeroCurve(TENORS, RATES);
        for (int i = 0; i < TENORS.length; i++) {
            assertEquals(Math.exp(-RATES[i] * TENORS[i]), curve.discountFactor(TENORS[i]), 1e-14,
                    "interpolation must be exact at a pillar, tenor " + TENORS[i]);
        }
        assertEquals(TENORS.length, curve.pillarCount());
    }

    @Test
    @DisplayName("INVARIANT: discount factors are strictly decreasing, so forward rates stay positive")
    void discountFactorsStrictlyDecreasing() {
        ZeroCurve curve = new ZeroCurve(TENORS, RATES);
        double previous = 1.0;
        for (double t = 0.01; t <= 35.0; t += 0.01) {
            double df = curve.discountFactor(t);
            assertTrue(df < previous,
                    "discount factors must decrease with tenor; a rise implies a negative forward "
                            + "rate, which is an arbitrage the engine must not be able to express. "
                            + "Broke at t=" + t);
            assertTrue(df > 0.0 && df <= 1.0, "discount factor out of range at t=" + t + ": " + df);
            previous = df;
        }
    }

    @Test
    @DisplayName("interpolated points lie between their neighbouring pillars")
    void interpolationIsBounded() {
        ZeroCurve curve = new ZeroCurve(TENORS, RATES);
        double atTwo = curve.discountFactor(2.0);
        double atFive = curve.discountFactor(5.0);
        double between = curve.discountFactor(3.5);

        assertTrue(between < atTwo && between > atFive,
                "an interpolated discount factor must sit between its neighbours");
    }

    @Test
    @DisplayName("the curve extrapolates flat in rate outside its pillars")
    void flatExtrapolation() {
        ZeroCurve curve = new ZeroCurve(TENORS, RATES);

        assertEquals(Math.exp(-RATES[0] * 0.1), curve.discountFactor(0.1), 1e-14);

        assertEquals(Math.exp(-RATES[5] * 40.0), curve.discountFactor(40.0), 1e-14);
    }

    @Test
    @DisplayName("malformed curve inputs are rejected at construction")
    void malformedCurvesRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ZeroCurve(new double[]{1.0, 2.0}, new double[]{0.05}), "length mismatch");
        assertThrows(IllegalArgumentException.class,
                () -> new ZeroCurve(new double[]{2.0, 1.0}, new double[]{0.05, 0.06}), "unsorted tenors");
        assertThrows(IllegalArgumentException.class,
                () -> new ZeroCurve(new double[]{1.0, 1.0}, new double[]{0.05, 0.06}), "duplicate tenors");
        assertThrows(IllegalArgumentException.class,
                () -> new ZeroCurve(new double[]{-1.0}, new double[]{0.05}), "negative tenor");
        assertThrows(IllegalArgumentException.class,
                () -> new ZeroCurve(new double[]{}, new double[]{}), "empty curve");
        assertThrows(IllegalArgumentException.class,
                () -> new FlatZeroCurve(Double.NaN), "non-finite rate");
    }

    @Test
    @DisplayName("a zero-coupon bond on a flat curve matches the curve's own discount factor")
    void zeroCouponOnFlatCurve() {
        TermSheet ts = TermSheet.zeroCoupon("Z", LocalDate.of(2025, 1, 15),
                LocalDate.of(2030, 1, 15), DayCount.of("ACT/365F"), 100.0);
        LocalDate settlement = LocalDate.of(2026, 6, 15);
        FlatZeroCurve curve = new FlatZeroCurve(0.07);

        double years = DiscountCurve.yearsBetween(settlement, ts.maturityDate());
        double expected = 100.0 * curve.discountFactor(years);

        assertEquals(expected, BondPricer.dirtyPriceFromCurve(ts, settlement, curve), 1e-12);
    }

    @Test
    @DisplayName("curve pricing responds to the curve: a higher curve prices lower")
    void higherCurvePricesLower() {
        TermSheet ts = TermSheet.regular("B", LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15),
                0.075, com.yubi.bondengine.conventions.Frequency.SEMI_ANNUAL,
                DayCount.of("ACT/ACT"), 1000.0);
        LocalDate settlement = LocalDate.of(2026, 6, 15);

        double low = BondPricer.dirtyPriceFromCurve(ts, settlement, new FlatZeroCurve(0.05));
        double high = BondPricer.dirtyPriceFromCurve(ts, settlement, new FlatZeroCurve(0.09));

        assertTrue(high < low, "a higher discount curve must produce a lower price");
    }

    @Test
    @DisplayName("negative tenors are rejected rather than silently compounded")
    void negativeTenorRejected() {
        ZeroCurve curve = new ZeroCurve(TENORS, RATES);
        assertThrows(IllegalArgumentException.class, () -> curve.discountFactor(-1.0));
        assertThrows(IllegalArgumentException.class, () -> new FlatZeroCurve(0.07).discountFactor(-0.5));
    }
}
