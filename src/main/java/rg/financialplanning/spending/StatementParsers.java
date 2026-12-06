package rg.financialplanning.spending;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises a downloaded file by its header and file name and turns it into
 * {@link RawTxn} lines with one sign convention, or into Amazon items.
 */
public final class StatementParsers {

    private static final Pattern CITI_CHK = Pattern.compile("CHK_(\\d{4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern CHASE = Pattern.compile("Chase(\\d{4})_", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOFA_CARD = Pattern.compile("_(\\d{4})\\.csv$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOFA_LINE = Pattern.compile(
            "^(\\d{2}/\\d{2}/\\d{4})\\s+(.*?)\\s+(-?[\\d,]+\\.\\d{2})\\s+(-?[\\d,]+\\.\\d{2})\\s*$");

    private static final Pattern LOAN_LAST4 = Pattern.compile("\\.{3}(\\d{4})");
    private static final String LOAN_HEADER = "date\tdescription\tprincipal\tinterest";
    /** Suffixes on the lines a mortgage payment is split into; {@link KindDetector} reads them back. */
    public static final String LOAN_INTEREST = " · interest";
    public static final String LOAN_PRINCIPAL = " · principal";
    public static final String LOAN_ESCROW = " · escrow";
    public static final String LOAN_OTHER = " · unallocated";

    private StatementParsers() {}

    public static StatementFormat detect(String fileName, String text) {
        String head = firstLine(text);
        String h = head.toLowerCase();
        if (h.startsWith("status,date,description,debit,credit")) {
            return h.contains("member name") ? StatementFormat.CITI_CARD : StatementFormat.CITI_CHECKING;
        }
        if (h.startsWith("transaction date,post date,description,category,type,amount")) return StatementFormat.CHASE_CARD;
        if (h.startsWith("details,posting date,description,amount,type,balance")) return StatementFormat.CHASE_CHECKING;
        if (h.startsWith("posted date,reference number,payee,address,amount")) return StatementFormat.BOFA_CARD;
        if (h.contains("order id") && h.contains("product name") && h.contains("total amount") && h.contains("payment method type")) {
            return StatementFormat.AMAZON_ORDERS;
        }
        if (h.contains("refund amount") && h.contains("order id") && h.contains("disbursement type")) return StatementFormat.AMAZON_REFUNDS;
        if (head.startsWith("Description") && head.contains("Summary Amt") && text.contains("Running Bal")) {
            return StatementFormat.BOFA_TEXT_STATEMENT;
        }
        if (mortgageHeaderLine(text) >= 0) return StatementFormat.MORTGAGE_HISTORY;
        return StatementFormat.UNKNOWN;
    }

    public static ParsedFile parse(String fileName, byte[] content) {
        String text = Csv.text(content);
        StatementFormat format = detect(fileName, text);
        ParsedFile out = new ParsedFile(fileName, format);
        switch (format) {
            case CITI_CARD -> citiCard(out, text);
            case CITI_CHECKING -> citiChecking(out, fileName, text);
            case CHASE_CARD -> chaseCard(out, fileName, text);
            case CHASE_CHECKING -> chaseChecking(out, fileName, text);
            case BOFA_CARD -> bofaCard(out, fileName, text);
            case BOFA_TEXT_STATEMENT -> bofaText(out, text);
            case MORTGAGE_HISTORY -> mortgageHistory(out, text);
            case AMAZON_ORDERS -> amazonOrders(out, text);
            case AMAZON_REFUNDS -> amazonRefunds(out, text);
            case UNKNOWN -> { }
        }
        return out;
    }

    private static String firstLine(String text) {
        int nl = text.indexOf('\n');
        String line = nl < 0 ? text : text.substring(0, nl);
        return line.replace("\r", "").trim();
    }

    private static String group(Pattern p, String s) {
        Matcher m = p.matcher(s == null ? "" : s);
        return m.find() ? m.group(1) : null;
    }

    // Citi: Status,Date,Description,Debit,Credit[,Member Name]; dates MM/dd/yyyy on the card, MM-dd-yyyy on checking.
    // The card file writes credits as negative numbers in the Credit column, checking writes them positive;
    // magnitudes are taken from both so either way a credit is money in.

    private static double citiAmount(Map<String, String> r) {
        return Math.abs(Dates.money(r.get("Credit"))) - Math.abs(Dates.money(r.get("Debit")));
    }

    private static void citiCard(ParsedFile out, String text) {
        out.institution = "Citi";
        out.accountKind = ParsedFile.AccountKind.CARD;
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate d = Dates.parse(r.get("Date"));
            if (d == null) continue;
            double amount = citiAmount(r);
            out.txns.add(new RawTxn(d, d, amount, r.get("Description"), null, r.get("Status"), null,
                    blankToNull(r.get("Member Name")), null));
        }
    }

    private static void citiChecking(ParsedFile out, String fileName, String text) {
        out.institution = "Citi";
        out.accountKind = ParsedFile.AccountKind.CHECKING;
        out.last4 = group(CITI_CHK, fileName);
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate d = Dates.parse(r.get("Date"));
            if (d == null) continue;
            out.txns.add(new RawTxn(d, d, citiAmount(r), r.get("Description"), null, r.get("Status"), null, null, null));
        }
    }

    // Chase card: Transaction Date,Post Date,Description,Category,Type,Amount,Memo; Amount already signed our way.

    private static void chaseCard(ParsedFile out, String fileName, String text) {
        out.institution = "Chase";
        out.accountKind = ParsedFile.AccountKind.CARD;
        out.last4 = group(CHASE, fileName);
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate posted = Dates.parse(r.get("Post Date"));
            LocalDate txn = Dates.parse(r.get("Transaction Date"));
            if (posted == null && txn == null) continue;
            if (posted == null) posted = txn;
            out.txns.add(new RawTxn(posted, txn, Dates.money(r.get("Amount")), r.get("Description"),
                    blankToNull(r.get("Category")), blankToNull(r.get("Type")), null, null, null));
        }
    }

    // Chase checking: Details,Posting Date,Description,Amount,Type,Balance,Check or Slip #

    private static void chaseChecking(ParsedFile out, String fileName, String text) {
        out.institution = "Chase";
        out.accountKind = ParsedFile.AccountKind.CHECKING;
        out.last4 = group(CHASE, fileName);
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate d = Dates.parse(r.get("Posting Date"));
            if (d == null) continue;
            String bal = r.get("Balance");
            out.txns.add(new RawTxn(d, d, Dates.money(r.get("Amount")), r.get("Description"), null,
                    blankToNull(r.get("Type")), blankToNull(r.get("Check or Slip #")), null,
                    bal == null || bal.isBlank() ? null : Dates.money(bal)));
        }
    }

    // Bank of America card: Posted Date,Reference Number,Payee,Address,Amount; charges negative.

    private static void bofaCard(ParsedFile out, String fileName, String text) {
        out.institution = "Bank of America";
        out.accountKind = ParsedFile.AccountKind.CARD;
        out.last4 = group(BOFA_CARD, fileName);
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate d = Dates.parse(r.get("Posted Date"));
            if (d == null) continue;
            out.txns.add(new RawTxn(d, d, Dates.money(r.get("Amount")), r.get("Payee"), null, null,
                    blankToNull(r.get("Reference Number")), null, null));
        }
    }

    // Bank of America text statement: fixed-width lines "MM/dd/yyyy  description  amount  running balance".

    private static void bofaText(ParsedFile out, String text) {
        out.institution = "Bank of America";
        out.accountKind = ParsedFile.AccountKind.CHECKING;
        boolean onlyInterestAndTransfers = true;
        for (String line : text.split("\r?\n")) {
            Matcher m = BOFA_LINE.matcher(line);
            if (!m.matches()) continue;
            String desc = m.group(2).trim();
            if (desc.startsWith("Beginning balance")) continue;
            LocalDate d = Dates.parse(m.group(1));
            double amount = Dates.money(m.group(3));
            double balance = Dates.money(m.group(4));
            out.txns.add(new RawTxn(d, d, amount, desc.replace("\"\"", "\""), null, null, null, null, balance));
            String u = desc.toUpperCase();
            if (!(u.startsWith("INTEREST EARNED") || u.contains("TRANSFER"))) onlyInterestAndTransfers = false;
        }
        if (!out.txns.isEmpty() && onlyInterestAndTransfers) out.accountKind = ParsedFile.AccountKind.SAVINGS;
    }

    // Mortgage servicer history: a title line "Mortgage Loan D...1234", then tab-separated
    // Date, Description, Principal, Interest, Escrow, Amount, every figure negative. Each payment
    // becomes one line per non-zero part so that only the interest (and escrow) count as spending.

    private static int mortgageHeaderLine(String text) {
        String[] lines = text.split("\r?\n", 12);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().toLowerCase().startsWith(LOAN_HEADER)) return i;
        }
        return -1;
    }

    private static void mortgageHistory(ParsedFile out, String text) {
        out.institution = "Mortgage";
        out.accountKind = ParsedFile.AccountKind.LOAN;
        String[] lines = text.split("\r?\n");
        int header = mortgageHeaderLine(text);
        for (int i = 0; i < header; i++) {
            String last4 = group(LOAN_LAST4, lines[i]);
            if (last4 != null) out.last4 = last4;
        }
        for (int i = header + 1; i < lines.length; i++) {
            String[] f = lines[i].split("\t");
            if (f.length < 6) continue;
            LocalDate d = Dates.parse(f[0]);
            if (d == null) continue;
            String desc = f[1].trim();
            double principal = Math.abs(Dates.money(f[2]));
            double interest = Math.abs(Dates.money(f[3]));
            double escrow = Math.abs(Dates.money(f[4]));
            double total = Math.abs(Dates.money(f[5]));
            double other = Math.round((total - principal - interest - escrow) * 100) / 100.0;
            if (interest > 0) out.txns.add(new RawTxn(d, d, -interest, desc + LOAN_INTEREST, null, null, null, null, null));
            if (escrow > 0) out.txns.add(new RawTxn(d, d, -escrow, desc + LOAN_ESCROW, null, null, null, null, null));
            if (principal > 0) out.txns.add(new RawTxn(d, d, -principal, desc + LOAN_PRINCIPAL, null, null, null, null, null));
            if (Math.abs(other) >= 0.01) out.txns.add(new RawTxn(d, d, -other, desc + LOAN_OTHER, null, null, null, null, null));
        }
    }

    // Amazon "Your Orders" export: Order History.csv, one row per item.

    private static void amazonOrders(ParsedFile out, String text) {
        out.institution = "Amazon";
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate orderDate = Dates.parse(r.get("Order Date"));
            if (orderDate == null) continue;
            String totalText = r.get("Total Amount");
            double total;
            try {
                total = Dates.money(totalText);
            } catch (NumberFormatException e) {
                total = 0;
            }
            int qty = 1;
            try {
                qty = (int) Double.parseDouble(r.getOrDefault("Original Quantity", "1"));
            } catch (NumberFormatException ignored) {
            }
            String payment = blankToNull(r.get("Payment Method Type"));
            out.items.add(new AmazonItem(r.get("Order ID"), orderDate, Dates.parse(r.get("Ship Date")),
                    blankToNull(r.get("ASIN")), r.getOrDefault("Product Name", ""), blankToNull(r.get("Department")),
                    qty, total, payment, AmazonItem.last4Of(payment), blankToNull(r.get("Website")),
                    blankToNull(r.get("Order Status"))));
        }
    }

    private static void amazonRefunds(ParsedFile out, String text) {
        out.institution = "Amazon";
        for (Map<String, String> r : Csv.records(Csv.rows(text))) {
            LocalDate d = Dates.parse(r.get("Refund Date"));
            if (d == null) d = Dates.parse(r.get("Creation Date"));
            if (d == null) continue;
            double amount;
            try {
                amount = Dates.money(r.get("Refund Amount"));
            } catch (NumberFormatException e) {
                continue;
            }
            if (amount == 0) continue;
            out.refunds.add(new AmazonRefund(r.get("Order ID"), d, amount, blankToNull(r.get("Payment Status"))));
        }
    }

    private static String blankToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty() || t.equalsIgnoreCase("Not Available") || t.equalsIgnoreCase("Not Applicable")) return null;
        return t;
    }

    /** Rows in a quoted text block, for tests and diagnostics. */
    static List<String[]> rowsOf(String text) {
        return Csv.rows(text);
    }
}
