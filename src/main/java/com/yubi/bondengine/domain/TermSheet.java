package com.yubi.bondengine.domain;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;

import java.time.LocalDate;
import java.util.Objects;

public record TermSheet(
        String id,
        LocalDate issueDate,
        LocalDate maturityDate,
        double couponRate,
        Frequency frequency,
        DayCount dayCount,
        double faceValue,
        LocalDate firstCouponDate,
        LocalDate penultimateCouponDate,
        BusinessDayConvention businessDayConvention,
        boolean endOfMonth
) {

    public TermSheet {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("term sheet id must not be blank");
        }
        Objects.requireNonNull(issueDate, "issueDate");
        Objects.requireNonNull(maturityDate, "maturityDate");
        Objects.requireNonNull(frequency, "frequency");
        Objects.requireNonNull(dayCount, "dayCount");
        Objects.requireNonNull(businessDayConvention, "businessDayConvention");

        if (!maturityDate.isAfter(issueDate)) {
            throw new IllegalArgumentException(
                    id + ": maturityDate (" + maturityDate + ") must be after issueDate (" + issueDate + ")");
        }
        if (!Double.isFinite(couponRate)) {
            throw new IllegalArgumentException(id + ": couponRate must be finite, got " + couponRate);
        }
        if (couponRate < 0.0) {
            throw new IllegalArgumentException(id + ": couponRate must be >= 0, got " + couponRate);
        }
        if (!Double.isFinite(faceValue) || faceValue <= 0.0) {
            throw new IllegalArgumentException(id + ": faceValue must be positive and finite, got " + faceValue);
        }
        if (frequency.isZeroCoupon() && couponRate != 0.0) {
            throw new IllegalArgumentException(
                    id + ": ZERO frequency requires a zero coupon rate, got " + couponRate);
        }
        if (!frequency.isZeroCoupon() && couponRate == 0.0) {
            throw new IllegalArgumentException(
                    id + ": zero coupon rate requires Frequency.ZERO, got " + frequency);
        }
        if (firstCouponDate != null) {
            if (!firstCouponDate.isAfter(issueDate)) {
                throw new IllegalArgumentException(id + ": firstCouponDate must be after issueDate");
            }
            if (firstCouponDate.isAfter(maturityDate)) {
                throw new IllegalArgumentException(id + ": firstCouponDate must not be after maturityDate");
            }
        }
        if (penultimateCouponDate != null) {
            if (!penultimateCouponDate.isBefore(maturityDate)) {
                throw new IllegalArgumentException(id + ": penultimateCouponDate must be before maturityDate");
            }
            if (!penultimateCouponDate.isAfter(issueDate)) {
                throw new IllegalArgumentException(id + ": penultimateCouponDate must be after issueDate");
            }
        }
        if (firstCouponDate != null && penultimateCouponDate != null
                && firstCouponDate.isAfter(penultimateCouponDate)) {
            throw new IllegalArgumentException(
                    id + ": firstCouponDate must not be after penultimateCouponDate");
        }
    }

    public double couponAmount() {
        if (frequency.isZeroCoupon()) {
            return 0.0;
        }
        return faceValue * couponRate / frequency.periodsPerYear();
    }

    public static TermSheet regular(String id,
                                    LocalDate issueDate,
                                    LocalDate maturityDate,
                                    double couponRate,
                                    Frequency frequency,
                                    DayCount dayCount,
                                    double faceValue) {
        return new TermSheet(id, issueDate, maturityDate, couponRate, frequency, dayCount,
                faceValue, null, null, BusinessDayConvention.NONE, false);
    }

    public static TermSheet zeroCoupon(String id,
                                       LocalDate issueDate,
                                       LocalDate maturityDate,
                                       DayCount dayCount,
                                       double faceValue) {
        return new TermSheet(id, issueDate, maturityDate, 0.0, Frequency.ZERO, dayCount,
                faceValue, null, null, BusinessDayConvention.NONE, false);
    }
}
