package com.yubi.bondengine.curves;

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
