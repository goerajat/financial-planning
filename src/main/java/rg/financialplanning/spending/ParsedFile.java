package rg.financialplanning.spending;

import java.util.ArrayList;
import java.util.List;

/**
 * What one downloaded file yielded. A bank file fills {@code txns} and names the
 * account it belongs to as far as the file says; an Amazon file fills the item
 * or refund lists instead.
 */
public final class ParsedFile {

    public enum AccountKind { CHECKING, SAVINGS, CARD, LOAN }

    public final String fileName;
    public final StatementFormat format;
    public String institution = "";
    public AccountKind accountKind;
    /** Last four digits of the account when the file name or content gives them. */
    public String last4;
    public final List<RawTxn> txns = new ArrayList<>();
    public final List<AmazonItem> items = new ArrayList<>();
    public final List<AmazonRefund> refunds = new ArrayList<>();
    public final List<String> warnings = new ArrayList<>();

    public ParsedFile(String fileName, StatementFormat format) {
        this.fileName = fileName;
        this.format = format;
    }

    /** A stable key for the account this file describes, or null when the file cannot say. */
    public String accountKey() {
        if (institution.isEmpty() || accountKind == null) return null;
        String inst = institution.toLowerCase().replaceAll("[^a-z]", "");
        String kind = accountKind.name().toLowerCase();
        return last4 == null ? inst + "-" + kind : inst + "-" + kind + "-" + last4;
    }

    public String accountLabel() {
        String kind = accountKind == null ? "" : switch (accountKind) {
            case CHECKING -> "checking";
            case SAVINGS -> "savings";
            case CARD -> "credit card";
            case LOAN -> "";
        };
        String name = kind.isEmpty() ? institution : institution + " " + kind;
        return last4 == null ? name : name + " ·" + last4;
    }

    public int rowsRead() {
        return txns.size() + items.size() + refunds.size();
    }
}
