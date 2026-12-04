package com.yubi.bondengine.curves;

/**
 * A single continuously-compounded zero rate at every tenor.
 *
 * <p>Useful as a reference case and as the degenerate curve that must agree
 * with analytic discounting.
 */
public record FlatZeroCurve(double zeroRate) implements DiscountCurve {

    public FlatZeroCurve {
        if (!Double.isFinite(zeroRate)) {
            throw new IllegalArgumentException("zeroRate must be finite, got " + zeroRate);
        }
    }

    @Override
    public double discountFactor(double years) {
        if (years < 0.0) {
            throw new IllegalArgumentException("cannot discount a negative tenor: " + years);
        }
        return Math.exp(-zeroRate * years);
    }
}
