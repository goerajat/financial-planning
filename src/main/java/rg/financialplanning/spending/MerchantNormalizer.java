package rg.financialplanning.spending;

import java.util.regex.Pattern;

/**
 * Reduces a bank's description to the merchant it names, so the same shop
 * reads the same way from every bank: store numbers, card-network wrappers,
 * reference ids, dates and the trailing city and state are removed.
 */
public final class MerchantNormalizer {

    private static final String STATES =
            "AL|AK|AZ|AR|CA|CO|CT|DE|FL|GA|HI|ID|IL|IN|IA|KS|KY|LA|ME|MD|MA|MI|MN|MS|MO|MT|NE|NV|NH|NJ|NM|NY|NC|ND|OH|OK|OR|PA|RI|SC|SD|TN|TX|UT|VT|VA|WA|WV|WI|WY|DC";
    /** State codes that are not also English words or abbreviations, safe to strip when they stand alone at the end. */
    private static final String SAFE_STATES =
            "AK|AZ|AR|CA|CT|FL|GA|IL|IA|KS|KY|MD|MI|MN|MS|MO|MT|NE|NV|NH|NJ|NM|NY|NC|ND|OH|RI|SC|SD|TN|TX|UT|VT|VA|WA|WV|WI|WY|DC";

    private static final Pattern[] STRIP = {
        // Citi checking wrappers: "D9288 LYFT ... : Mobile Purchase Sign Based 11/20 10:11a #2286", "ACH Electronic Debit - PAYEE"
        Pattern.compile("^D\\d{3,5}\\s+"),
        Pattern.compile("^ACH Electronic (Debit|Credit)\\s*-\\s*", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\s*:\\s*(Mobile Purchase|Debit Card Purchase|ACH Electronic (Debit|Credit)|Debit Card Credit|Zelle (Debit|Credit)).*$", Pattern.CASE_INSENSITIVE),
        // Chase's foreign-purchase prefix: "Foreign Currency Purchase MS430 1000 MERCHANT"
        Pattern.compile("^Foreign Currency Purchase\\s+\\S+\\s+\\d+\\s+", Pattern.CASE_INSENSITIVE),
        // Bank of America ACH wrappers: "VERIZON DES:PAYMENTREC ID:... INDN:... CO ID:... WEB"
        Pattern.compile("\\s+DES:.*$"),
        // Zelle and Venmo memos and confirmations
        Pattern.compile("\\s+for\\s+\".*$", Pattern.CASE_INSENSITIVE),
        Pattern.compile("[;,]?\\s*Conf#.*$", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\s+Confirmation#?.*$", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\s+transaction#?:.*$", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\s+PPD ID:.*$", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\s+WEB ID:.*$", Pattern.CASE_INSENSITIVE),
        // Card-processor prefixes
        Pattern.compile("^(TST|SQ|SNACK|MPP|PP|PAYPAL|PY|IC|SP|CKE|DD|PAR|GOOGLE)\\s*\\*\\s*", Pattern.CASE_INSENSITIVE),
        // Trailing phone numbers, URL prefixes, store numbers and long ids
        Pattern.compile("\\b\\d{3}-\\d{3}-\\d{4}\\b"),
        Pattern.compile("\\b\\d{10,}\\b"),
        Pattern.compile("#\\s*\\d+"),
        Pattern.compile("\\bWWW\\.", Pattern.CASE_INSENSITIVE),
        // Dates like 11-20 or 11/20 and times like 10:11a
        Pattern.compile("\\b\\d{1,2}[/-]\\d{1,2}(?:[/-]\\d{2,4})?\\b"),
        Pattern.compile("\\b\\d{1,2}:\\d{2}[ap]?\\b", Pattern.CASE_INSENSITIVE),
    };

    /** Trailing locations; applied only while at least two words of merchant remain. */
    private static final Pattern[] LOCATION = {
        // A two-word city must keep one case style (SAN FRANCISCO, River Vale) so a merchant's last word is not taken for one.
        Pattern.compile("\\s+(?:[A-Z][A-Z.']+(?:\\s+[A-Z][A-Z.']+)?|[A-Z][a-z.']+(?:\\s+[A-Z][a-z.']+)?)\\s+(" + STATES + ")(US)?\\s*\\d*\\s*$"),
        Pattern.compile("\\s+(" + SAFE_STATES + ")(US)?\\s*\\d*\\s*$"),
    };

    private static final Pattern[] CODES = {
        // Leftover numeric tokens of four or more digits, and order-style codes that mix letters and digits
        Pattern.compile("\\b[A-Z]*\\d{4,}[A-Z0-9]*\\b"),
        Pattern.compile("\\b(?=[A-Z0-9]*\\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,}\\b"),
    };

    private MerchantNormalizer() {}

    public static String normalize(String description) {
        if (description == null) return "";
        String s = description.trim();
        for (Pattern p : STRIP) s = p.matcher(s).replaceAll("");
        for (Pattern p : LOCATION) {
            String candidate = p.matcher(s).replaceAll("");
            if (words(candidate) >= 2 || words(s) <= 2) s = candidate;
        }
        for (Pattern p : CODES) s = p.matcher(s).replaceAll("");
        s = s.replaceAll("(?i)\\.CO[A-Z]{2}\\b", ".COM");
        s = s.replaceAll("[*]+", " ").replaceAll("\\s{2,}", " ").trim();
        s = s.replaceAll("[\\s\\-:,.]+$", "").trim();
        if (s.isEmpty()) s = description.trim();
        return s.toUpperCase();
    }

    private static int words(String s) {
        String t = s.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    /** The person named in a Zelle or Venmo line, or null. */
    public static String p2pCounterparty(String description) {
        if (description == null) return null;
        java.util.regex.Matcher m = Pattern.compile(
                "Zelle (?:Recurring )?payment (?:to|from) (.+?)(?: for \"|;| Conf#|$)", Pattern.CASE_INSENSITIVE).matcher(description);
        if (m.find()) return m.group(1).trim();
        // Citi: "SOME NAME : ZELLE DEBIT PAY ID:..." / "SOME NAME : ZELLE CREDIT ..."
        m = Pattern.compile("^(.+?)\\s*:\\s*ZELLE (DEBIT|CREDIT)", Pattern.CASE_INSENSITIVE).matcher(description);
        if (m.find()) return m.group(1).trim();
        m = Pattern.compile("VENMO\\s*\\*?\\s*([A-Z][A-Z .'-]{1,40}?)(?:\\s+\\d|\\s+[A-Z]{2}\\s*$|$)", Pattern.CASE_INSENSITIVE).matcher(description);
        if (m.find()) return m.group(1).trim();
        return null;
    }
}
