package rg.financialplanning.spending;

import java.util.regex.Pattern;

/** Decides a line's {@link Kind} from its wording, its bank type and the account it sits in. */
public final class KindDetector {

    private static final Pattern CARD_PAYMENT = Pattern.compile(
            "AUTOPAY|AUTO-PMT|AUTOMATIC PAYMENT|PAYMENT - THANK YOU|PAYMENT THANK YOU|ONLINE PAYMENT|MOBILE PAYMENT|PAYMENT FROM CHK|PAYMENT FROM SAV|PAYMENT RECEIVED|RETURNED PAYMENT|RETRY PYMT");
    private static final Pattern CHECKING_CARD_PAYMENT = Pattern.compile(
            "AUTOPAY|CREDIT CRD|CREDIT CARD|CARD PAYMENT|CARD PMT|STORECRD|STORE CARD|SYNCHRONY|ONLINE PMT|CARDMEMBER|CRD PMT|PAYMENT TO .*CARD|PAYMENT TO CRD|SCHEDULED PAYMENT TO ACCT|AMEX|AMERICAN EXPRESS|DISCOVER|CAPITAL ONE|BARCLAYCARD");
    /** A subservicer such as Dovenmuehle debits under its own name with "MORTG PYMT", not the lender's "MTGPAYMENT". */
    private static final Pattern LOAN_PAYMENT = Pattern.compile(
            "MTGPAYMENT|MTG PAYMENT|MTG PMT|MORTGAGE|MORTG PYMT|MORTG PMT|DOVENMUEHLE|LOAN PAYMENT|LOAN PMT|LOANPMT|HOME LOAN");
    private static final Pattern TRANSFER = Pattern.compile(
            "TRANSFER|TRNSFR|XFER|WIRE TYPE|INSTANT PAYMENT CREDIT|ONLINE BANKING TRANSFER|DES:TRANSFER|MSPBNA|BROKERAGE|FID BKG|SCHWAB|VANGUARD|ROBINHOOD|ETRADE|E\\*TRADE|KALSHI|COINBASE|WEALTHFRONT|BETTERMENT");
    private static final Pattern P2P = Pattern.compile("ZELLE|VENMO|CASH APP|CASHAPP|APPLE CASH");
    private static final Pattern INTEREST = Pattern.compile("INTEREST (PAYMENT|EARNED|PAID|CREDIT)");
    private static final Pattern FEE = Pattern.compile(
            "FOREIGN TRANSACTION FEE|SERVICE FEE|MONTHLY FEE|LATE FEE|ANNUAL FEE|OVERDRAFT|PURCH INTEREST|INTEREST CHARGE|FINANCE CHARGE|ATM FEE|WIRE FEE|BALANCE TRANSFER FEE");
    private static final Pattern INCOME = Pattern.compile(
            "PAYROLL|DIRECT DEP|SALARY|UEMPLOYMEN|UNEMPLOYMENT|IRS TREAS|TAX REF|SSA TREAS|SOC SEC|PENSION|DIVIDEND|COMPUTERSHARE|REIMBURSE");

    private KindDetector() {}

    public static Kind detect(RawTxn t, ParsedFile.AccountKind account) {
        String d = t.description().toUpperCase();
        String type = t.bankType() == null ? "" : t.bankType().toUpperCase();
        boolean card = account == ParsedFile.AccountKind.CARD;
        boolean in = t.amount() > 0;

        if (account == ParsedFile.AccountKind.LOAN) {
            if (d.endsWith(StatementParsers.LOAN_INTEREST.toUpperCase())) return Kind.LOAN_INTEREST;
            if (d.endsWith(StatementParsers.LOAN_ESCROW.toUpperCase())) return Kind.LOAN_ESCROW;
            if (d.endsWith(StatementParsers.LOAN_OTHER.toUpperCase())) return Kind.FEE;
            return Kind.LOAN_PRINCIPAL;
        }

        if (card) {
            if (type.equals("PAYMENT") || CARD_PAYMENT.matcher(d).find()) return Kind.PAYMENT;
            if (type.equals("FEE") || FEE.matcher(d).find()) return Kind.FEE;
            if (in) return Kind.REFUND;
            return Kind.PURCHASE;
        }

        if (P2P.matcher(d).find()) return Kind.P2P;
        if (INTEREST.matcher(d).find() && in) return Kind.INTEREST;
        if (type.equals("FEE_TRANSACTION") || FEE.matcher(d).find()) return Kind.FEE;
        if (!in && LOAN_PAYMENT.matcher(d).find()) return Kind.LOAN_PAYMENT;
        if (type.equals("ACCT_XFER") || TRANSFER.matcher(d).find()) return Kind.TRANSFER;
        if (!in && (type.equals("LOAN_PMT") || CHECKING_CARD_PAYMENT.matcher(d).find())) return Kind.PAYMENT;
        if (in && INCOME.matcher(d).find()) return Kind.INCOME;
        if (in && (d.contains("REFUND") || d.contains("REVERSAL") || d.contains("CREDIT ADJ") || type.contains("CREDIT") && d.contains("PURCHASE"))) return Kind.REFUND;
        if (in) return Kind.INCOME;
        return Kind.PURCHASE;
    }
}
