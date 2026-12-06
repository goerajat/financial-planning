package rg.financialplanning.spending;

/** The file layouts the importer recognises. */
public enum StatementFormat {
    CITI_CARD("Citi credit card"),
    CITI_CHECKING("Citi checking"),
    CHASE_CARD("Chase credit card"),
    CHASE_CHECKING("Chase checking"),
    BOFA_CARD("Bank of America credit card"),
    BOFA_TEXT_STATEMENT("Bank of America account statement"),
    MORTGAGE_HISTORY("Mortgage transaction history"),
    AMAZON_ORDERS("Amazon order history"),
    AMAZON_REFUNDS("Amazon refunds"),
    UNKNOWN("Not recognised");

    public final String label;

    StatementFormat(String label) {
        this.label = label;
    }
}
