package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * The coupon rate applicable to each accrual period of an instrument.
 *
 * <p>Modelled as a schedule rather than a scalar because a step-up note
 * changes its rate partway through its life, and a scalar cannot express
 * that. The ordinary fixed-rate bond is the single-step case, so both shapes
 * run through one code path and a fixed bond is not a special case bolted
 * onto a step-up implementation.
 *
 * <p>Sealed, so the compiler proves every dispatch over schedule kinds is
 * exhaustive. Contiguity of the steps is checked here; whether they span
 * exactly the instrument's life is checked by TermSheet, which is the only
 * party that knows the issue and maturity dates.
 */
public sealed interface CouponSchedule {

    double rateFor(LocalDate accrualStart);

    double initialRate();

    boolean isStepUp();

    void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate);

    double MAX_DECIMAL_RATE = 1.0;

    static CouponSchedule fixed(double rate) {
        return new Fixed(rate);
    }

    static CouponSchedule stepUp(List<Step> steps) {
        return new StepUp(steps);
    }

    static void requireDecimalRate(double rate) {
        if (rate > MAX_DECIMAL_RATE) {
            throw new IllegalArgumentException(
                    "coupon rate " + rate + " exceeds " + MAX_DECIMAL_RATE
                            + "; rates are decimal fractions, so 8 percent is 0.08 and not 8");
        }
    }

    record Step(LocalDate startDate, LocalDate endDate, double rate) {
        public Step {
            Objects.requireNonNull(startDate, "startDate");
            Objects.requireNonNull(endDate, "endDate");
            if (!endDate.isAfter(startDate)) {
                throw new IllegalArgumentException(
                        "coupon step endDate (" + endDate + ") must be after startDate (" + startDate + ")");
            }
            if (!Double.isFinite(rate) || rate < 0.0) {
                throw new IllegalArgumentException("coupon step rate must be finite and >= 0, got " + rate);
            }
            requireDecimalRate(rate);
        }
    }

    record Fixed(double rate) implements CouponSchedule {
        public Fixed {
            if (!Double.isFinite(rate)) {
                throw new IllegalArgumentException("coupon rate must be finite, got " + rate);
            }
            if (rate < 0.0) {
                throw new IllegalArgumentException("coupon rate must be >= 0, got " + rate);
            }
            requireDecimalRate(rate);
        }

        @Override
        public double rateFor(LocalDate accrualStart) {
            return rate;
        }

        @Override
        public double initialRate() {
            return rate;
        }

        @Override
        public boolean isStepUp() {
            return false;
        }

        @Override
        public void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate) {
        }
    }

    record StepUp(List<Step> steps) implements CouponSchedule {
        public StepUp {
            steps = List.copyOf(Objects.requireNonNull(steps, "steps"));
            if (steps.isEmpty()) {
                throw new IllegalArgumentException("a step-up schedule needs at least one step");
            }
            for (int i = 1; i < steps.size(); i++) {
                Step previous = steps.get(i - 1);
                Step next = steps.get(i);
                if (!previous.endDate().equals(next.startDate())) {
                    throw new IllegalArgumentException(
                            "coupon steps must be contiguous: step " + (i - 1) + " ends "
                                    + previous.endDate() + " but step " + i + " starts " + next.startDate());
                }
            }
        }

        @Override
        public double rateFor(LocalDate accrualStart) {
            Objects.requireNonNull(accrualStart, "accrualStart");
            Step last = steps.get(steps.size() - 1);
            if (!accrualStart.isBefore(last.endDate())) {
                return last.rate();
            }
            for (Step step : steps) {
                if (!accrualStart.isBefore(step.startDate()) && accrualStart.isBefore(step.endDate())) {
                    return step.rate();
                }
            }
            throw new IllegalStateException(
                    "no coupon step covers accrual start " + accrualStart
                            + "; schedule spans " + steps.get(0).startDate() + " to " + last.endDate());
        }

        @Override
        public double initialRate() {
            return steps.get(0).rate();
        }

        @Override
        public boolean isStepUp() {
            return steps.size() > 1;
        }

        @Override
        public void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate) {
            LocalDate start = steps.get(0).startDate();
            LocalDate end = steps.get(steps.size() - 1).endDate();
            if (!start.equals(issueDate)) {
                throw new IllegalArgumentException(
                        id + ": coupon schedule starts " + start + " but the instrument is issued " + issueDate);
            }
            if (!end.equals(maturityDate)) {
                throw new IllegalArgumentException(
                        id + ": coupon schedule ends " + end + " but the instrument matures " + maturityDate);
            }
        }
    }
}
