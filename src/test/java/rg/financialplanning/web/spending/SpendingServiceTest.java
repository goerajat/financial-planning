package rg.financialplanning.web.spending;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import rg.financialplanning.spending.Categories;
import rg.financialplanning.spending.Kind;
import rg.financialplanning.spending.Stored.Account;
import rg.financialplanning.web.db.Database;
import rg.financialplanning.web.spending.SpendingService.ImportResult;
import rg.financialplanning.web.spending.SpendingService.Line;
import rg.financialplanning.web.spending.SpendingService.LinesResponse;
import rg.financialplanning.web.spending.SpendingService.ReviewResponse;
import rg.financialplanning.web.spending.SpendingService.Upload;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

/** Imports a small synthetic household through the whole pipeline. No real data. */
public class SpendingServiceTest {

    private Path dir;
    private Database db;
    private SpendingService service;

    static final String CITI_CHK =
            "Status,Date,Description,Debit,Credit\n"
            + "Cleared,11-18-2026,\"CITI AUTOPAY PAYMENT 000000001 : ACH Electronic Debit \",845.20,,\n"
            + "Cleared,11-05-2026,\"AMZ_STORECRD_PMT PAYMENT 000000002 : ACH Electronic Debit \",1310.55,,\n"
            + "Cleared,11-29-2026,\"Transfer to Checking 11/29 04:55p #2286 ONLINE Reference # 000637\",300.00,,\n"
            + "Cleared,11-17-2026,\"Zelle payment to PLUMBER LLC for \"\"Sprinklers\"\"; Conf# abc\",900.00,,\n"
            + "Cleared,11-14-2026,\"EMPLOYER INC PAYROLL 000000003 : ACH Electronic Credit \",,5210.40,\n"
            + "Cleared,11-12-2026,\"WATER CO BILL PAYMENT 000000004 : ACH Electronic Debit \",187.65,,\n";

    static final String CITI_CHK2 =
            "Status,Date,Description,Debit,Credit\n"
            + "Cleared,11-30-2026,\"Transfer From Checking 11/29 04:55p #2286 ONLINE Reference # 000637\",,300.00,\n"
            + "Cleared,11-24-2026,\"D9288 TRADER JOE S #18 1234 UBERKELEY CAUS07 : Mobile Purchase Sign Based 11/20 10:11a #2286 \",71.93,,\n";

    static final String CITI_CARD =
            "Status,Date,Description,Debit,Credit,Member Name\n"
            + "Cleared,11/19/2026,\"AUTOPAY 000000000000 AUTOPAY AUTO-PMT\",,845.20,MEMBER ONE\n"
            + "Cleared,11/03/2026,\"AMAZON RETA* BP4IJ WWW.AMAZON.COWA\",83.59,,MEMBER ONE\n"
            + "Cleared,11/03/2026,\"AMAZON RETA* ZZZZZ WWW.AMAZON.COWA\",42.49,,MEMBER TWO\n"
            + "Cleared,11/02/2026,\"COFFEE PLACE 12 ANYTOWN NJ\",8.23,,MEMBER ONE\n"
            + "Cleared,11/01/2026,\"Netflix 1 8445052993 CA\",29.25,,MEMBER ONE\n";

    static final String CHASE_CARD =
            "Transaction Date,Post Date,Description,Category,Type,Amount,Memo\n"
            + "11/01/2026,11/02/2026,TRAVEL SITE 70000000000011,Travel,Return,742.18,\n"
            + "09/28/2026,09/29/2026,TRAVEL SITE 70000000000011,Travel,Sale,-742.18,\n"
            + "10/20/2026,10/21/2026,FOREIGN TRANSACTION FEE,Fees & Adjustments,Fee,-3.60,\n"
            + "10/20/2026,10/21/2026,SOME BISTRO PARIS,Food & Drink,Sale,-120.00,\n";

    static final String AMAZON =
            "﻿ASIN,Department,\"Order Date\",\"Order ID\",\"Order Status\",\"Original Quantity\",\"Payment Method Type\",\"Product Name\",\"Ship Date\",\"Total Amount\",Website\n"
            + "B1,Kitchen,2026-11-01T15:31:10Z,111-1,Closed,1,\"Visa - 1111\",\"Mixing bowls\",2026-11-02T01:00:00Z,42.49,Amazon.com\n"
            + "B2,Kitchen,2026-11-01T15:31:10Z,111-1,Closed,1,\"Visa - 1111\",\"Kettle\",2026-11-02T01:00:00Z,41.10,Amazon.com\n"
            + "B3,Health and Beauty,2026-10-30T10:00:00Z,111-2,Closed,1,\"Visa - 1111\",\"Vitamins\",2026-10-31T01:00:00Z,42.49,Amazon.com\n"
            + "B4,Tools & Home Improvement,2026-10-14T10:00:00Z,111-3,Closed,1,\"AmazonPLCC - 4444\",\"Drill\",2026-10-15T01:00:00Z,99.00,Amazon.com\n"
            + "B5,Not Available,2026-10-27T10:00:00Z,111-4,Closed,1,\"AmazonPLCC - 4444\",\"Oats\",2026-10-27T12:00:00Z,8.29,wholefoods.com\n"
            + "B6,Electronics,2026-10-20T10:00:00Z,111-5,Closed,1,\"Visa - 5555\",\"Cable\",2026-10-21T01:00:00Z,12.00,Amazon.com\n";

    static final String AMAZON_REFUNDS =
            "﻿\"Creation Date\",Currency,\"Disbursement Type\",\"Order ID\",\"Payment Status\",Quantity,\"Refund Amount\",\"Refund Date\",Website\n"
            + "2026-11-02T17:34:25Z,USD,Refund,111-3,Completed,1,99.00,2026-11-02T22:14:37Z,Amazon.com\n"
            + "2026-11-04T17:34:25Z,USD,Refund,111-2,Completed,1,42.49,2026-11-04T22:14:37Z,Amazon.com\n";

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("spending-test");
        db = new Database(dir.resolve("planner.db"));
        service = new SpendingService(new SpendingRepository(db));
    }

    @After
    public void tearDown() throws IOException {
        db.close();
        try (var files = Files.walk(dir)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }

    static Upload up(String name, String text) {
        return new Upload(name, text.getBytes(StandardCharsets.UTF_8));
    }

    private ImportResult importAll() {
        return service.importFiles(List.of(
                up("CHK_2222_CURRENT_VIEW.csv", CITI_CHK),
                up("CHK_3333_CURRENT_VIEW.csv", CITI_CHK2),
                up("Year to date.CSV", CITI_CARD),
                up("Chase6666_Activity_20261202.csv", CHASE_CARD),
                up("Your Orders/Your Amazon Orders/Order History.csv", AMAZON),
                up("Your Orders/Your Returns & Refunds/Refund Details.csv", AMAZON_REFUNDS)));
    }

    private static Map<String, Line> byMerchant(LinesResponse r) {
        return r.lines().stream().collect(Collectors.toMap(l -> l.merchant() + "|" + l.date() + "|" + l.amount(), l -> l, (a, b) -> a));
    }

    private static Line find(LinesResponse r, String merchantContains, double amount) {
        return r.lines().stream().filter(l -> l.merchant().contains(merchantContains) && Math.abs(l.amount() - amount) < 0.005).findFirst().orElse(null);
    }

    @Test
    public void importRecognisesAccountsAndDedupesOnReimport() {
        ImportResult first = importAll();
        assertEquals(6, first.files().size());
        assertEquals(6 + 2 + 5 + 4 + 6 + 2, first.rowsRead());
        assertEquals(first.rowsRead(), first.rowsNew());
        List<Account> accounts = service.accounts();
        assertEquals(4, accounts.size());
        assertTrue(accounts.stream().anyMatch(a -> a.key().equals("citi-checking-2222")));
        assertTrue(accounts.stream().anyMatch(a -> a.key().equals("chase-card-6666") && "6666".equals(a.last4())));

        ImportResult again = importAll();
        assertEquals(0, again.rowsNew());
        assertEquals(first.rowsRead(), again.rowsRead());
    }

    static final String MORTGAGE =
            "Mortgage Loan D...4444\r\nPosted Transactions\r\nTransaction History\r\n"
            + "Date\tDescription\tPrincipal\tInterest\tEscrow\tAmount\t\r\n"
            + "11/02/2026\tRegular Payment\t-$1,200.15\t-$1,400.25\t$0.00\t-$2,600.40\r\n"
            + "10/27/2026\tPrincipal Reduction\t-$49,999.99\t$0.00\t$0.00\t-$49,999.99\r\n"
            + "10/27/2026\tPrincipal Reduction\t-$0.01\t$0.00\t$0.00\t-$0.01\r\n";

    static final String BOFA_WITH_MORTGAGE =
            "Description                                                                         Summary Amt.\n"
            + "Beginning balance as of 10/01/2026                                                   100,000.00\n"
            + "Date        Description                                                                   Amount  Running Bal.\n"
            + "10/27/2026  SOME CREDIT U DES:MTGPAYMENT ID:1 INDN:SOMEONE CO ID:2 PPD                 -50,000.00    50,000.00\n"
            + "11/03/2026  SOME CREDIT U DES:MTGPAYMENT ID:1 INDN:SOMEONE CO ID:2 PPD                  -2,600.40    47,399.60\n"
            + "11/10/2026  Zelle payment to PLUMBER LLC for \"\"Sprinklers\"\"; Conf# abcdef123               -10.00    47,389.60\n";

    @Test
    public void mortgageInterestCountsAndThePaymentsStepAside() {
        service.importFiles(List.of(up("stmt.txt", BOFA_WITH_MORTGAGE), up("Mortgage.txt", MORTGAGE)));
        LinesResponse all = service.lines(null, null, true);
        assertTrue(service.accounts().stream().anyMatch(a -> a.key().equals("mortgage-loan-4444") && a.loan()));

        Line interest = find(all, "INTEREST", -1400.25);
        assertEquals(Kind.LOAN_INTEREST.name(), interest.kind());
        assertTrue(interest.counted());
        assertEquals(Categories.MORTGAGE_INTEREST, interest.category());
        Line principal = find(all, "PRINCIPAL", -1200.15);
        assertFalse(principal.counted());
        assertFalse(find(all, "PRINCIPAL", -49999.99).counted());

        Line regular = find(all, "SOME CREDIT", -2600.40);
        assertEquals(Kind.LOAN_PAYMENT.name(), regular.kind());
        assertFalse(regular.counted());
        assertEquals("LOAN_PAYMENT", regular.matchType());
        assertEquals(regular.matchId(), interest.matchId());
        Line prepay = find(all, "SOME CREDIT", -50000);
        assertFalse(prepay.counted());
        assertEquals("LOAN_PAYMENT", prepay.matchType());

        ReviewResponse review = service.review();
        assertTrue(review.unmatchedPayments().isEmpty());
        assertTrue(review.proposed().isEmpty());
        double spend = service.lines(null, null, false).lines().stream().mapToDouble(Line::amount).sum();
        assertEquals(-1400.25 - 10.00, spend, 0.005);
    }

    @Test
    public void matchesAreAppliedAndTransfersExcluded() {
        importAll();
        LinesResponse all = service.lines(null, null, true);
        LinesResponse counted = service.lines(null, null, false);

        // Card payment: both sides excluded.
        Line autopayDebit = find(all, "CITI AUTOPAY", -845.20);
        Line autopayCredit = find(all, "AUTOPAY", 845.20);
        assertFalse(autopayDebit.counted());
        assertEquals("CARD_PAYMENT", autopayDebit.matchType());
        assertFalse(autopayCredit.counted());
        assertEquals(autopayDebit.matchId(), autopayCredit.matchId());

        // Store card payment excluded on its own, store-card orders counted, incl. the Whole Foods one as groceries.
        Line storePayment = find(all, "AMZ_STORECRD", -1310.55);
        assertFalse(storePayment.counted());
        Line drill = all.lines().stream().filter(l -> "Drill".equals(l.product())).findFirst().orElseThrow();
        assertTrue(drill.counted());
        assertEquals(Categories.HOME, drill.category());
        Line oats = all.lines().stream().filter(l -> "Oats".equals(l.product())).findFirst().orElseThrow();
        assertTrue(oats.counted());
        assertEquals(Categories.GROCERIES, oats.category());

        // Internal transfer across the two Citi checking accounts excluded; payroll and the incoming side excluded.
        assertFalse(find(all, "TRANSFER TO CHECKING", -300).counted());
        assertFalse(find(all, "TRANSFER FROM CHECKING", 300).counted());
        assertFalse(find(all, "EMPLOYER", 5210.40).counted());

        // Zelle out counted under People; the plumber can be re-ruled later.
        Line zelle = find(all, "PLUMBER", -900);
        assertTrue(zelle.counted());
        assertEquals(Categories.PEOPLE, zelle.category());
        assertEquals("To PLUMBER LLC", zelle.merchant());

        // Refund inherits the purchase's category; the fee inherits the bistro's.
        Line refund = find(all, "TRAVEL SITE", 742.18);
        assertEquals("REFUND_OF", refund.matchType());
        assertEquals(Categories.TRAVEL, refund.category());
        Line fee = find(all, "FOREIGN TRANSACTION FEE", -3.60);
        assertEquals("FEE_OF", fee.matchType());
        assertEquals(Categories.DINING, fee.category());

        // The Citi card said no last four; two Amazon charges fit Visa 1111 orders, so it learned it and the charges
        // were matched: the card lines are excluded and the items counted; the Visa 5555 item counts on its own.
        Account citiCard = service.accounts().stream().filter(a -> a.key().equals("citi-card")).findFirst().orElseThrow();
        assertEquals("1111", citiCard.last4());
        Line amazon1 = find(all, "AMAZON RETA AMAZON.COM", -83.59);
        assertFalse(amazon1.counted());
        assertEquals("AMAZON_CHARGE", amazon1.matchType());
        Line bowls = all.lines().stream().filter(l -> "Mixing bowls".equals(l.product())).findFirst().orElseThrow();
        assertTrue(bowls.counted());
        assertEquals(amazon1.matchId(), bowls.matchId());
        Line vitamins = all.lines().stream().filter(l -> "Vitamins".equals(l.product())).findFirst().orElseThrow();
        assertTrue(vitamins.counted());
        Line cable = all.lines().stream().filter(l -> "Cable".equals(l.product())).findFirst().orElseThrow();
        assertTrue(cable.counted());
        assertNull(cable.matchId());

        // Amazon refunds count only for orders that count: 111-3 (store card) yes; 111-2 is matched, so also yes.
        List<Line> refunds = all.lines().stream().filter(l -> l.source().equals("amazonRefund")).toList();
        assertEquals(2, refunds.size());
        assertTrue(refunds.stream().allMatch(Line::counted));

        // Counted view holds no excluded lines and nets to the spending we expect.
        assertTrue(counted.lines().stream().allMatch(Line::counted));
        double total = counted.lines().stream().mapToDouble(Line::amount).sum();
        // out: water 187.65, zelle 900, trader joe 71.93, coffee 8.23, netflix 29.25, bistro 120, fee 3.60, travel 742.18,
        //      items 42.49+41.10+42.49+99+8.29+12; in: travel refund 742.18, amazon refunds 99 + 42.49
        double expected = -(187.65 + 900 + 71.93 + 8.23 + 29.25 + 120 + 3.60 + 742.18 + 42.49 + 41.10 + 42.49 + 99 + 8.29 + 12)
                + 742.18 + 99 + 42.49;
        assertEquals(expected, total, 0.01);
        assertEquals(1310.55, all.stats().storeCardPayments(), 0.001);
        assertEquals(107.29, all.stats().storeCardOrders(), 0.001);
    }

    @Test
    public void reviewRulesAndDecisions() {
        importAll();
        ReviewResponse review = service.review();
        assertTrue(review.proposed().isEmpty());
        assertTrue(review.applied().stream().anyMatch(m -> m.type().equals("CARD_PAYMENT")));
        assertTrue(review.unmatchedPayments().isEmpty());
        assertEquals(Categories.UTILITIES, find(service.lines(null, null, true), "WATER CO", -187.65).category());

        // Teach a rule: the plumber is home services. It applies now and to future imports.
        LinesResponse before = service.lines(null, null, true);
        Line zelle = find(before, "PLUMBER", -900);
        service.updateLine(zelle.id(), new SpendingService.LineUpdate(Categories.HOME, null, "PLUMBER LLC"));
        LinesResponse after = service.lines(null, null, true);
        assertEquals(Categories.HOME, find(after, "PLUMBER", -900).category());
        assertEquals(1, service.review().rules().size());

        // Reject the card-payment match: both sides come back as counted payments, and the pair is not proposed again.
        long matchId = find(after, "CITI AUTOPAY", -845.20).matchId();
        service.decide(matchId, false);
        LinesResponse rejected = service.lines(null, null, true);
        assertTrue(find(rejected, "CITI AUTOPAY", -845.20).counted());
        assertNull(find(rejected, "CITI AUTOPAY", -845.20).matchId());
        assertEquals(2, service.review().unmatchedPayments().size());

        // Forget the rejection: the matcher pairs them again.
        service.forget(matchId);
        LinesResponse back = service.lines(null, null, true);
        assertFalse(find(back, "CITI AUTOPAY", -845.20).counted());

        // A manual category survives a rematch.
        Line coffee = find(back, "COFFEE PLACE", -8.23);
        service.updateLine(coffee.id(), new SpendingService.LineUpdate(Categories.ENTERTAINMENT, null, null));
        service.rematch();
        assertEquals(Categories.ENTERTAINMENT, find(service.lines(null, null, true), "COFFEE PLACE", -8.23).category());
        assertEquals(Kind.PURCHASE.name(), coffee.kind());
    }
}
