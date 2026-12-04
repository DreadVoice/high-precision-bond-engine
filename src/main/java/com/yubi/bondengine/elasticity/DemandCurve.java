package com.yubi.bondengine.elasticity;

/**
 * Investor demand as a function of the offered price.
 *
 * <p>This is the primary-market side of the problem statement. Valuation
 * says what an instrument is worth; elasticity says how much demand appears
 * if you offer it slightly cheaper. For a marketplace placing paper with
 * investors, the second question is the commercial one.
 */
public interface DemandCurve {

    double quantity(double price);

    default double analyticElasticity(double price) {
        return Double.NaN;
    }
}
