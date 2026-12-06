package rg.financialplanning.model;

/**
 * A change of home in one year of a scenario: the current home is sold at its
 * projected value, the mortgage paid off, the gain taxed beyond the home-sale
 * exclusion, a new home bought at today's price grown to that year, and
 * whatever is left invested or drawn. Living expenses can change from that
 * year, and a rent replaces the purchase when the new home price is zero.
 *
 * @param year                  the first year in the new home
 * @param sellHome              false to keep the current home and apply only the expense change
 * @param soldEntryDescription  the real-estate entry sold; null sells every real-estate entry
 * @param costBasis             what the sold home cost, for the taxable gain
 * @param sellingCostPct        agent and closing costs as a percentage of the sale price
 * @param newHomePriceToday     the new home's price in first-year dollars; 0 means rent
 * @param rentYearly            yearly rent in first-year dollars, used when the price is 0
 * @param excessTo              where sale proceeds left over go
 * @param expenseChangeYearly   signed change in yearly living expenses, first-year dollars
 * @param saleState             the state the sold home is in, for its tax on the gain; null for none
 */
public record HomeMove(
        int year,
        boolean sellHome,
        String soldEntryDescription,
        double costBasis,
        double sellingCostPct,
        double newHomePriceToday,
        double rentYearly,
        Destination excessTo,
        double expenseChangeYearly,
        State saleState) {

    public enum Destination { NON_QUALIFIED, CASH }

    public static final double EXCLUSION_JOINT = 500_000;
    public static final double EXCLUSION_SINGLE = 250_000;

    public HomeMove {
        if (excessTo == null) excessTo = Destination.NON_QUALIFIED;
        if (sellingCostPct < 0 || sellingCostPct > 50) throw new IllegalArgumentException("Selling cost must be 0-50%");
        if (newHomePriceToday < 0 || rentYearly < 0 || costBasis < 0) {
            throw new IllegalArgumentException("Prices, rent and cost basis cannot be negative");
        }
    }

    public boolean rents() {
        return sellHome && newHomePriceToday == 0;
    }
}
