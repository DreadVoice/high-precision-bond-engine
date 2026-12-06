package com.yubi.bondengine.pricing;

import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.CashFlow;

import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * Inverts the price/yield relationship: given a dirty price, finds the yield
 * that reproduces it.
 *
 * <p>There is no closed form, so this is a root search, and two strategies
 * are combined deliberately. Newton converges quadratically using the
 * analytic derivative and resolves a typical bond in three or four
 * iterations, but it is not globally safe: on long-dated low-coupon bonds
 * priced far from par the first step can leave the domain entirely. Brent is
 * the fallback, and because present value is strictly decreasing in yield a
 * sign change can always be bracketed, after which convergence is
 * guaranteed.
 *
 * <p>Fast path first, guaranteed path always available. The solver never
 * returns an unconverged answer: it either meets the tolerance or throws.
 *
 * <p>The bracket is searched rather than assumed. An earlier version fixed
 * the lower bound at {@code -0.9 * m}, which is inside the mathematical
 * domain but not inside the representable one: a fifty-year monthly bond
 * discounted at that yield raises a growth factor of 0.1 to the power of
 * 600, which overflows to infinity, and the solver then refused a price it
 * could in fact have inverted. The bound walks out from zero in doubling
 * steps, clamped to the domain floor instead of allowed to overshoot it,
 * and where the floor itself is unrepresentable it bisects back to the last
 * yield whose present value is finite.
 *
 * <p>That clamp replaced a defect an external review found. Doubling alone
 * stepped from -0.64 to -1.28 on an annual-pay bond, left the domain, and
 * abandoned a bracket that existed between the two, so a yield the loader
 * accepts as input became unreachable while the documentation claimed the
 * search stopped at the last finite yield. It now does.
 *
 * <p>Newton converges on the size of its own step, in yield units, which is
 * the same quantity Brent's tolerance measures. It previously accepted on
 * the price residual instead, comparing a currency amount against a
 * dimensionless 1e-12, and that units mismatch had a measurable cost the
 * same review found: above a few thousand of face the residual cannot reach
 * 1e-12 in doubles at all, because the present value's own rounding noise is
 * larger than that, so the fast path stopped firing and every solve fell
 * through to Brent. Solve time spread 11x on notional alone, 3.5us at a face
 * of 100 against 33us at 100,000, for answers that were never wrong.
 */
public final class YieldSolver {

    public static final double DEFAULT_TOLERANCE = 1e-12;

    private static final int NEWTON_MAX_ITERATIONS = 50;
    private static final int BRENT_MAX_ITERATIONS = 200;
    private static final double BRENT_EPS = 1e-15;

    private YieldSolver() {
    }

    public static double solve(List<CashFlow> flows, int periodsPerYear, double targetDirtyPV) {
        return solve(flows, periodsPerYear, targetDirtyPV, StubDiscounting.COMPOUNDED);
    }

    public static double solve(List<CashFlow> flows, int periodsPerYear, double targetDirtyPV,
                               StubDiscounting stub) {
        if (!Double.isFinite(targetDirtyPV) || targetDirtyPV <= 0.0) {
            throw new IllegalArgumentException("target dirty price must be positive and finite, got " + targetDirtyPV);
        }

        DoubleUnaryOperator residual =
                y -> Discounting.presentValue(flows, y, periodsPerYear, stub) - targetDirtyPV;

        double newton = tryNewton(flows, periodsPerYear, residual, stub);
        if (!Double.isNaN(newton)) {
            return newton;
        }
        return brent(residual, bracket(residual, periodsPerYear), DEFAULT_TOLERANCE);
    }

    private static double tryNewton(List<CashFlow> flows, int m, DoubleUnaryOperator residual,
                                    StubDiscounting stub) {

        double y = 0.05;
        double domainFloor = -m * (1.0 - Discounting.MIN_GROWTH_FACTOR);

        for (int i = 0; i < NEWTON_MAX_ITERATIONS; i++) {
            double f = residual.applyAsDouble(y);
            if (!Double.isFinite(f)) {
                return Double.NaN;
            }
            double df = Discounting.presentValueDerivative(flows, y, m, stub);
            if (!Double.isFinite(df) || df == 0.0) {
                return Double.NaN;
            }
            double step = f / df;
            double next = y - step;
            if (!Double.isFinite(next) || next <= domainFloor) {
                return Double.NaN;
            }
            if (Math.abs(step) <= DEFAULT_TOLERANCE * Math.max(1.0, Math.abs(next))) {
                return next;
            }
            if (next == y) {
                return next;
            }
            y = next;
        }
        return Double.NaN;
    }

    private static double[] bracket(DoubleUnaryOperator f, int periodsPerYear) {
        double hi = 1.0;
        double fhi = f.applyAsDouble(hi);
        for (int i = 0; i < 60 && !(Double.isFinite(fhi) && fhi < 0.0); i++) {
            hi *= 2.0;
            fhi = f.applyAsDouble(hi);
        }
        if (!(Double.isFinite(fhi) && fhi < 0.0)) {
            throw new ArithmeticException(
                    "yield solver: could not bracket a root; the target price may be unreachable "
                            + "for these cash flows");
        }

        double flo = f.applyAsDouble(0.0);
        if (Double.isFinite(flo) && flo > 0.0) {
            return new double[]{0.0, hi};
        }

        double domainFloor = -periodsPerYear * (1.0 - Discounting.MIN_GROWTH_FACTOR);
        double lastFinite = 0.0;
        double span = 0.01;
        boolean floorProbed = false;
        for (int i = 0; i < 80 && !floorProbed; i++) {
            double candidate = -span;
            if (!(candidate > domainFloor)) {
                candidate = Math.nextUp(domainFloor);
                floorProbed = true;
            }
            double fc = f.applyAsDouble(candidate);
            if (!Double.isFinite(fc)) {
                candidate = lastFiniteYield(f, lastFinite, candidate);
                fc = f.applyAsDouble(candidate);
                floorProbed = true;
            }
            if (Double.isFinite(fc) && fc > 0.0) {
                return new double[]{candidate, hi};
            }
            lastFinite = candidate;
            span *= 2.0;
        }
        throw new ArithmeticException(
                "yield solver: could not bracket a root; the target price may be unreachable for these cash flows");
    }

    private static double lastFiniteYield(DoubleUnaryOperator f, double finite, double nonFinite) {
        double good = finite;
        double bad = nonFinite;
        for (int i = 0; i < 100; i++) {
            double mid = 0.5 * (good + bad);
            if (mid == good || mid == bad) {
                break;
            }
            if (Double.isFinite(f.applyAsDouble(mid))) {
                good = mid;
            } else {
                bad = mid;
            }
        }
        return good;
    }

    static double brent(DoubleUnaryOperator f, double[] bracket, double tol) {
        double a = bracket[0];
        double b = bracket[1];
        double fa = f.applyAsDouble(a);
        double fb = f.applyAsDouble(b);

        if (Math.signum(fa) == Math.signum(fb)) {
            throw new ArithmeticException("Brent: root is not bracketed by [" + a + ", " + b + "]");
        }

        double c = b;
        double fc = fb;
        double d = 0.0;
        double e = 0.0;

        for (int iter = 0; iter < BRENT_MAX_ITERATIONS; iter++) {
            if (Math.signum(fb) == Math.signum(fc)) {
                c = a;
                fc = fa;
                e = b - a;
                d = e;
            }
            if (Math.abs(fc) < Math.abs(fb)) {
                a = b; b = c; c = a;
                fa = fb; fb = fc; fc = fa;
            }
            double tol1 = 2.0 * BRENT_EPS * Math.abs(b) + 0.5 * tol;
            double xm = 0.5 * (c - b);
            if (Math.abs(xm) <= tol1 || fb == 0.0) {
                return b;
            }
            if (Math.abs(e) >= tol1 && Math.abs(fa) > Math.abs(fb)) {
                double s = fb / fa;
                double p;
                double q;
                if (a == c) {
                    p = 2.0 * xm * s;
                    q = 1.0 - s;
                } else {
                    double qq = fa / fc;
                    double r = fb / fc;
                    p = s * (2.0 * xm * qq * (qq - r) - (b - a) * (r - 1.0));
                    q = (qq - 1.0) * (r - 1.0) * (s - 1.0);
                }
                if (p > 0.0) {
                    q = -q;
                }
                p = Math.abs(p);
                double min1 = 3.0 * xm * q - Math.abs(tol1 * q);
                double min2 = Math.abs(e * q);
                if (2.0 * p < Math.min(min1, min2)) {
                    e = d;
                    d = p / q;
                } else {
                    d = xm;
                    e = d;
                }
            } else {
                d = xm;
                e = d;
            }
            a = b;
            fa = fb;
            b += Math.abs(d) > tol1 ? d : Math.copySign(tol1, xm);
            fb = f.applyAsDouble(b);
        }
        throw new ArithmeticException("Brent: failed to converge in " + BRENT_MAX_ITERATIONS + " iterations");
    }
}
