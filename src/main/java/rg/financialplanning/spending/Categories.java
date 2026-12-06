package rg.financialplanning.spending;

import java.util.List;
import java.util.Map;

/** The fixed category list and the maps from other people's categories onto it. */
public final class Categories {

    public static final String GROCERIES = "Groceries";
    public static final String DINING = "Dining";
    public static final String TRAVEL = "Travel";
    public static final String TRANSPORT = "Transport";
    public static final String FUEL = "Fuel";
    public static final String SHOPPING = "Shopping";
    public static final String HOME = "Home & garden";
    public static final String HOUSING = "Housing";
    public static final String MORTGAGE_INTEREST = "Mortgage interest";
    public static final String UTILITIES = "Utilities";
    public static final String PHONE = "Phone & internet";
    public static final String INSURANCE = "Insurance";
    public static final String HEALTH = "Health";
    public static final String PERSONAL = "Personal care";
    public static final String ENTERTAINMENT = "Entertainment";
    public static final String SUBSCRIPTIONS = "Subscriptions";
    public static final String EDUCATION = "Education";
    public static final String GIFTS = "Gifts & donations";
    public static final String PEOPLE = "People";
    public static final String CASH = "Cash";
    public static final String CHECKS = "Checks written";
    public static final String FEES = "Fees & interest";
    public static final String TAXES = "Taxes & government";
    public static final String CARD_PAYMENTS = "Card payments not imported";
    public static final String OTHER = "Other";

    public static final List<String> ALL = List.of(
            GROCERIES, DINING, TRAVEL, TRANSPORT, FUEL, SHOPPING, HOME, HOUSING, MORTGAGE_INTEREST, UTILITIES, PHONE, INSURANCE,
            HEALTH, PERSONAL, ENTERTAINMENT, SUBSCRIPTIONS, EDUCATION, GIFTS, PEOPLE, CASH, CHECKS, FEES, TAXES,
            CARD_PAYMENTS, OTHER);

    /** Chase's own card categories. */
    static final Map<String, String> CHASE = Map.ofEntries(
            Map.entry("Food & Drink", DINING),
            Map.entry("Groceries", GROCERIES),
            Map.entry("Travel", TRAVEL),
            Map.entry("Gas", FUEL),
            Map.entry("Entertainment", ENTERTAINMENT),
            Map.entry("Bills & Utilities", UTILITIES),
            Map.entry("Shopping", SHOPPING),
            Map.entry("Home", HOME),
            Map.entry("Health & Wellness", HEALTH),
            Map.entry("Personal", PERSONAL),
            Map.entry("Gifts & Donations", GIFTS),
            Map.entry("Professional Services", OTHER),
            Map.entry("Automotive", TRANSPORT),
            Map.entry("Education", EDUCATION),
            Map.entry("Fees & Adjustments", FEES));

    /** Amazon's Department column. */
    static final Map<String, String> AMAZON_DEPARTMENT = Map.ofEntries(
            Map.entry("Grocery", GROCERIES),
            Map.entry("Pantry", GROCERIES),
            Map.entry("Kitchen", HOME),
            Map.entry("Home", HOME),
            Map.entry("Furniture", HOME),
            Map.entry("Lawn & Patio", HOME),
            Map.entry("Tools & Home Improvement", HOME),
            Map.entry("Home Improvement", HOME),
            Map.entry("Major Appliances", HOME),
            Map.entry("Health and Beauty", HEALTH),
            Map.entry("Drugstore", HEALTH),
            Map.entry("Beauty", PERSONAL),
            Map.entry("Personal Care Appliances", PERSONAL),
            Map.entry("Automotive", TRANSPORT),
            Map.entry("Book", ENTERTAINMENT),
            Map.entry("Books", ENTERTAINMENT),
            Map.entry("Music", ENTERTAINMENT),
            Map.entry("Video Games", ENTERTAINMENT),
            Map.entry("Toy", GIFTS),
            Map.entry("Gift Card", GIFTS));

    /** Earlier names for a category, so a line pinned by hand under the old name follows the rename. */
    private static final Map<String, String> RENAMED = Map.of("Taxes", TAXES);

    private Categories() {}

    public static boolean known(String category) {
        return category != null && ALL.contains(category);
    }

    public static String current(String category) {
        return RENAMED.getOrDefault(category, category);
    }
}
