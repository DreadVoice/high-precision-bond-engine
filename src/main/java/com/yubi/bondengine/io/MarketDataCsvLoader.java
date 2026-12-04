package com.yubi.bondengine.io;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
