package com.yubi.bondengine.curves;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public interface DiscountCurve {

    double discountFactor(double years);

    static double yearsBetween(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to) / 365.0;
    }
}
