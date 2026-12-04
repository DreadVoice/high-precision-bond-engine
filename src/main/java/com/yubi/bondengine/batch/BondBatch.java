package com.yubi.bondengine.batch;

import com.yubi.bondengine.conventions.HolidayCalendar;
import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.CashFlowBuilder;

import java.time.LocalDate;
import java.util.List;

public final class BondBatch {

    private final String[] ids;
    private final double[] amounts;
    private final double[] periodsFromSettle;
    private final int[] offsets;
    private final int[] periodsPerYear;
    private final double[] faceValues;
    private final double[] accruedPer100;

    private BondBatch(String[] ids, double[] amounts, double[] periodsFromSettle, int[] offsets,
                      int[] periodsPerYear, double[] faceValues, double[] accruedPer100) {
        this.ids = ids;
        this.amounts = amounts;
        this.periodsFromSettle = periodsFromSettle;
        this.offsets = offsets;
        this.periodsPerYear = periodsPerYear;
        this.faceValues = faceValues;
        this.accruedPer100 = accruedPer100;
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

        return new BondBatch(ids, amounts, periods, offsets, ppy, faces, accrued);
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
}
