package com.yubi.bondengine.io;

import com.yubi.bondengine.domain.CashFlow;
import com.yubi.bondengine.domain.CurveValuation;
import com.yubi.bondengine.domain.PricingResult;
import com.yubi.bondengine.elasticity.DemandAnalysis;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Writes valuations as JSON.
 *
 * <p>Hand-rolled on purpose: a JSON library would be the engine's only
 * runtime dependency, and this is forty lines.
 *
 * <p>revenueMaximisingPrice is null where the demand model has no interior
 * optimum. Under constant elasticity revenue is monotone in price, so the
 * search returns whichever end of its bracket it was handed, and emitting
 * that boundary as a number would read like an answer. A consumer that only
 * looks at this field gets null rather than a fabricated price.
 *
 * <p>The demand block is emitted only when placement demand was supplied.
 * With no demand input the output is byte-identical to a run of this engine
 * before demand analysis existed, which is what lets one golden hash cover
 * both cases and makes an accidental change to the core valuation output
 * impossible to hide behind a new feature.
 *
 * <p>Every number is formatted with Locale.ROOT. That is not pedantry: under
 * a locale that uses a decimal comma, String.format emits 100,25 and the
 * output silently becomes unparseable on a reviewer's machine while
 * remaining perfectly valid on the author's. Locale is part of the
 * reproducibility surface.
 */
public final class JsonResultWriter {

    private static final String NUM = "%.10f";

    private JsonResultWriter() {
    }

    public static void write(Path path, List<PricingResult> results) {
        write(path, results, List.of());
    }

    public static void write(Path path, List<PricingResult> results, List<DemandAnalysis> demand) {
        write(path, results, demand, List.of());
    }

    public static void write(Path path, List<PricingResult> results, List<DemandAnalysis> demand,
                             List<CurveValuation> curve) {
        String json = render(results, demand, curve);
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + path, e);
        }
    }

    public static String render(List<PricingResult> results) {
        return render(results, List.of());
    }

    public static String render(List<PricingResult> results, List<DemandAnalysis> demand) {
        return render(results, demand, List.of());
    }

    public static String render(List<PricingResult> results, List<DemandAnalysis> demand,
                                List<CurveValuation> curve) {
        StringBuilder sb = new StringBuilder(1024 * results.size());
        sb.append("{\n  \"valuations\": [\n");
        for (int i = 0; i < results.size(); i++) {
            PricingResult r = results.get(i);
            sb.append("    {\n");
            field(sb, "bondId", r.bondId());
            field(sb, "valuationDate", r.valuationDate().toString());
            number(sb, "cleanPrice", r.cleanPrice());
            number(sb, "accruedInterest", r.accruedInterest());
            number(sb, "dirtyPrice", r.dirtyPrice());
            number(sb, "yieldToMaturity", r.yieldToMaturity());
            number(sb, "macaulayDuration", r.macaulayDuration());
            number(sb, "modifiedDuration", r.modifiedDuration());
            number(sb, "dv01", r.dv01());
            number(sb, "convexity", r.convexity());
            number(sb, "weightedAverageLife", r.weightedAverageLife());
            sb.append("      \"cashFlows\": [\n");
            List<CashFlow> flows = r.cashFlows();
            for (int k = 0; k < flows.size(); k++) {
                CashFlow cf = flows.get(k);
                sb.append("        {")
                        .append("\"paymentDate\": \"").append(cf.paymentDate()).append("\", ")
                        .append("\"accrualStart\": \"").append(cf.accrualStart()).append("\", ")
                        .append("\"accrualEnd\": \"").append(cf.accrualEnd()).append("\", ")
                        .append("\"coupon\": ").append(fmt(cf.couponAmount())).append(", ")
                        .append("\"principal\": ").append(fmt(cf.principalAmount())).append(", ")
                        .append("\"periodsFromSettle\": ").append(fmt(cf.periodsFromSettle())).append(", ")
                        .append("\"couponRate\": ").append(fmt(cf.couponRate())).append(", ")
                        .append("\"outstandingNotional\": ").append(fmt(cf.outstandingNotional()))
                        .append("}").append(k == flows.size() - 1 ? "\n" : ",\n");
            }
            sb.append("      ]\n");
            sb.append("    }").append(i == results.size() - 1 ? "\n" : ",\n");
        }
        if (demand.isEmpty() && curve.isEmpty()) {
            sb.append("  ]\n}\n");
            return sb.toString();
        }

        sb.append("  ],\n");
        if (demand.isEmpty()) {
            return appendCurve(sb, curve);
        }

        sb.append("  \"demand\": [\n");
        for (int i = 0; i < demand.size(); i++) {
            DemandAnalysis d = demand.get(i);
            sb.append("    {\n");
            field(sb, "bondId", d.bondId());
            field(sb, "model", d.model().name());
            number(sb, "offerPrice", d.offerPrice());
            number(sb, "baselineVolume", d.baselineVolume());
            number(sb, "elasticity", d.elasticity());
            number(sb, "revenueAtOffer", d.revenueAtOffer());
            flag(sb, "elastic", d.elastic());
            if (d.interiorRevenueOptimum()) {
                number(sb, "revenueMaximisingPrice", d.revenueMaximisingPrice());
            } else {
                sb.append("      \"revenueMaximisingPrice\": null,\n");
            }
            flag(sb, "interiorRevenueOptimum", d.interiorRevenueOptimum());
            field(sb, "revenueDirection", d.revenueDirection());
            sb.setLength(sb.length() - 2);
            sb.append("\n    }").append(i == demand.size() - 1 ? "\n" : ",\n");
        }
        if (curve.isEmpty()) {
            sb.append("  ]\n}\n");
            return sb.toString();
        }
        sb.append("  ],\n");
        return appendCurve(sb, curve);
    }

    private static String appendCurve(StringBuilder sb, List<CurveValuation> curve) {
        sb.append("  \"curve\": [\n");
        for (int i = 0; i < curve.size(); i++) {
            CurveValuation c = curve.get(i);
            sb.append("    {\n");
            field(sb, "bondId", c.bondId());
            field(sb, "currency", c.currency());
            field(sb, "curveAsOf", c.curveAsOf().toString());
            number(sb, "curveCleanPrice", c.curveCleanPrice());
            number(sb, "curveDirtyPrice", c.curveDirtyPrice());
            number(sb, "curveImpliedYield", c.curveImpliedYield());
            number(sb, "quotedCleanPrice", c.quotedCleanPrice());
            number(sb, "quotedDirtyPrice", c.quotedDirtyPrice());
            number(sb, "quotedYield", c.quotedYield());
            number(sb, "basisPer100", c.basisPer100());
            number(sb, "spreadBasisPoints", c.spreadBasisPoints());
            flag(sb, "quotedCheapToCurve", c.quotedCheapToCurve());
            sb.setLength(sb.length() - 2);
            sb.append("\n    }").append(i == curve.size() - 1 ? "\n" : ",\n");
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    private static void flag(StringBuilder sb, String name, boolean value) {
        sb.append("      \"").append(name).append("\": ").append(value).append(",\n");
    }

    private static void field(StringBuilder sb, String name, String value) {
        sb.append("      \"").append(name).append("\": \"").append(escape(value)).append("\",\n");
    }

    private static void number(StringBuilder sb, String name, double value) {
        sb.append("      \"").append(name).append("\": ").append(fmt(value)).append(",\n");
    }

    private static String fmt(double v) {
        if (!Double.isFinite(v)) {
            throw new IllegalArgumentException("refusing to emit non-finite value: " + v);
        }
        return String.format(Locale.ROOT, NUM, v);
    }

    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
