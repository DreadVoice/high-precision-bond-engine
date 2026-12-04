package com.yubi.bondengine.curves;

import java.util.Arrays;

/**
 * A zero-rate curve interpolated log-linearly in discount-factor space.
 *
 * <p>Interpolating the log of the discount factor linearly, rather than
 * interpolating the zero rates themselves, is a deliberate choice: it keeps
 * implied forward rates piecewise constant and, crucially, keeps discount
 * factors monotonically decreasing. Linear interpolation on rates can
 * produce negative forwards between pillars, which is an arbitrage the
 * engine should never be able to express.
 *
 * <p>Outside the pillar range the curve extrapolates flat in rate, which is
 * the conservative choice: it never invents curvature it was not given.
 */
public final class ZeroCurve implements DiscountCurve {

    private final double[] tenors;
    private final double[] logDiscountFactors;
    private final double firstRate;
    private final double lastRate;

    public ZeroCurve(double[] tenors, double[] zeroRates) {
        if (tenors == null || zeroRates == null) {
            throw new IllegalArgumentException("tenors and zeroRates are required");
        }
        if (tenors.length != zeroRates.length) {
            throw new IllegalArgumentException(
                    "tenors (" + tenors.length + ") and zeroRates (" + zeroRates.length + ") length mismatch");
        }
        if (tenors.length == 0) {
            throw new IllegalArgumentException("curve requires at least one pillar");
        }
        for (int i = 0; i < tenors.length; i++) {
            if (!Double.isFinite(tenors[i]) || tenors[i] <= 0.0) {
                throw new IllegalArgumentException("tenor " + i + " must be positive and finite: " + tenors[i]);
            }
            if (!Double.isFinite(zeroRates[i])) {
                throw new IllegalArgumentException("zero rate " + i + " must be finite: " + zeroRates[i]);
            }
            if (i > 0 && tenors[i] <= tenors[i - 1]) {
                throw new IllegalArgumentException("tenors must be strictly increasing at index " + i);
            }
        }

        this.tenors = tenors.clone();
        this.logDiscountFactors = new double[tenors.length];
        for (int i = 0; i < tenors.length; i++) {
            this.logDiscountFactors[i] = -zeroRates[i] * tenors[i];
        }
        this.firstRate = zeroRates[0];
        this.lastRate = zeroRates[zeroRates.length - 1];
    }

    @Override
    public double discountFactor(double years) {
        if (years < 0.0) {
            throw new IllegalArgumentException("cannot discount a negative tenor: " + years);
        }
        if (years == 0.0) {
            return 1.0;
        }
        if (years <= tenors[0]) {
            return Math.exp(-firstRate * years);
        }
        if (years >= tenors[tenors.length - 1]) {
            return Math.exp(-lastRate * years);
        }

        int idx = Arrays.binarySearch(tenors, years);
        if (idx >= 0) {
            return Math.exp(logDiscountFactors[idx]);
        }
        int hi = -idx - 1;
        int lo = hi - 1;
        double t0 = tenors[lo];
        double t1 = tenors[hi];
        double weight = (years - t0) / (t1 - t0);
        double logDf = logDiscountFactors[lo] + weight * (logDiscountFactors[hi] - logDiscountFactors[lo]);
        return Math.exp(logDf);
    }

    public int pillarCount() {
        return tenors.length;
    }
}
