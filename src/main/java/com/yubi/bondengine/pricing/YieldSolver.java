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
 * could in fact have inverted. The bound now walks out from zero and stops
 * at the last yield whose present value is still finite, so the bracket
 * covers everything the arithmetic can actually reach.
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
            if (Math.abs(f) <= DEFAULT_TOLERANCE) {
                return y;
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
            if (Math.abs(next - y) < 1e-16) {
                return Math.abs(residual.applyAsDouble(next)) <= DEFAULT_TOLERANCE ? next : Double.NaN;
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
        double span = 0.01;
        for (int i = 0; i < 60 && -span > domainFloor; i++) {
            double candidate = -span;
            double fc = f.applyAsDouble(candidate);
            if (!Double.isFinite(fc)) {
                break;
            }
            if (fc > 0.0) {
                return new double[]{candidate, hi};
            }
            span *= 2.0;
        }
        throw new ArithmeticException(
                "yield solver: could not bracket a root; the target price may be unreachable for these cash flows");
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
