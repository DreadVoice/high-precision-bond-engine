package com.yubi.bondengine.curves;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * A term structure of discount factors.
 *
 * <p>Pricing off a single yield is the market quoting convention; pricing
 * off a curve is what a risk system actually does, because lending for six
 * months and lending for ten years are not the same trade. Both paths exist
 * in this engine behind their own entry points.
 */
public interface DiscountCurve {

    double discountFactor(double years);

    static double yearsBetween(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to) / 365.0;
    }
}
