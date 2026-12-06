package rg.financialplanning.life;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the yearly values out of an illustration's text, pasted or extracted
 * from its PDF. Two shapes are understood. A Northwestern Mutual inforce
 * illustration lays each row out as policy year ("2026-27"), age, net cash
 * flow, cumulative cash flow, guaranteed death benefit, guaranteed accumulated
 * value, then the current-scale death benefit, dividend, increase and
 * accumulated value; the current-scale columns are taken and the policy year
 * is the calendar year it starts in, since the anniversary falls in January.
 * A plain table of "year  cash value  death benefit" per line is read as is.
 */
public final class IllustrationParser {

    private static final Pattern POLICY_YEAR = Pattern.compile("^(20\\d\\d)-\\d\\d$");
    private static final Pattern NUMBER = Pattern.compile("^-?[\\d,]+(\\.\\d+)?$");
    private static final Pattern PLAIN_ROW = Pattern.compile(
            "^\\s*(20\\d\\d)\\s*[\\t,;|]?\\s*\\$?(-?[\\d,]+(?:\\.\\d+)?)\\s*[\\t,;|]?\\s*\\$?(-?[\\d,]+(?:\\.\\d+)?)\\s*$");

    private IllustrationParser() {}

    public static List<LifeForecast.Year> parse(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<LifeForecast.Year> plain = parsePlain(text);
        List<LifeForecast.Year> tokens = parseTokens(text);
        return tokens.size() >= plain.size() ? tokens : plain;
    }

    private static List<LifeForecast.Year> parsePlain(String text) {
        Map<Integer, LifeForecast.Year> out = new LinkedHashMap<>();
        for (String line : text.split("\\r?\\n")) {
            Matcher m = PLAIN_ROW.matcher(line);
            if (!m.matches()) continue;
            int year = Integer.parseInt(m.group(1));
            out.put(year, new LifeForecast.Year(year, number(m.group(2)), number(m.group(3))));
        }
        return new ArrayList<>(out.values());
    }

    /** The illustration's layout once the PDF's cells are split into tokens, one per line or per whitespace run. */
    private static List<LifeForecast.Year> parseTokens(String text) {
        List<String> toks = new ArrayList<>();
        for (String t : text.split("\\s+")) if (!t.isEmpty()) toks.add(t);
        Map<Integer, LifeForecast.Year> out = new LinkedHashMap<>();
        for (int i = 0; i < toks.size(); i++) {
            Matcher m = POLICY_YEAR.matcher(toks.get(i));
            if (!m.matches()) continue;
            int year = Integer.parseInt(m.group(1));
            // Up to nine value cells follow; a dash stands for an empty cell.
            List<Double> cells = new ArrayList<>();
            int j = i + 1;
            while (j < toks.size() && cells.size() < 9) {
                String t = toks.get(j);
                if (POLICY_YEAR.matcher(t).matches()) break;
                if (isDash(t)) cells.add(0.0);
                else if (NUMBER.matcher(t).matches()) cells.add(number(t));
                else break;
                j++;
            }
            // Current scale: death benefit is cell 6 and accumulated value cell 9 (1-based, after age).
            if (cells.size() >= 9) {
                out.put(year, new LifeForecast.Year(year, cells.get(8), cells.get(5)));
            }
            i = j - 1;
        }
        return new ArrayList<>(out.values());
    }

    private static boolean isDash(String t) {
        return t.equals("-") || t.equals("—") || t.equals("–") || t.equals("�");
    }

    private static double number(String s) {
        return Double.parseDouble(s.replace(",", ""));
    }
}
