package com.amilenafrica.icca.web;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Row helpers for the administration controllers. */
final class Sql {
    private Sql() {}

    /** Converts java.sql.Array columns to lists for JSON. */
    static List<Map<String, Object>> arrays(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> {
            Map<String, Object> out = new LinkedHashMap<>(row);
            out.replaceAll((k, v) -> {
                if (v instanceof java.sql.Array a) {
                    try { return Arrays.asList((Object[]) a.getArray()); } catch (java.sql.SQLException e) { return List.of(); }
                }
                return v;
            });
            return out;
        }).toList();
    }

    static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
