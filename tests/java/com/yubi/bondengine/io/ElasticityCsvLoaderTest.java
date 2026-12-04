package com.yubi.bondengine.io;

import com.yubi.bondengine.elasticity.DemandAnalysis;
import com.yubi.bondengine.elasticity.DemandSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loading supplied placement demand.
 *
 * <p>Column names match the fields published in instrument data, so the
 * benchmark file is the supplied values transcribed rather than reshaped.
 * The sign convention is the interesting rule: elasticity arrives negative,
 * as economists write it, and the loader requires that rather than accepting
 * either sign. A positive figure is a data-entry error, and the alternative
 * to refusing it is silently modelling demand that rises with price.
 */
class ElasticityCsvLoaderTest {

    private static final Path BENCHMARK = Path.of("tests", "resources", "benchmark", "elasticity.csv");

    @TempDir
    Path tmp;

    private Path write(String name, String... lines) throws IOException {
        Path p = tmp.resolve(name);
        Files.writeString(p, String.join(System.lineSeparator(), lines) + System.lineSeparator());
        return p;
    }

    @Test
    @DisplayName("the supplied benchmark demand values load with their published magnitudes")
    void benchmarkFileLoads() {
        Map<String, DemandSpec> specs = ElasticityCsvLoader.load(BENCHMARK);

        assertEquals(4, specs.size());
        assertEquals(1.45, specs.get("INE002A08534").elasticity(), 0.0);
        assertEquals(50_000_000.0, specs.get("INE002A08534").baselineVolume(), 0.0);
        assertEquals(0.85, specs.get("IN0020220151").elasticity(), 0.0);
        assertEquals(2_500_000_000.0, specs.get("IN0020220151").baselineVolume(), 0.0);
        assertEquals(2.10, specs.get("INE238A08468").elasticity(), 0.0);
        assertEquals(1.90, specs.get("INE115A07QW1").elasticity(), 0.0);

        for (DemandSpec spec : specs.values()) {
            assertEquals(DemandSpec.Model.CONSTANT_ELASTICITY, spec.model());
        }
    }

    @Test
    @DisplayName("the only inelastic supplied instrument is the sovereign, and it alone gains revenue on a price rise")
    void sovereignIsTheInelasticOne() {
        Map<String, DemandSpec> specs = ElasticityCsvLoader.load(BENCHMARK);

        DemandAnalysis goi = DemandAnalysis.of(specs.get("IN0020220151"), 100.674766);
        DemandAnalysis axis = DemandAnalysis.of(specs.get("INE238A08468"), 99.652620);

        assertFalse(goi.elastic(), "an 0.85 elasticity is inelastic");
        assertTrue(axis.elastic(), "a 2.10 elasticity is elastic");
        assertEquals("revenue rises as price rises", goi.revenueDirection());
        assertEquals("revenue rises as price falls", axis.revenueDirection());
    }

    @Test
    @DisplayName("a positive elasticity is refused rather than treated as upward-sloping demand")
    void positiveElasticityIsRefused() throws IOException {
        Path p = write("bad.csv",
                "bond_id,demand_model,price_elasticity_of_demand,baseline_demand_volume",
                "X,LINEAR,1.45,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ElasticityCsvLoader.load(p));
        assertTrue(e.getMessage().contains("negative in the published convention"), e.getMessage());
    }

    @Test
    @DisplayName("a missing demand_model column is refused rather than defaulted")
    void missingModelIsRefused() throws IOException {
        Path p = write("nomodel.csv",
                "bond_id,price_elasticity_of_demand,baseline_demand_volume",
                "X,-1.45,1000");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ElasticityCsvLoader.load(p));
        assertTrue(e.getMessage().contains("demand_model"), e.getMessage());
    }

    @Test
    @DisplayName("a duplicate row and an orphan instrument both fail loudly")
    void duplicateAndOrphanRowsAreRefused() throws IOException {
        Path duplicate = write("dup.csv",
                "bond_id,demand_model,price_elasticity_of_demand,baseline_demand_volume",
                "X,LINEAR,-1.45,1000",
                "X,LINEAR,-1.50,2000");
        assertThrows(IllegalArgumentException.class, () -> ElasticityCsvLoader.load(duplicate));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ElasticityCsvLoader.loadFor(BENCHMARK, List.of("SOMETHING-ELSE")));
        assertTrue(e.getMessage().contains("unknown instrument"), e.getMessage());
    }

    @Test
    @DisplayName("an empty demand file is refused rather than treated as no demand")
    void emptyFileIsRefused() throws IOException {
        Path p = write("empty.csv",
                "bond_id,demand_model,price_elasticity_of_demand,baseline_demand_volume");
        assertThrows(IllegalArgumentException.class, () -> ElasticityCsvLoader.load(p));
    }
}
