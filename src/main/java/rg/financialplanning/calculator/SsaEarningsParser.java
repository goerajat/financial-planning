package rg.financialplanning.calculator;

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads an earnings record copied from the "Earnings Record" page of my Social
 * Security: one line per work year with the taxed Social Security earnings
 * first and the Medicare earnings after. Tabs, commas between columns, dollar
 * signs and thousands separators are all accepted; a header line and lines
 * without a year are skipped, and "Not yet recorded" years are left out.
 */
public final class SsaEarningsParser {

    private static final Pattern LINE = Pattern.compile("^\\s*((?:19|20)\\d\\d)\\b(.*)$");
    private static final Pattern AMOUNT = Pattern.compile("\\$?\\s*(\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?");

    private SsaEarningsParser() {
    }

    /** Year to Social Security earnings, in year order. */
    public static Map<Integer, Double> parse(String text) {
        Map<Integer, Double> out = new TreeMap<>();
        if (text == null) return out;
        for (String line : text.split("\\R")) {
            Matcher m = LINE.matcher(line);
            if (!m.matches()) continue;
            Matcher a = AMOUNT.matcher(m.group(2));
            if (!a.find()) continue;
            double v = Double.parseDouble(a.group(1).replace(",", ""));
            out.put(Integer.parseInt(m.group(1)), v);
        }
        return out;
    }
}
