package rg.financialplanning.spending;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** The date spellings the exports use. */
public final class Dates {

    private static final DateTimeFormatter[] FORMATS = {
        DateTimeFormatter.ofPattern("MM/dd/yyyy"),
        DateTimeFormatter.ofPattern("MM-dd-yyyy"),
        DateTimeFormatter.ofPattern("M/d/yyyy"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd"),
    };

    private Dates() {}

    /** Parses a date, or an ISO timestamp by its first ten characters; null when it is none of these. */
    public static LocalDate parse(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (t.length() > 10 && t.charAt(4) == '-' && t.charAt(10) == 'T') t = t.substring(0, 10);
        for (DateTimeFormatter f : FORMATS) {
            try {
                return LocalDate.parse(t, f);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    /** "1,234.56", "-1,234.56", "(12.00)", "$12.00" and blanks (0). */
    public static double money(String s) {
        if (s == null) return 0;
        String t = s.trim().replace("$", "").replace(",", "");
        if (t.isEmpty()) return 0;
        boolean neg = false;
        if (t.startsWith("(") && t.endsWith(")")) {
            neg = true;
            t = t.substring(1, t.length() - 1);
        }
        double v = Double.parseDouble(t);
        return neg ? -v : v;
    }
}
