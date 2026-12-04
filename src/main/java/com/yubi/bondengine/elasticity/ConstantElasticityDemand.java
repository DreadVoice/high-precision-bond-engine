package com.yubi.bondengine.elasticity;

/**
 * Demand with the same proportional response at every price level: quantity
 * equals scale times price raised to minus the elasticity.
 *
 * <p>Its elasticity is analytically constant and equal to the elasticity
 * parameter, which makes it the reference case for validating the numerical
 * estimator. If the numerical and closed-form answers disagree, the
 * estimator is wrong.
 */
public record ConstantElasticityDemand(double scale, double elasticity) implements DemandCurve {

    public ConstantElasticityDemand {
        if (!Double.isFinite(scale) || scale <= 0.0) {
            throw new IllegalArgumentException("scale must be positive and finite, got " + scale);
        }
        if (!Double.isFinite(elasticity) || elasticity <= 0.0) {
            throw new IllegalArgumentException("elasticity must be positive and finite, got " + elasticity);
        }
    }

    @Override
    public double quantity(double price) {
        requirePositivePrice(price);
        return scale * Math.pow(price, -elasticity);
    }

    @Override
    public double analyticElasticity(double price) {
        requirePositivePrice(price);
        return elasticity;
    }

    private static void requirePositivePrice(double price) {
        if (!Double.isFinite(price) || price <= 0.0) {
            throw new IllegalArgumentException("price must be positive and finite, got " + price);
        }
    }
}
