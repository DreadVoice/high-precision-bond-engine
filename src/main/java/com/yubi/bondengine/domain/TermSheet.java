package com.yubi.bondengine.domain;

import com.yubi.bondengine.conventions.BusinessDayConvention;
import com.yubi.bondengine.conventions.DayCount;
import com.yubi.bondengine.conventions.Frequency;
import com.yubi.bondengine.conventions.StubDiscounting;

import java.time.LocalDate;
import java.util.Objects;

/**
 * The contractual definition of a fixed-income instrument.
 *
 * <p>Immutable, and validated in the compact constructor. This is a design
 * choice rather than defensive habit: it makes the existence of a TermSheet
 * equivalent to its internal consistency, which promotes a whole class of
 * edge conditions from runtime checks that might not fire into invariants
 * the type system guarantees. No downstream component re-validates.
 *
 * <p>The coupon is a {@link CouponSchedule} and the principal repayment an
 * {@link AmortizationSchedule}, so a plain fixed-rate bullet bond, a step-up
 * note and an amortizing issue are the same shape of data rather than three
 * code paths. The convenience constructor that takes a scalar rate builds the
 * single-step, bullet case.
 *
 * <p>{@link StubDiscounting} carries the one convention that cannot be
 * inferred from the dates: whether the fractional first period compounds. It
 * defaults to COMPOUNDED, so every constructor that predates it is unchanged
 * in behaviour.
 */
public record TermSheet(
        String id,
        LocalDate issueDate,
        LocalDate maturityDate,
        CouponSchedule couponSchedule,
        Frequency frequency,
        DayCount dayCount,
        double faceValue,
        LocalDate firstCouponDate,
        LocalDate penultimateCouponDate,
        BusinessDayConvention businessDayConvention,
        boolean endOfMonth,
        AmortizationSchedule amortization,
        StubDiscounting stubDiscounting
) {

    public TermSheet {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("term sheet id must not be blank");
        }
        Objects.requireNonNull(issueDate, "issueDate");
        Objects.requireNonNull(maturityDate, "maturityDate");
        Objects.requireNonNull(couponSchedule, "couponSchedule");
        Objects.requireNonNull(frequency, "frequency");
        Objects.requireNonNull(dayCount, "dayCount");
        Objects.requireNonNull(businessDayConvention, "businessDayConvention");
        Objects.requireNonNull(amortization, "amortization");
        Objects.requireNonNull(stubDiscounting, "stubDiscounting");

        if (!maturityDate.isAfter(issueDate)) {
            throw new IllegalArgumentException(
                    id + ": maturityDate (" + maturityDate + ") must be after issueDate (" + issueDate + ")");
        }
        if (!Double.isFinite(faceValue) || faceValue <= 0.0) {
            throw new IllegalArgumentException(id + ": faceValue must be positive and finite, got " + faceValue);
        }
        couponSchedule.validateSpan(id, issueDate, maturityDate);
        amortization.validateSpan(id, issueDate, maturityDate);

        double initialRate = couponSchedule.initialRate();
        if (frequency.isZeroCoupon() && initialRate != 0.0) {
            throw new IllegalArgumentException(
                    id + ": ZERO frequency requires a zero coupon rate, got " + initialRate);
        }
        if (!frequency.isZeroCoupon() && initialRate == 0.0 && !couponSchedule.isStepUp()) {
            throw new IllegalArgumentException(
                    id + ": zero coupon rate requires Frequency.ZERO, got " + frequency);
        }
        if (frequency.isZeroCoupon() && amortization.isAmortizing()) {
            throw new IllegalArgumentException(
                    id + ": a zero-coupon instrument cannot carry an amortization schedule");
        }
        if (frequency.isZeroCoupon() && stubDiscounting.isSimple()) {
            throw new IllegalArgumentException(
                    id + ": SIMPLE stub discounting needs a coupon period to be a fraction of; "
                            + "a zero-coupon instrument has none");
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

    public TermSheet(String id,
                     LocalDate issueDate,
                     LocalDate maturityDate,
                     double couponRate,
                     Frequency frequency,
                     DayCount dayCount,
                     double faceValue,
                     LocalDate firstCouponDate,
                     LocalDate penultimateCouponDate,
                     BusinessDayConvention businessDayConvention,
                     boolean endOfMonth) {
        this(id, issueDate, maturityDate, CouponSchedule.fixed(couponRate), frequency, dayCount,
                faceValue, firstCouponDate, penultimateCouponDate, businessDayConvention, endOfMonth,
                AmortizationSchedule.none(), StubDiscounting.COMPOUNDED);
    }

    public TermSheet(String id,
                     LocalDate issueDate,
                     LocalDate maturityDate,
                     CouponSchedule couponSchedule,
                     Frequency frequency,
                     DayCount dayCount,
                     double faceValue,
                     LocalDate firstCouponDate,
                     LocalDate penultimateCouponDate,
                     BusinessDayConvention businessDayConvention,
                     boolean endOfMonth,
                     AmortizationSchedule amortization) {
        this(id, issueDate, maturityDate, couponSchedule, frequency, dayCount, faceValue,
                firstCouponDate, penultimateCouponDate, businessDayConvention, endOfMonth,
                amortization, StubDiscounting.COMPOUNDED);
    }

    public double initialCouponRate() {
        return couponSchedule.initialRate();
    }

    public double couponRateFor(LocalDate accrualStart) {
        return couponSchedule.rateFor(accrualStart);
    }

    public double outstandingNotionalAt(LocalDate date) {
        return faceValue * amortization.outstandingFractionAt(date);
    }

    public TermSheet withCouponSchedule(CouponSchedule schedule) {
        return new TermSheet(id, issueDate, maturityDate, schedule, frequency, dayCount, faceValue,
                firstCouponDate, penultimateCouponDate, businessDayConvention, endOfMonth, amortization,
                stubDiscounting);
    }

    public TermSheet withAmortization(AmortizationSchedule schedule) {
        return new TermSheet(id, issueDate, maturityDate, couponSchedule, frequency, dayCount, faceValue,
                firstCouponDate, penultimateCouponDate, businessDayConvention, endOfMonth, schedule,
                stubDiscounting);
    }

    public TermSheet withStubDiscounting(StubDiscounting stub) {
        return new TermSheet(id, issueDate, maturityDate, couponSchedule, frequency, dayCount, faceValue,
                firstCouponDate, penultimateCouponDate, businessDayConvention, endOfMonth, amortization,
                stub);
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
