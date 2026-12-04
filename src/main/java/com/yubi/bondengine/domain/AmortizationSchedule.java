package com.yubi.bondengine.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * How principal is repaid over the life of an instrument.
 *
 * <p>A bullet bond repays everything at maturity. An amortizing bond repays
 * in tranches, and that has a consequence which is easy to get wrong: once a
 * tranche is repaid the outstanding notional falls, so every later coupon is
 * computed on the reduced balance rather than on face value. Treating
 * amortization as a schedule of its own keeps that balance explicit instead
 * of implied by a cash-flow loop.
 *
 * <p>The invariants enforced here are the ones that make the arithmetic
 * trustworthy: tranche fractions are positive, dates strictly increase, the
 * fractions sum to exactly one within floating-point tolerance, and the
 * final tranche falls on the maturity date so no principal survives the
 * instrument.
 */
public sealed interface AmortizationSchedule {

    double TOLERANCE = 1e-12;

    double outstandingFractionAt(LocalDate date);

    double principalFractionDueIn(LocalDate exclusiveStart, LocalDate inclusiveEnd);

    boolean isAmortizing();

    void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate);

    static AmortizationSchedule none() {
        return new None();
    }

    static AmortizationSchedule tranches(List<Tranche> tranches) {
        return new Tranches(tranches);
    }

    record Tranche(LocalDate date, double principalFraction) {
        public Tranche {
            Objects.requireNonNull(date, "date");
            if (!Double.isFinite(principalFraction) || principalFraction <= 0.0 || principalFraction > 1.0) {
                throw new IllegalArgumentException(
                        "principal fraction must lie in (0, 1], got " + principalFraction);
            }
        }
    }

    record None() implements AmortizationSchedule {

        @Override
        public double outstandingFractionAt(LocalDate date) {
            return 1.0;
        }

        @Override
        public double principalFractionDueIn(LocalDate exclusiveStart, LocalDate inclusiveEnd) {
            return 0.0;
        }

        @Override
        public boolean isAmortizing() {
            return false;
        }

        @Override
        public void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate) {
        }
    }

    record Tranches(List<Tranche> tranches) implements AmortizationSchedule {
        public Tranches {
            tranches = List.copyOf(Objects.requireNonNull(tranches, "tranches"));
            if (tranches.isEmpty()) {
                throw new IllegalArgumentException("an amortization schedule needs at least one tranche");
            }
            double sum = 0.0;
            for (int i = 0; i < tranches.size(); i++) {
                if (i > 0 && !tranches.get(i).date().isAfter(tranches.get(i - 1).date())) {
                    throw new IllegalArgumentException(
                            "amortization dates must strictly increase, but " + tranches.get(i).date()
                                    + " does not follow " + tranches.get(i - 1).date());
                }
                sum += tranches.get(i).principalFraction();
            }
            if (Math.abs(sum - 1.0) > TOLERANCE) {
                throw new IllegalArgumentException(
                        "amortization fractions must sum to exactly 1, got " + sum);
            }
        }

        @Override
        public double outstandingFractionAt(LocalDate date) {
            Objects.requireNonNull(date, "date");
            double repaid = 0.0;
            for (Tranche tranche : tranches) {
                if (!tranche.date().isAfter(date)) {
                    repaid += tranche.principalFraction();
                }
            }
            return Math.max(0.0, 1.0 - repaid);
        }

        @Override
        public double principalFractionDueIn(LocalDate exclusiveStart, LocalDate inclusiveEnd) {
            Objects.requireNonNull(exclusiveStart, "exclusiveStart");
            Objects.requireNonNull(inclusiveEnd, "inclusiveEnd");
            double due = 0.0;
            for (Tranche tranche : tranches) {
                if (tranche.date().isAfter(exclusiveStart) && !tranche.date().isAfter(inclusiveEnd)) {
                    due += tranche.principalFraction();
                }
            }
            return due;
        }

        @Override
        public boolean isAmortizing() {
            return true;
        }

        @Override
        public void validateSpan(String id, LocalDate issueDate, LocalDate maturityDate) {
            for (Tranche tranche : tranches) {
                if (!tranche.date().isAfter(issueDate)) {
                    throw new IllegalArgumentException(
                            id + ": amortization date " + tranche.date()
                                    + " must be after the issue date " + issueDate);
                }
                if (tranche.date().isAfter(maturityDate)) {
                    throw new IllegalArgumentException(
                            id + ": amortization date " + tranche.date()
                                    + " falls after maturity " + maturityDate);
                }
            }
            LocalDate finalDate = tranches.get(tranches.size() - 1).date();
            if (!finalDate.equals(maturityDate)) {
                throw new IllegalArgumentException(
                        id + ": the final amortization tranche must fall on the maturity date "
                                + maturityDate + ", but falls on " + finalDate);
            }
        }
    }
}
