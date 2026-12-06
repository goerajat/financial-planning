package rg.financialplanning.spending;

import java.time.LocalDate;

/**
 * One line as a bank or card file states it. {@code amount} is signed the same
 * way for every source: negative is money leaving the account, positive is money
 * arriving. {@code balance} is the running balance when the file carries one.
 */
public record RawTxn(
        LocalDate postedDate,
        LocalDate txnDate,
        double amount,
        String description,
        String bankCategory,
        String bankType,
        String reference,
        String holder,
        Double balance) {

    public RawTxn {
        if (txnDate == null) txnDate = postedDate;
        description = description == null ? "" : description.trim();
    }
}
