package com.yubi.bondengine.io;

import com.yubi.bondengine.elasticity.DemandSpec;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Loads per-instrument placement demand from CSV.
 *
 * <p>Required columns are bond_id, demand_model, price_elasticity_of_demand
 * and baseline_demand_volume. The column names match the fields published in
 * instrument data so a supplied file needs no renaming.
 *
 * <p>price_elasticity_of_demand is read in the published sign convention,
 * negative, because demand falls as price rises. The loader requires it to
 * be negative and stores the magnitude internally. Accepting either sign
 * would mean silently treating a data-entry error as an upward-sloping
 * demand curve, which is not a thing.
 *
 * <p>baseline_demand_volume is the quantity believed placeable at the
 * instrument's own valued clean price, which is the reference point the
 * curve is calibrated through. Stating that anchor matters: the same volume
 * against a different reference price is a different curve.
 */
public final class ElasticityCsvLoader {

    private ElasticityCsvLoader() {
    }

    public static Map<String, DemandSpec> load(Path path) {
        CsvTable table = CsvTable.read(path);
        Map<String, DemandSpec> out = new LinkedHashMap<>(table.rowCount());

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String bondId = row.string("bond_id");
            try {
                double signed = row.number("price_elasticity_of_demand");
                if (signed >= 0.0) {
                    throw new IllegalArgumentException(
                            "price_elasticity_of_demand must be negative in the published convention, got "
                                    + signed);
                }
                DemandSpec spec = new DemandSpec(
                        bondId,
                        DemandSpec.Model.of(row.string("demand_model")),
                        -signed,
                        row.number("baseline_demand_volume"));
                if (out.put(bondId, spec) != null) {
                    throw new IllegalArgumentException("duplicate demand row for '" + bondId + "'");
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(row.location() + ": " + e.getMessage(), e);
            }
        }

        if (out.isEmpty()) {
            throw new IllegalArgumentException(path + ": no demand rows found");
        }
        return Map.copyOf(out);
    }

    public static Map<String, DemandSpec> loadFor(Path path, Iterable<String> knownBondIds) {
        Map<String, DemandSpec> specs = load(path);
        for (String id : specs.keySet()) {
            boolean matched = false;
            for (String known : knownBondIds) {
                if (known.equals(id)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                throw new IllegalArgumentException(
                        path + ": demand data references unknown instrument '" + id + "'");
            }
        }
        return specs;
    }
}
