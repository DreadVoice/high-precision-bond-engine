package com.yubi.bondengine.io;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads market quotes from CSV.
 *
 * <p>Required columns are bond_id, quote_type and quote_value. quote_type is
 * YIELD or CLEAN_PRICE; yields are decimal fractions, clean prices are per
 * 100 of face.
 *
 * <p>Returns a LinkedHashMap rather than a HashMap: iteration order reaches
 * the output files, and hash order is not a stable contract across JDK
 * versions. Deterministic output is a stated invariant, so every map on an
 * output path is insertion-ordered.
 */
public final class MarketDataCsvLoader {

    private MarketDataCsvLoader() {
    }

    public static Map<String, MarketQuote> load(Path path) {
        CsvTable table = CsvTable.read(path);
        Map<String, MarketQuote> out = new LinkedHashMap<>();

        for (int i = 0; i < table.rowCount(); i++) {
            CsvTable.Row row = table.row(i);
            String bondId = row.string("bond_id");
            MarketQuote quote;
            try {
                quote = new MarketQuote(
                        bondId,
                        MarketQuote.QuoteType.of(row.string("quote_type")),
                        row.number("quote_value"));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(row.location() + ": " + e.getMessage(), e);
            }
            if (out.put(bondId, quote) != null) {
                throw new IllegalArgumentException(row.location() + ": duplicate quote for '" + bondId + "'");
            }
        }

        if (out.isEmpty()) {
            throw new IllegalArgumentException(path + ": no market quotes found");
        }
        return out;
    }

    public static List<MarketQuote> loadList(Path path) {
        return List.copyOf(new ArrayList<>(load(path).values()));
    }
}
