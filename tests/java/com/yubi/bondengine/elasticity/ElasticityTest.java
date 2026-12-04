package com.yubi.bondengine.elasticity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The numerical elasticity estimator pinned against closed forms.
 *
 * <p>The estimator is model-agnostic so it can run on an empirically fitted
 * demand curve. That generality is only trustworthy if it reproduces the
 * analytic answer wherever one exists, which is what these tests check.
 */
class ElasticityTest {

    @ParameterizedTest
    @ValueSource(doubles = {0.4, 1.0, 1.8, 3.5, 7.0})
    @DisplayName("numerical elasticity reproduces the constant-elasticity closed form")
    void numericalMatchesConstantElasticity(double e) {
        DemandCurve demand = new ConstantElasticityDemand(1.0e6, e);
        for (double price : new double[]{80.0, 95.0, 100.0, 104.5, 130.0}) {
            assertEquals(e, ElasticityCalculator.elasticity(demand, price), 1e-6,
                    "elasticity must be constant at every price for this model");
            assertEquals(demand.analyticElasticity(price),
                    ElasticityCalculator.elasticity(demand, price), 1e-6);
        }
    }

    @Test
    @DisplayName("numerical elasticity reproduces the linear-demand closed form")
    void numericalMatchesLinearDemand() {
        LinearDemand demand = new LinearDemand(2.0e6, 1.5e4);
        for (double price : new double[]{60.0, 90.0, 100.0, 120.0}) {
            assertEquals(demand.analyticElasticity(price),
                    ElasticityCalculator.elasticity(demand, price), 1e-6,
                    "elasticity varies with price here, and must still match");
        }
    }

    @Test
    @DisplayName("linear demand becomes more elastic as price rises")
    void linearDemandElasticityRisesWithPrice() {
        LinearDemand demand = new LinearDemand(2.0e6, 1.5e4);
        double previous = -1.0;
        for (double price = 40.0; price <= 125.0; price += 5.0) {
            double e = ElasticityCalculator.elasticity(demand, price);
            assertTrue(e > previous, "elasticity must rise with price, broke at " + price);
            previous = e;
        }
    }

    @Test
    @DisplayName("golden-section search finds the closed-form revenue-maximising price")
    void revenueMaximisingPriceMatchesClosedForm() {
        LinearDemand demand = new LinearDemand(2.0e6, 1.5e4);
        double expected = demand.analyticRevenueMaximisingPrice();

        double found = ElasticityCalculator.revenueMaximisingPrice(demand, 1.0, 200.0);

        assertEquals(expected, found, 1e-6);

        assertEquals(1.0, ElasticityCalculator.elasticity(demand, found), 1e-6);
    }

    @Test
    @DisplayName("elasticity above one means a price cut raises revenue")
    void elasticRegionRaisesRevenueOnPriceCut() {
        LinearDemand demand = new LinearDemand(2.0e6, 1.5e4);
        double peak = demand.analyticRevenueMaximisingPrice();

        double elasticPrice = peak * 1.2;
        assertTrue(ElasticityCalculator.isElastic(demand, elasticPrice));
        assertTrue(ElasticityCalculator.revenue(demand, elasticPrice * 0.95)
                        > ElasticityCalculator.revenue(demand, elasticPrice),
                "in the elastic region, cutting price must raise total revenue");

        double inelasticPrice = peak * 0.8;
        assertFalse(ElasticityCalculator.isElastic(demand, inelasticPrice));
        assertTrue(ElasticityCalculator.revenue(demand, inelasticPrice * 1.05)
                        > ElasticityCalculator.revenue(demand, inelasticPrice),
                "in the inelastic region, raising price must raise total revenue");
    }

    @Test
    @DisplayName("demand falls as price rises")
    void demandFallsWithPrice() {
        DemandCurve constant = new ConstantElasticityDemand(1.0e6, 1.8);
        LinearDemand linear = new LinearDemand(2.0e6, 1.5e4);
        for (double price = 50.0; price < 120.0; price += 5.0) {
            assertTrue(constant.quantity(price + 5.0) < constant.quantity(price));
            assertTrue(linear.quantity(price + 5.0) < linear.quantity(price));
        }
    }

    @Test
    @DisplayName("invalid parameters and prices are rejected")
    void invalidInputsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ConstantElasticityDemand(-1.0, 1.5));
        assertThrows(IllegalArgumentException.class, () -> new ConstantElasticityDemand(1.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new LinearDemand(1.0, -2.0));

        DemandCurve demand = new ConstantElasticityDemand(1.0e6, 1.8);
        assertThrows(IllegalArgumentException.class, () -> ElasticityCalculator.elasticity(demand, 0.0));
        assertThrows(IllegalArgumentException.class, () -> ElasticityCalculator.elasticity(demand, -5.0));
        assertThrows(IllegalArgumentException.class,
                () -> ElasticityCalculator.revenueMaximisingPrice(demand, 100.0, 50.0));
    }
}
