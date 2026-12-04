package com.yubi.bondengine.conventions;

/**
 * Coupon payment frequency.
 *
 * <p>ZERO models a zero-coupon instrument explicitly rather than as a
 * special case scattered through the pricer.
 */
public enum Frequency {
    ZERO(0),
    ANNUAL(1),
    SEMI_ANNUAL(2),
    QUARTERLY(4),
    MONTHLY(12);

    private final int periodsPerYear;

    Frequency(int periodsPerYear) {
        this.periodsPerYear = periodsPerYear;
    }

    public int periodsPerYear() {
        return periodsPerYear;
    }

    public int monthsPerPeriod() {
        if (this == ZERO) {
            throw new IllegalStateException("ZERO frequency has no periodic schedule");
        }
        return 12 / periodsPerYear;
    }

    public boolean isZeroCoupon() {
        return this == ZERO;
    }

    public static Frequency of(String code) {
        String c = code == null ? "" : code.trim().toUpperCase();
        return switch (c) {
            case "0", "ZERO", "ZEROCOUPON", "ZERO_COUPON" -> ZERO;
            case "1", "ANNUAL", "A" -> ANNUAL;
            case "2", "SEMI_ANNUAL", "SEMIANNUAL", "SEMI", "S" -> SEMI_ANNUAL;
            case "4", "QUARTERLY", "Q" -> QUARTERLY;
            case "12", "MONTHLY", "M" -> MONTHLY;
            default -> throw new IllegalArgumentException("Unknown frequency: " + code);
        };
    }
}
