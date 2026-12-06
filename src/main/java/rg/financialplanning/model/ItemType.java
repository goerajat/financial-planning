package rg.financialplanning.model;

/**
 * Enum representing the type of financial item.
 */
public enum ItemType {
    INCOME,
    EXPENSE,
    NON_QUALIFIED,
    QUALIFIED,
    ROTH,
    CASH,
    LIFE_INSURANCE_CASH,
    REAL_ESTATE,
    SOCIAL_SECURITY_BENEFITS,
    ROTH_CONTRIBUTION,
    QUALIFIED_CONTRIBUTION,
    MORTGAGE,
    MORTGAGE_REPAYMENT,
    ONE_OFF_PROCEEDS,
    /** Not an entry type: the rate key for medical inflation on computed health premiums. */
    HEALTH_PREMIUM;

    /**
     * Types the planner once had and no longer models: a death benefit is not an asset of the household (it belongs
     * to the survivor figure, from the life policies), and a premium is an ordinary expense.
     */
    public static final java.util.Set<String> RETIRED = java.util.Set.of("LIFE_INSURANCE_BENEFIT", "LIFE_INSURANCE_CONTRIBUTION");

    public static boolean isRetired(String value) {
        return value != null && RETIRED.contains(value.trim().toUpperCase().replace(' ', '_'));
    }

    public static ItemType fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Item type cannot be null or empty");
        }
        return switch (value.trim().toUpperCase()) {
            case "INCOME" -> INCOME;
            case "EXPENSE" -> EXPENSE;
            case "NON_QUALIFIED", "NONQUALIFIED", "ASSET" -> NON_QUALIFIED;
            case "QUALIFIED", "401K" -> QUALIFIED;
            case "ROTH" -> ROTH;
            case "CASH" -> CASH;
            case "LIFE_INSURANCE_CASH", "LIFE INSURANCE CASH", "CASH_VALUE", "CASH VALUE" -> LIFE_INSURANCE_CASH;
            case "REAL_ESTATE", "REAL ESTATE" -> REAL_ESTATE;
            case "SOCIAL_SECURITY_BENEFITS", "SOCIAL SECURITY BENEFITS", "SOCIAL_SECURITY", "SSA" -> SOCIAL_SECURITY_BENEFITS;
            case "ROTH_CONTRIBUTION", "ROTH CONTRIBUTION" -> ROTH_CONTRIBUTION;
            case "QUALIFIED_CONTRIBUTION", "QUALIFIED CONTRIBUTION", "401K_CONTRIBUTION", "401K CONTRIBUTION" -> QUALIFIED_CONTRIBUTION;
            case "MORTGAGE", "MORTGAGE_LOAN", "MORTGAGE LOAN" -> MORTGAGE;
            case "MORTGAGE_REPAYMENT", "MORTGAGE REPAYMENT", "EXTRA_PRINCIPAL", "EXTRA PRINCIPAL" -> MORTGAGE_REPAYMENT;
            case "ONE_OFF_PROCEEDS", "ONE-OFF PROCEEDS", "ONE OFF PROCEEDS", "ONEOFF_PROCEEDS" -> ONE_OFF_PROCEEDS;
            default -> throw new IllegalArgumentException("Unknown item type: " + value);
        };
    }
}
