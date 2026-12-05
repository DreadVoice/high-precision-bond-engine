package com.yubi.bondengine.batch;

import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.conventions.StubDiscounting;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.CashFlowBuilder;

import java.time.LocalDate;
import java.util.List;

/**
 * A portfolio flattened into primitive arrays for repricing at scale.
 *
 * <p>This is a struct-of-arrays layout, and the shape is the whole point.
 * The obvious design walks a pointer graph per bond, touches a cold cache
 * line per cash flow, and allocates on every valuation. Market data ticks do
 * not reprice one bond; they reprice the whole book. So cash flows from
 * every instrument live in two contiguous double arrays with an offset
 * index, which turns the hot loop into a sequential scan the JIT can unroll
 * and the prefetcher can predict.
 *
 * <p>Built once per settlement date, then repriced many times against
 * different yield vectors. Schedule generation and day-count work happen at
 * construction, never in the hot loop.
 *
 * <p>Each bond's stub discounting convention is carried alongside, because
 * the fast path and the per-bond reference path have to price the same
 * instrument identically or the equivalence test that justifies the fast
 * path is measuring nothing. The convention applies as a scalar correction
 * per bond rather than inside the cash-flow scan, so the hot loop is
 * unchanged.
 */
public final class BondBatch {

    private final String[] ids;
    private final double[] amounts;
    private final double[] periodsFromSettle;
    private final int[] offsets;
    private final int[] periodsPerYear;
    private final double[] faceValues;
    private final double[] accruedPer100;
    private final boolean[] simpleStub;

    private BondBatch(String[] ids, double[] amounts, double[] periodsFromSettle, int[] offsets,
                      int[] periodsPerYear, double[] faceValues, double[] accruedPer100,
                      boolean[] simpleStub) {
        this.ids = ids;
        this.amounts = amounts;
        this.periodsFromSettle = periodsFromSettle;
        this.offsets = offsets;
        this.periodsPerYear = periodsPerYear;
        this.faceValues = faceValues;
        this.accruedPer100 = accruedPer100;
        this.simpleStub = simpleStub;
    }

    public static BondBatch of(List<TermSheet> termSheets, LocalDate settlement) {
        return of(termSheets, settlement, HolidayCalendar.weekendsOnly());
    }

    public static BondBatch of(List<TermSheet> termSheets, LocalDate settlement, HolidayCalendar calendar) {
        if (termSheets == null || termSheets.isEmpty()) {
            throw new IllegalArgumentException("batch requires at least one term sheet");
        }
        int n = termSheets.size();
        String[] ids = new String[n];
        int[] offsets = new int[n + 1];
        int[] ppy = new int[n];
        double[] faces = new double[n];
        double[] accrued = new double[n];
        boolean[] simple = new boolean[n];

        List<CashFlowBuilder.Flows> built = new java.util.ArrayList<>(n);
        int total = 0;
        for (int i = 0; i < n; i++) {
            TermSheet ts = termSheets.get(i);
            CashFlowBuilder.Flows f = CashFlowBuilder.build(ts, settlement, calendar);
            built.add(f);
            ids[i] = ts.id();
            ppy[i] = f.periodsPerYear();
            faces[i] = ts.faceValue();
            accrued[i] = f.accruedInterest() * 100.0 / ts.faceValue();
            simple[i] = ts.stubDiscounting() == StubDiscounting.SIMPLE;
            offsets[i] = total;
            total += f.flows().size();
        }
        offsets[n] = total;

        double[] amounts = new double[total];
        double[] periods = new double[total];
        int k = 0;
        for (CashFlowBuilder.Flows f : built) {
            for (CashFlow cf : f.flows()) {
                amounts[k] = cf.totalAmount();
                periods[k] = cf.periodsFromSettle();
                k++;
            }
        }

        return new BondBatch(ids, amounts, periods, offsets, ppy, faces, accrued, simple);
    }

    public int size() {
        return ids.length;
    }

    public int cashFlowCount() {
        return amounts.length;
    }

    public String id(int i) {
        return ids[i];
    }

    public double accruedPer100(int i) {
        return accruedPer100[i];
    }

    double[] amounts() { return amounts; }
    double[] periodsFromSettle() { return periodsFromSettle; }
    int[] offsets() { return offsets; }
    int[] periodsPerYear() { return periodsPerYear; }
    double[] faceValues() { return faceValues; }
    boolean[] simpleStub() { return simpleStub; }
}
