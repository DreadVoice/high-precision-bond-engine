package com.yubi.bondengine.elasticity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Calibrating a demand curve from a published point elasticity and volume.
 *
 * <p>The load-bearing assertion is the round trip: calibrate a curve so it
 * passes through the supplied volume at the supplied price with the supplied
 * elasticity, then recover the elasticity numerically from the curve and
 * require it back. Both models must pass it. A calibration that is wrong by
 * a factor anywhere, which is the easy mistake when converting a point
 * elasticity into a scale or a slope, fails this immediately, where
 * eyeballing the output would not.
 *
 * <p>The second theme is that constant elasticity has no revenue-maximising
 * price. Revenue is proportional to price raised to one minus the
 * elasticity, which is monotone, so a search over any bracket returns a
 * boundary. That is asserted rather than worked around, because the engine
 * reports it as absent instead of reporting the boundary.
 */
class DemandCalibrationTest {

    private static final double OFFER = 98.8315460955;
    private static final double VOLUME = 25_000_000.0;

    @Test
    @DisplayName("INVARIANT: a calibrated curve returns the supplied volume at the supplied price")
    void calibrationPassesThroughTheObservedPoint() {
        for (DemandSpec.Model model : DemandSpec.Model.values()) {
            DemandSpec spec = new DemandSpec("TEST", model, 1.8, VOLUME);
            assertEquals(VOLUME, spec.curveAt(OFFER).quantity(OFFER), VOLUME * 1e-12,
                    model + " must place exactly the baseline volume at the offer price");
        }
    }

    @Test
    @DisplayName("INVARIANT: elasticity recovered from the calibrated curve equals the elasticity supplied")
    void elasticityRoundTripsThroughCalibration() {
        for (DemandSpec.Model model : DemandSpec.Model.values()) {
            for (double e : new double[]{0.4, 0.85, 1.0, 1.45, 2.1, 3.7}) {
                DemandSpec spec = new DemandSpec("TEST", model, e, VOLUME);
                DemandAnalysis analysis = DemandAnalysis.of(spec, OFFER);
                assertEquals(e, analysis.elasticity(), 1e-7,
                        model + " at elasticity " + e + " must report back the elasticity it was given");
                assertEquals(e > 1.0, analysis.elastic(),
                        "elastic means elasticity above one, at " + e);
            }
        }
    }

    @Test
    @DisplayName("the linear revenue-maximising price matches its closed form")
    void linearOptimumMatchesClosedForm() {
        double e = 1.35;
        DemandSpec spec = new DemandSpec("TEST", DemandSpec.Model.LINEAR, e, VOLUME);
        DemandAnalysis analysis = DemandAnalysis.of(spec, OFFER);

        double expected = OFFER * (1.0 + e) / (2.0 * e);
        assertTrue(analysis.interiorRevenueOptimum(), "a linear curve has an interior maximum");
        assertEquals(expected, analysis.revenueMaximisingPrice(), 1e-5,
                "golden-section search locates a smooth maximum to about the square root of machine "
                        + "epsilon, so 1e-5 on a price near 100 is the achievable precision, not slack");
        assertEquals(expected, ((LinearDemand) spec.curveAt(OFFER)).analyticRevenueMaximisingPrice(), 1e-9);
    }

    @Test
    @DisplayName("INVARIANT: constant-elasticity revenue is monotone, so no interior optimum is reported")
    void constantElasticityHasNoInteriorOptimum() {
        DemandSpec elasticSpec = new DemandSpec("E", DemandSpec.Model.CONSTANT_ELASTICITY, 1.8, VOLUME);
        DemandSpec inelasticSpec = new DemandSpec("I", DemandSpec.Model.CONSTANT_ELASTICITY, 0.6, VOLUME);

        DemandAnalysis elastic = DemandAnalysis.of(elasticSpec, OFFER);
        DemandAnalysis inelastic = DemandAnalysis.of(inelasticSpec, OFFER);

        assertFalse(elastic.interiorRevenueOptimum());
        assertFalse(inelastic.interiorRevenueOptimum());
        assertEquals("revenue rises as price falls", elastic.revenueDirection());
        assertEquals("revenue rises as price rises", inelastic.revenueDirection());

        DemandCurve curve = elasticSpec.curveAt(OFFER);
        double previous = ElasticityCalculator.revenue(curve, OFFER * 0.6);
        for (int i = 1; i <= 40; i++) {
            double p = OFFER * (0.6 + 0.02 * i);
            double revenue = ElasticityCalculator.revenue(curve, p);
            assertTrue(revenue < previous,
                    "elastic constant-elasticity revenue must fall monotonically as price rises");
            previous = revenue;
        }
    }

    @Test
    @DisplayName("revenue at the offer price is the offer price times the baseline volume")
    void revenueAtOfferIsPriceTimesBaseline() {
        DemandSpec spec = new DemandSpec("TEST", DemandSpec.Model.LINEAR, 1.2, VOLUME);
        assertEquals(OFFER * VOLUME, DemandAnalysis.of(spec, OFFER).revenueAtOffer(),
                OFFER * VOLUME * 1e-12);
    }

    @Test
    @DisplayName("an upward-sloping or zero-volume demand specification is refused")
    void degenerateSpecificationsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new DemandSpec("TEST", DemandSpec.Model.LINEAR, 0.0, VOLUME));
        assertThrows(IllegalArgumentException.class,
                () -> new DemandSpec("TEST", DemandSpec.Model.LINEAR, -1.5, VOLUME));
        assertThrows(IllegalArgumentException.class,
                () -> new DemandSpec("TEST", DemandSpec.Model.LINEAR, 1.5, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new DemandSpec("  ", DemandSpec.Model.LINEAR, 1.5, VOLUME));
        assertThrows(IllegalArgumentException.class,
                () -> new DemandSpec("TEST", DemandSpec.Model.LINEAR, 1.5, VOLUME).curveAt(0.0));
    }

    @Test
    @DisplayName("model names are parsed case-insensitively and unknown ones are refused")
    void modelParsing() {
        assertEquals(DemandSpec.Model.CONSTANT_ELASTICITY, DemandSpec.Model.of("constant_elasticity"));
        assertEquals(DemandSpec.Model.CONSTANT_ELASTICITY, DemandSpec.Model.of("Constant-Elasticity"));
        assertEquals(DemandSpec.Model.LINEAR, DemandSpec.Model.of(" linear "));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> DemandSpec.Model.of("LOGISTIC"));
        assertTrue(e.getMessage().contains("CONSTANT_ELASTICITY"), e.getMessage());
    }
}
