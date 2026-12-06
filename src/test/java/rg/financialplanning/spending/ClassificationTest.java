package rg.financialplanning.spending;

import org.junit.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.Assert.*;

public class ClassificationTest {

    private static final Categorizer CATEGORIZER = new Categorizer();
    private static final LocalDate D = LocalDate.of(2026, 6, 1);

    private static RawTxn raw(double amount, String description) {
        return new RawTxn(D, D, amount, description, null, null, null, null, null);
    }

    private static RawTxn raw(double amount, String description, String bankCategory, String bankType) {
        return new RawTxn(D, D, amount, description, bankCategory, bankType, null, null, null);
    }

    @Test
    public void normalizerStripsBankWrappersAndLocations() {
        assertEquals("RIDE SHARE 1 RIDE", MerchantNormalizer.normalize("D9288 RIDE SHARE *1 RIDE 11-20 SAN FRANCISCO CA 26 : Mobile Purchase Sign Based 11/20 10:11a #2286 "));
        assertEquals("WATER CO", MerchantNormalizer.normalize("WATER CO DES:WATER ID:10000000000001 INDN:SOMEONE CO ID:1000000002 WEB"));
        assertEquals("BOBBY GS PIZZERIA", MerchantNormalizer.normalize("TST*BOBBY GS PIZZERIA Berkeley CA 1234 : Debit Card Purchase 11/20 #2286"));
        assertEquals("NETFLIX 1", MerchantNormalizer.normalize("Netflix 1 8445052993 CA"));
        assertEquals("AMAZON WEB SERVICES AWS.AMAZON.COM", MerchantNormalizer.normalize("Amazon web services aws.amazon.coWA"));
        assertEquals("AMAZON RETA AMAZON.COM", MerchantNormalizer.normalize("AMAZON RETA* BF2XK8GO0 WWW.AMAZON.COWA"));
        assertEquals("CITI AUTOPAY PAYMENT", MerchantNormalizer.normalize("CITI AUTOPAY PAYMENT 123456789012345 : ACH Electronic Debit"));
    }

    @Test
    public void normalizerNamesTheOtherSideOfZelleAndVenmo() {
        assertEquals("PLUMBER LLC", MerchantNormalizer.p2pCounterparty("Zelle payment to PLUMBER LLC for \"Sprinklers\"; Conf# abcdef123"));
        assertEquals("SOME PERSON", MerchantNormalizer.p2pCounterparty("Zelle payment from SOME PERSON Conf# c2z5qcxsa"));
        assertEquals("FULTON APTS B LLC", MerchantNormalizer.p2pCounterparty("Zelle Recurring payment to FULTON APTS B LLC for \"Rent\"; Conf# x"));
        assertEquals("A FRIEND", MerchantNormalizer.p2pCounterparty("VENMO *A FRIEND 8552 NY 1234 : Debit Card Purchase"));
        assertNull(MerchantNormalizer.p2pCounterparty("SOME SHOP 12 NJ"));
    }

    @Test
    public void kindsFromWording() {
        ParsedFile.AccountKind chk = ParsedFile.AccountKind.CHECKING;
        ParsedFile.AccountKind card = ParsedFile.AccountKind.CARD;
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(1234.56, "AUTOPAY 000000 AUTOPAY AUTO-PMT"), card));
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(86.75, "AUTOMATIC PAYMENT - THANK", null, "Payment"), card));
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(-1234.56, "CITI AUTOPAY PAYMENT 1 : ACH Electronic Debit"), chk));
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(-1310.55, "AMZ_STORECRD_PMT PAYMENT 1 : ACH Electronic Debit"), chk));
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(-500, "CHASE CREDIT CRD AUTOPAY PPD ID: 123", null, "ACH_DEBIT"), chk));
        assertEquals(Kind.PAYMENT, KindDetector.detect(raw(-1650.70, "BANK OF AMERICA CREDIT CARD Bill Payment"), chk));
        assertEquals(Kind.TRANSFER, KindDetector.detect(raw(300, "Transfer From Checking 11/29 04:55p"), chk));
        assertEquals(Kind.TRANSFER, KindDetector.detect(raw(500, "Online Transfer from SAV ...1111", null, "ACCT_XFER"), chk));
        assertEquals(Kind.P2P, KindDetector.detect(raw(-900, "Zelle payment to SOMEONE Conf# abc"), chk));
        assertEquals(Kind.P2P, KindDetector.detect(raw(2450, "Zelle payment from SOMEONE for \"Check 1\"; Conf# abc"), chk));
        assertEquals(Kind.INTEREST, KindDetector.detect(raw(0.01, "INTEREST PAYMENT", null, "MISC_CREDIT"), chk));
        assertEquals(Kind.FEE, KindDetector.detect(raw(-15, "MONTHLY SERVICE FEE", null, "FEE_TRANSACTION"), chk));
        assertEquals(Kind.FEE, KindDetector.detect(raw(-3.6, "FOREIGN TRANSACTION FEE", "Fees & Adjustments", "Fee"), card));
        assertEquals(Kind.INCOME, KindDetector.detect(raw(5210.40, "EMPLOYER INC DES:PAYROLL ID:1 INDN:X CO ID:2 PPD"), chk));
        assertEquals(Kind.REFUND, KindDetector.detect(raw(742.18, "TRAVEL SITE 1", "Travel", "Return"), card));
        assertEquals(Kind.PURCHASE, KindDetector.detect(raw(-8.23, "COFFEE PLACE 12 ANYTOWN NJ"), card));
        assertEquals(Kind.PURCHASE, KindDetector.detect(raw(-71.93, "D9288 RIDE SHARE *1 RIDE : Mobile Purchase Sign Based"), chk));
        assertEquals(Kind.LOAN_PAYMENT, KindDetector.detect(raw(-2600.40, "SOME CREDIT U MTGPAYMENT : ACH Electronic Debit"), chk));
        assertEquals(Kind.LOAN_PAYMENT, KindDetector.detect(raw(-2600.40, "SOME CREDIT U DES:MTGPAYMENT ID:1 INDN:X CO ID:2 PPD"), chk));
        assertEquals(Kind.LOAN_PAYMENT, KindDetector.detect(raw(-1500, "SOME SERVICER MTG DES:MORTG PYMT ID:1 INDN:X CO ID:2 PPD"), chk));
        assertEquals(Kind.LOAN_PAYMENT, KindDetector.detect(raw(-1500, "DOVENMUEHLE MTG ONLINE PMT"), chk));
        ParsedFile.AccountKind loan = ParsedFile.AccountKind.LOAN;
        assertEquals(Kind.LOAN_INTEREST, KindDetector.detect(raw(-1350.10, "Regular Payment" + StatementParsers.LOAN_INTEREST), loan));
        assertEquals(Kind.LOAN_PRINCIPAL, KindDetector.detect(raw(-1250.30, "Regular Payment" + StatementParsers.LOAN_PRINCIPAL), loan));
        assertEquals(Kind.LOAN_PRINCIPAL, KindDetector.detect(raw(-50000, "Principal Reduction" + StatementParsers.LOAN_PRINCIPAL), loan));
        assertEquals(Kind.LOAN_ESCROW, KindDetector.detect(raw(-300, "Regular Payment" + StatementParsers.LOAN_ESCROW), loan));
        assertEquals(Kind.FEE, KindDetector.detect(raw(-65.17, "Regular Payment" + StatementParsers.LOAN_OTHER), loan));
    }

    @Test
    public void loanPartsTakeTheirCategoriesFromTheirKind() {
        assertEquals(Categories.MORTGAGE_INTEREST, CATEGORIZER.categorize(Kind.LOAN_INTEREST, "REGULAR PAYMENT INTEREST", "Regular Payment · interest", null, List.of()).category());
        assertEquals(Categories.HOUSING, CATEGORIZER.categorize(Kind.LOAN_PRINCIPAL, "REGULAR PAYMENT PRINCIPAL", "Regular Payment · principal", null, List.of()).category());
        assertEquals(Categories.HOUSING, CATEGORIZER.categorize(Kind.LOAN_PAYMENT, "SOME CREDIT U MTGPAYMENT", "SOME CREDIT U MTGPAYMENT : ACH Electronic Debit", null, List.of()).category());
    }

    @Test
    public void dictionaryMatchesWholeWordsOnly() {
        assertEquals(Categories.DINING, CATEGORIZER.lookup("DUNKIN 12345"));
        assertEquals(Categories.TRAVEL, CATEGORIZER.lookup("HOLIDAY INN EXPRESS"));
        assertEquals(Categories.GROCERIES, CATEGORIZER.lookup("TRADER JOE S 18"));
        assertEquals(Categories.SUBSCRIPTIONS, CATEGORIZER.lookup("AMAZON WEB SERVICES AWS.AMAZON.COM"));
        assertEquals(Categories.SHOPPING, CATEGORIZER.lookup("AMAZON RETA AMAZON.COM"));
        assertEquals(Categories.TRANSPORT, CATEGORIZER.lookup("NJ EZPASS"));
        assertEquals(Categories.FUEL, CATEGORIZER.lookup("COSTCO GAS 123"));
        assertEquals(Categories.GROCERIES, CATEGORIZER.lookup("COSTCO WHSE 0123"));
        assertNull(CATEGORIZER.lookup("UNKNOWN PLACE"));
    }

    @Test
    public void categorizerOrderIsRulesThenDictionaryThenBank() {
        List<Categorizer.Rule> rules = List.of(new Categorizer.Rule("PLUMBER LLC", Categories.HOME, null));
        assertEquals(Categories.HOME, CATEGORIZER.categorize(Kind.P2P, "To PLUMBER LLC", "Zelle payment to PLUMBER LLC", null, rules).category());
        assertEquals(Categories.PEOPLE, CATEGORIZER.categorize(Kind.P2P, "To SOMEONE", "Zelle payment to SOMEONE", null, rules).category());
        Categorizer.Result bank = CATEGORIZER.categorize(Kind.PURCHASE, "SOME BISTRO", "SOME BISTRO PARIS", "Food & Drink", rules);
        assertEquals(Categories.DINING, bank.category());
        assertEquals(Categorizer.SOURCE_DICTIONARY, bank.source());
        Categorizer.Result bankOnly = CATEGORIZER.categorize(Kind.PURCHASE, "ZXQ", "ZXQ", "Gas", rules);
        assertEquals(Categories.FUEL, bankOnly.category());
        assertEquals(Categorizer.SOURCE_BANK, bankOnly.source());
        assertEquals(Categories.OTHER, CATEGORIZER.categorize(Kind.PURCHASE, "ZXQ", "ZXQ", null, rules).category());
        assertEquals(Categories.CARD_PAYMENTS, CATEGORIZER.categorize(Kind.PAYMENT, "MACYS", "MACYS DES:ONLINE PMT", null, rules).category());
        assertEquals(Categories.FEES, CATEGORIZER.categorize(Kind.FEE, "ODD FEE", "ODD FEE", null, rules).category());
    }

    @Test
    public void amazonItemsFollowDepartmentAndWebsite() {
        AmazonItem kettle = new AmazonItem("1", D, D, "A", "Kettle", "Kitchen", 1, 60.49, "Visa - 1234", "1234", "Amazon.com", "Closed");
        AmazonItem oats = new AmazonItem("2", D, D, "B", "Oats", "Not Available", 1, 8.29, null, null, "wholefoods.com", "Closed");
        AmazonItem misc = new AmazonItem("3", D, D, "C", "Thing", null, 1, 5, null, null, "Amazon.com", "Closed");
        assertEquals(Categories.HOME, CATEGORIZER.categorizeItem(kettle, List.of()).category());
        assertEquals(Categories.GROCERIES, CATEGORIZER.categorizeItem(oats, List.of()).category());
        assertEquals(Categories.SHOPPING, CATEGORIZER.categorizeItem(misc, List.of()).category());
        assertEquals(Categories.HEALTH, CATEGORIZER.categorizeItem(kettle, List.of(new Categorizer.Rule("KETTLE", Categories.HEALTH, null))).category());
    }
}
