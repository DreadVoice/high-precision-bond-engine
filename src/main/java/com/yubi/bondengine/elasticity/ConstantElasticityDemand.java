package com.yubi.bondengine.elasticity;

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
