package rg.financialplanning.spending;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small RFC 4180 reader: quoted fields, doubled quotes, CRLF, a leading BOM. */
public final class Csv {

    private Csv() {}

    public static String text(byte[] content) {
        String s = new String(content, StandardCharsets.UTF_8);
        return s.startsWith("﻿") ? s.substring(1) : s;
    }

    public static List<String[]> rows(String text) {
        List<String[]> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (c == '\r') {
                // handled by the following \n
            } else if (c == '\n') {
                row.add(field.toString());
                field.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) out.add(row.toArray(new String[0]));
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            if (!(row.size() == 1 && row.get(0).isEmpty())) out.add(row.toArray(new String[0]));
        }
        return out;
    }

    /** The header row's names, trimmed, in order. */
    public static List<String> header(List<String[]> rows) {
        List<String> h = new ArrayList<>();
        if (rows.isEmpty()) return h;
        for (String s : rows.get(0)) h.add(s.trim());
        return h;
    }

    /** Rows after the header as name-to-value maps; short rows read as empty strings. */
    public static List<Map<String, String>> records(List<String[]> rows) {
        List<Map<String, String>> out = new ArrayList<>();
        List<String> header = header(rows);
        for (int r = 1; r < rows.size(); r++) {
            String[] row = rows.get(r);
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                m.put(header.get(i), i < row.length ? row[i].trim() : "");
            }
            out.add(m);
        }
        return out;
    }
}
