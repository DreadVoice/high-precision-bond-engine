package com.yubi.bondengine.batch;

import com.yubi.bondengine.domain.TermSheet;
import com.yubi.bondengine.pricing.BondPricer;

import java.time.LocalDate;
import java.util.List;

public final class BatchPricer {

    private BatchPricer() {
    }

    public static double[] priceVectorised(BondBatch batch, double[] yields) {
        requireMatchingLength(batch.size(), yields.length);

        final double[] amounts = batch.amounts();
        final double[] periods = batch.periodsFromSettle();
        final int[] offsets = batch.offsets();
        final int[] ppy = batch.periodsPerYear();
        final double[] faces = batch.faceValues();

        final int n = batch.size();
        double[] dirty = new double[n];

        for (int b = 0; b < n; b++) {
            final double growth = 1.0 + yields[b] / ppy[b];
            if (growth <= 0.0) {
                throw new ArithmeticException(
                        batch.id(b) + ": yield " + yields[b] + " is outside the discounting domain");
            }
            final double logGrowth = Math.log(growth);
            final int from = offsets[b];
            final int to = offsets[b + 1];

            double pv = 0.0;
            for (int k = from; k < to; k++) {

                pv += amounts[k] * Math.exp(-periods[k] * logGrowth);
            }
            dirty[b] = pv * 100.0 / faces[b];
        }
        return dirty;
    }

    public static double[] cleanPrices(BondBatch batch, double[] yields) {
        double[] dirty = priceVectorised(batch, yields);
        for (int i = 0; i < dirty.length; i++) {
            dirty[i] -= batch.accruedPer100(i);
        }
        return dirty;
    }

    public static double[] priceReference(List<TermSheet> termSheets, LocalDate settlement, double[] yields) {
        requireMatchingLength(termSheets.size(), yields.length);
        double[] dirty = new double[termSheets.size()];
        for (int i = 0; i < termSheets.size(); i++) {
            dirty[i] = BondPricer.dirtyPriceFromYield(termSheets.get(i), settlement, yields[i]);
        }
        return dirty;
    }

    private static void requireMatchingLength(int bonds, int yields) {
        if (bonds != yields) {
            throw new IllegalArgumentException("yield vector length " + yields + " != bond count " + bonds);
        }
    }
}
