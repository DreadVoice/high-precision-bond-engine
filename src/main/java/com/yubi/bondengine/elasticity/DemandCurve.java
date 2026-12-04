package com.yubi.bondengine.elasticity;

public interface DemandCurve {

    double quantity(double price);

    default double analyticElasticity(double price) {
        return Double.NaN;
    }
}
