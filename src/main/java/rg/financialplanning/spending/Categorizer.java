package rg.financialplanning.spending;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Names a category for a line: the user's rules first, then the built-in
 * merchant dictionary, then whatever the bank or Amazon said, else Other.
 */
public final class Categorizer {

    public record Rule(String pattern, String category, String kind) {}

    public record Result(String category, String source) {}

    public static final String SOURCE_RULE = "rule";
    public static final String SOURCE_DICTIONARY = "dictionary";
    public static final String SOURCE_BANK = "bank";
    public static final String SOURCE_DEPARTMENT = "department";
    public static final String SOURCE_KIND = "kind";
    public static final String SOURCE_NONE = "none";
    public static final String SOURCE_MANUAL = "manual";

    private record Entry(String category, Pattern pattern) {}

    private final List<Entry> dictionary;

    public Categorizer() {
        this(loadDictionary());
    }

    Categorizer(List<String> dictionaryLines) {
        dictionary = new ArrayList<>();
        for (String line : dictionaryLines) {
            String l = line.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            int eq = l.indexOf('=');
            if (eq < 0) continue;
            String category = l.substring(0, eq).trim();
            for (String kw : l.substring(eq + 1).split("\\|")) {
                String k = kw.trim();
                if (!k.isEmpty()) dictionary.add(new Entry(category, keyword(k)));
            }
        }
    }

    private static List<String> loadDictionary() {
        try (InputStream in = Categorizer.class.getResourceAsStream("/spending-categories.txt")) {
            if (in == null) throw new IllegalStateException("spending-categories.txt missing from classpath");
            return List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\r?\n"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A keyword matches whole words only, so INN does not match DUNKIN; a trailing * lets it match a word's start (TOWNSHIP* for TOWNSHIPOFX). */
    static Pattern keyword(String k) {
        String u = k.toUpperCase();
        if (u.endsWith("*")) return Pattern.compile("(?<![A-Z0-9])" + Pattern.quote(u.substring(0, u.length() - 1)));
        return Pattern.compile("(?<![A-Z0-9])" + Pattern.quote(u) + "(?![A-Z0-9])");
    }

    /** The first user rule whose pattern occurs in the merchant or the description. */
    public static Rule matchingRule(List<Rule> rules, String merchant, String description) {
        if (rules == null) return null;
        String m = merchant == null ? "" : merchant.toUpperCase();
        String d = description == null ? "" : description.toUpperCase();
        for (Rule r : rules) {
            String p = r.pattern() == null ? "" : r.pattern().trim().toUpperCase();
            if (p.isEmpty()) continue;
            if (m.contains(p) || d.contains(p)) return r;
        }
        return null;
    }

    public Result categorize(Kind kind, String merchant, String description, String bankCategory, List<Rule> rules) {
        Rule rule = matchingRule(rules, merchant, description);
        if (rule != null && rule.category() != null && !rule.category().isBlank()) {
            return new Result(Categories.current(rule.category()), SOURCE_RULE);
        }
        if (kind == Kind.P2P) return new Result(Categories.PEOPLE, SOURCE_KIND);
        if (kind == Kind.PAYMENT) return new Result(Categories.CARD_PAYMENTS, SOURCE_KIND);
        if (kind == Kind.LOAN_INTEREST) return new Result(Categories.MORTGAGE_INTEREST, SOURCE_KIND);
        if (kind == Kind.LOAN_PRINCIPAL || kind == Kind.LOAN_ESCROW) return new Result(Categories.HOUSING, SOURCE_KIND);
        String fromDictionary = lookup(merchant);
        if (fromDictionary == null) fromDictionary = lookup(description);
        if (fromDictionary != null) return new Result(fromDictionary, SOURCE_DICTIONARY);
        if (bankCategory != null) {
            String mapped = Categories.CHASE.get(bankCategory);
            if (mapped != null) return new Result(mapped, SOURCE_BANK);
        }
        if (kind == Kind.FEE) return new Result(Categories.FEES, SOURCE_KIND);
        if (kind == Kind.LOAN_PAYMENT) return new Result(Categories.HOUSING, SOURCE_KIND);
        return new Result(Categories.OTHER, SOURCE_NONE);
    }

    /** Amazon items: a rule on the product name, then the department, then the product name against the dictionary. */
    public Result categorizeItem(AmazonItem item, List<Rule> rules) {
        Rule rule = matchingRule(rules, item.product(), item.product());
        if (rule != null && rule.category() != null && !rule.category().isBlank()) {
            return new Result(rule.category(), SOURCE_RULE);
        }
        if (item.website() != null && item.website().toLowerCase().contains("wholefoods")) {
            return new Result(Categories.GROCERIES, SOURCE_DEPARTMENT);
        }
        if (item.department() != null) {
            String mapped = Categories.AMAZON_DEPARTMENT.get(item.department());
            if (mapped != null) return new Result(mapped, SOURCE_DEPARTMENT);
        }
        return new Result(Categories.SHOPPING, SOURCE_DEPARTMENT);
    }

    String lookup(String text) {
        if (text == null || text.isEmpty()) return null;
        String u = text.toUpperCase();
        for (Entry e : dictionary) {
            if (e.pattern().matcher(u).find()) return e.category();
        }
        return null;
    }
}
