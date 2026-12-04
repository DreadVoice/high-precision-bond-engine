package com.yubi.bondengine.elasticity;

/**
 * Linear demand, floored at zero: quantity equals intercept minus slope
 * times price.
 *
 * <p>Unlike the constant-elasticity model, elasticity here varies with
 * price, which is the more realistic shape for a book of investors with
 * reservation prices. Its revenue-maximising price has a closed form, used
 * to validate the generic numerical optimiser.
 */
public record LinearDemand(double intercept, double slope) implements DemandCurve {

    public LinearDemand {
        if (!Double.isFinite(intercept) || intercept <= 0.0) {
            throw new IllegalArgumentException("intercept must be positive and finite, got " + intercept);
        }
        if (!Double.isFinite(slope) || slope <= 0.0) {
            throw new IllegalArgumentException("slope must be positive and finite, got " + slope);
        }
    }

    @Override
    public double quantity(double price) {
        if (!Double.isFinite(price) || price <= 0.0) {
            throw new IllegalArgumentException("price must be positive and finite, got " + price);
        }
        return Math.max(0.0, intercept - slope * price);
    }

    @Override
    public double analyticElasticity(double price) {
        double q = quantity(price);
        if (q <= 0.0) {
            return Double.NaN;
        }
        return slope * price / q;
    }

    public double analyticRevenueMaximisingPrice() {
        return intercept / (2.0 * slope);
    }
}
