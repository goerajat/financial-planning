package rg.financialplanning.spending;

import org.junit.Test;
import rg.financialplanning.spending.Stored.Account;
import rg.financialplanning.spending.Stored.Item;
import rg.financialplanning.spending.Stored.Txn;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class MatcherTest {

    static final Account CITI_CARD = new Account(1, "citi-card", "Citi", "CARD", "Citi credit card", null, null);
    static final Account CITI_CARD_KNOWN = new Account(1, "citi-card", "Citi", "CARD", "Citi credit card", "1111", null);
    static final Account CITI_CHK = new Account(2, "citi-checking-2222", "Citi", "CHECKING", "Citi checking", "2222", null);
    static final Account CITI_CHK2 = new Account(3, "citi-checking-3333", "Citi", "CHECKING", "Citi checking", "3333", null);
    static final Account CHASE_CARD = new Account(4, "chase-card-6666", "Chase", "CARD", "Chase credit card", "6666", null);
    static final Account LOAN = new Account(5, "mortgage-loan-4444", "Mortgage", "LOAN", "Mortgage ·4444", "4444", null);

    static long nextId = 100;

    static Txn txn(Account a, String date, double amount, String description, Kind kind) {
        LocalDate d = LocalDate.parse(date);
        return new Txn(nextId++, a, d, d, amount, description, MerchantNormalizer.normalize(description), null, null, null, null,
                kind, Categories.OTHER, Categorizer.SOURCE_NONE, null, false, false, null, null);
    }

    static Item item(long id, String order, String shipDate, double total, String payment) {
        LocalDate ship = LocalDate.parse(shipDate);
        return new Item(id, new AmazonItem(order, ship.minusDays(1), ship, "ASIN" + id, "Thing " + id, "Kitchen", 1, total, payment,
                AmazonItem.last4Of(payment), "Amazon.com", "Closed"), Categories.HOME, Categorizer.SOURCE_DEPARTMENT, null, false, false);
    }

    static Matcher.Proposal only(List<Matcher.Proposal> ps, Matcher.Type type) {
        List<Matcher.Proposal> of = ps.stream().filter(p -> p.type() == type).toList();
        assertEquals("one " + type, 1, of.size());
        return of.get(0);
    }

    @Test
    public void cardPaymentPairsBankDebitWithCardCredit() {
        Txn debit = txn(CITI_CHK, "2026-11-18", -845.20, "CITI AUTOPAY PAYMENT 1 : ACH Electronic Debit", Kind.PAYMENT);
        Txn credit = txn(CITI_CARD, "2026-11-19", 845.20, "AUTOPAY 0000 AUTOPAY AUTO-PMT", Kind.PAYMENT);
        Txn other = txn(CHASE_CARD, "2026-11-19", 845.20, "AUTOMATIC PAYMENT - THANK", Kind.PAYMENT);
        List<Matcher.Proposal> ps = Matcher.run(List.of(debit, credit, other), List.of(), Set.of());
        Matcher.Proposal p = only(ps, Matcher.Type.CARD_PAYMENT);
        assertEquals(99, p.confidence());
        assertEquals(List.of(debit.id(), credit.id()), p.txnIds());
    }

    @Test
    public void cardPaymentWithoutBankNameIsOnlyProposed() {
        Txn debit = txn(CITI_CHK, "2026-11-18", -500, "Payment to a card", Kind.PAYMENT);
        Txn credit = txn(CHASE_CARD, "2026-11-20", 500, "AUTOMATIC PAYMENT - THANK", Kind.PAYMENT);
        Matcher.Proposal p = only(Matcher.run(List.of(debit, credit), List.of(), Set.of()), Matcher.Type.CARD_PAYMENT);
        assertTrue(p.confidence() < Matcher.AUTO);
    }

    @Test
    public void loanPaymentPairsTheDebitWithTheServicersLinesForThatPayment() {
        Txn debit = txn(CITI_CHK, "2026-12-03", -2600.40, "SOME CREDIT U MTGPAYMENT : ACH Electronic Debit", Kind.LOAN_PAYMENT);
        Txn interest = txn(LOAN, "2026-12-01", -1350.10, "Regular Payment · interest", Kind.LOAN_INTEREST);
        Txn principal = txn(LOAN, "2026-12-01", -1250.30, "Regular Payment · principal", Kind.LOAN_PRINCIPAL);
        Txn prepay = txn(LOAN, "2026-11-27", -99999.99, "Principal Reduction · principal", Kind.LOAN_PRINCIPAL);
        Txn prepayCent = txn(LOAN, "2026-11-27", -0.01, "Principal Reduction · principal", Kind.LOAN_PRINCIPAL);
        Txn bigDebit = txn(CITI_CHK, "2026-11-27", -100000, "ACH Electronic Debit - SOME CREDIT U MTGPAYMENT", Kind.LOAN_PAYMENT);
        Txn stray = txn(CITI_CHK, "2026-12-20", -2600.40, "SOME CREDIT U MTGPAYMENT", Kind.LOAN_PAYMENT);
        List<Matcher.Proposal> ps = Matcher.run(List.of(debit, interest, principal, prepay, prepayCent, bigDebit, stray), List.of(), Set.of());
        List<Matcher.Proposal> loans = ps.stream().filter(p -> p.type() == Matcher.Type.LOAN_PAYMENT).toList();
        assertEquals(2, loans.size());
        Matcher.Proposal regular = loans.stream().filter(p -> p.txnIds().contains(debit.id())).findFirst().orElseThrow();
        assertEquals(List.of(debit.id(), interest.id(), principal.id()), regular.txnIds());
        assertTrue(regular.confidence() >= Matcher.AUTO);
        Matcher.Proposal whole = loans.stream().filter(p -> p.txnIds().contains(bigDebit.id())).findFirst().orElseThrow();
        assertEquals(Set.of(bigDebit.id(), prepay.id(), prepayCent.id()), Set.copyOf(whole.txnIds()));
        assertTrue(loans.stream().noneMatch(p -> p.txnIds().contains(stray.id())));
    }

    @Test
    public void rejectedPairIsNotProposedAgain() {
        Txn debit = txn(CITI_CHK, "2026-11-18", -845.20, "CITI AUTOPAY PAYMENT", Kind.PAYMENT);
        Txn credit = txn(CITI_CARD, "2026-11-19", 845.20, "AUTOPAY AUTO-PMT", Kind.PAYMENT);
        String key = new Matcher.Proposal(Matcher.Type.CARD_PAYMENT, 99, List.of(debit.id(), credit.id()), List.of(), "").key();
        assertTrue(Matcher.run(List.of(debit, credit), List.of(), Set.of(key)).isEmpty());
    }

    @Test
    public void internalTransferAcrossAccountsNotWithinOne() {
        Txn out = txn(CITI_CHK, "2026-11-29", -300, "Transfer to Checking", Kind.TRANSFER);
        Txn in = txn(CITI_CHK2, "2026-11-30", 300, "Transfer From Checking", Kind.TRANSFER);
        Txn sameAccount = txn(CITI_CHK, "2026-11-30", 300, "Transfer From Checking", Kind.TRANSFER);
        Matcher.Proposal p = only(Matcher.run(List.of(out, sameAccount, in), List.of(), Set.of()), Matcher.Type.INTERNAL_TRANSFER);
        assertEquals(List.of(out.id(), in.id()), p.txnIds());
        assertEquals(95, p.confidence());
    }

    @Test
    public void amazonChargeFindsTheItemsShippedTogether() {
        Txn line = txn(CITI_CARD_KNOWN, "2026-11-03", -83.59, "AMAZON RETA* BP4IJ WWW.AMAZON.COWA", Kind.PURCHASE);
        Item a = item(1, "111-1", "2026-11-02", 42.49, "Visa - 1111");
        Item b = item(2, "111-1", "2026-11-02", 41.10, "Visa - 1111");
        Item c = item(3, "111-1", "2026-11-05", 10.00, "Visa - 1111");
        Item store = item(4, "222-2", "2026-11-02", 83.59, "AmazonPLCC - 4444");
        Matcher.Proposal p = only(Matcher.run(List.of(line), List.of(a, b, c, store), Set.of()), Matcher.Type.AMAZON_CHARGE);
        assertEquals(97, p.confidence());
        assertEquals(List.of(1L, 2L), p.itemIds());
    }

    @Test
    public void amazonChargeWithUnknownCardLastFourIsProposedOnly() {
        Txn line = txn(CITI_CARD, "2026-11-03", -42.49, "AMAZON RETA* X WWW.AMAZON.COWA", Kind.PURCHASE);
        Item a = item(1, "111-1", "2026-11-02", 42.49, "Visa - 1111");
        Matcher.Proposal p = only(Matcher.run(List.of(line), List.of(a), Set.of()), Matcher.Type.AMAZON_CHARGE);
        assertEquals(85, p.confidence());
    }

    @Test
    public void amazonChargeSkipsMismatchedCardAndServiceLines() {
        Txn line = txn(CITI_CARD_KNOWN, "2026-11-03", -42.49, "AMAZON RETA* X WWW.AMAZON.COWA", Kind.PURCHASE);
        Txn aws = txn(CITI_CARD_KNOWN, "2026-11-03", -2.20, "Amazon web services aws.amazon.coWA", Kind.PURCHASE);
        Item other = item(1, "111-1", "2026-11-02", 42.49, "Visa - 5555");
        Item two = item(2, "111-2", "2026-11-02", 2.20, "Visa - 1111");
        assertTrue(Matcher.run(List.of(line, aws), List.of(other, two), Set.of()).isEmpty());
    }

    @Test
    public void refundTakesTheOriginalPurchase() {
        Txn buy = txn(CHASE_CARD, "2026-09-28", -742.18, "TRAVEL SITE 70000000000011", Kind.PURCHASE);
        Txn refund = txn(CHASE_CARD, "2026-11-01", 742.18, "TRAVEL SITE 70000000000099", Kind.REFUND);
        Matcher.Proposal p = only(Matcher.run(List.of(buy, refund), List.of(), Set.of()), Matcher.Type.REFUND_OF);
        assertEquals(List.of(buy.id(), refund.id()), p.txnIds());
    }

    @Test
    public void foreignFeeAttachesToItsPurchase() {
        Txn buy = txn(CHASE_CARD, "2026-10-20", -120.00, "SOME BISTRO PARIS", Kind.PURCHASE);
        Txn otherBuy = txn(CHASE_CARD, "2026-10-20", -50.00, "SOME SHOP PARIS", Kind.PURCHASE);
        Txn fee = txn(CHASE_CARD, "2026-10-20", -3.60, "FOREIGN TRANSACTION FEE", Kind.FEE);
        Matcher.Proposal p = only(Matcher.run(List.of(buy, otherBuy, fee), List.of(), Set.of()), Matcher.Type.FEE_OF);
        assertEquals(List.of(buy.id(), fee.id()), p.txnIds());
    }
}
