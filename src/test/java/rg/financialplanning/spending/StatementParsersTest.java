package rg.financialplanning.spending;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.junit.Assert.*;

public class StatementParsersTest {

    static ParsedFile parse(String name, String text) {
        return StatementParsers.parse(name, text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void citiCardHasMemberAndDebitCreditColumns() {
        ParsedFile f = parse("Year to date.CSV",
                "Status,Date,Description,Debit,Credit,Member Name\n"
                + "Cleared,11/30/2026,\"COFFEE PLACE 12 ANYTOWN NJ\",8.23,,MEMBER ONE\n"
                + "Cleared,11/28/2026,\"AUTOPAY 000000000000 AUTOPAY AUTO-PMT\",,1234.56,MEMBER ONE\n");
        assertEquals(StatementFormat.CITI_CARD, f.format);
        assertEquals("Citi", f.institution);
        assertEquals(ParsedFile.AccountKind.CARD, f.accountKind);
        assertNull(f.last4);
        assertEquals(2, f.txns.size());
        assertEquals(-8.23, f.txns.get(0).amount(), 1e-9);
        assertEquals(LocalDate.of(2026, 11, 30), f.txns.get(0).postedDate());
        assertEquals("MEMBER ONE", f.txns.get(0).holder());
        assertEquals(1234.56, f.txns.get(1).amount(), 1e-9);
        assertEquals("citi-card", f.accountKey());
    }

    @Test
    public void citiCheckingUsesDashedDatesAndTrailingComma() {
        ParsedFile f = parse("CHK_1234_CURRENT_VIEW.csv",
                "Status,Date,Description,Debit,Credit\n"
                + "Cleared,11-30-2026,\"Transfer From Checking 11/29 04:55p #2286 ONLINE Reference # 000637\",,300.00,\n"
                + "Cleared,11-24-2026,\"D9288 RIDE SHARE *1 RIDE 11-20 ANYTOWN CA 26 : Mobile Purchase Sign Based 11/20 10:11a #2286 \",71.93,,\n");
        assertEquals(StatementFormat.CITI_CHECKING, f.format);
        assertEquals("1234", f.last4);
        assertEquals("citi-checking-1234", f.accountKey());
        assertEquals(300.00, f.txns.get(0).amount(), 1e-9);
        assertEquals(-71.93, f.txns.get(1).amount(), 1e-9);
        assertEquals(LocalDate.of(2026, 11, 24), f.txns.get(1).postedDate());
    }

    @Test
    public void chaseCardKeepsCategoryAndType() {
        ParsedFile f = parse("Chase1234_Activity_20261202.csv",
                "Transaction Date,Post Date,Description,Category,Type,Amount,Memo\n"
                + "11/24/2026,11/25/2026,AUTOMATIC PAYMENT - THANK,,Payment,86.75,\n"
                + "11/01/2026,11/02/2026,TRAVEL SITE 70000000000011,Travel,Return,742.18,\n"
                + "10/20/2026,10/21/2026,FOREIGN TRANSACTION FEE,Fees & Adjustments,Fee,-3.60,\n"
                + "10/20/2026,10/21/2026,SOME BISTRO PARIS,Food & Drink,Sale,-120.00,\n");
        assertEquals(StatementFormat.CHASE_CARD, f.format);
        assertEquals("1234", f.last4);
        assertEquals(ParsedFile.AccountKind.CARD, f.accountKind);
        RawTxn sale = f.txns.get(3);
        assertEquals(-120.00, sale.amount(), 1e-9);
        assertEquals(LocalDate.of(2026, 10, 20), sale.txnDate());
        assertEquals(LocalDate.of(2026, 10, 21), sale.postedDate());
        assertEquals("Food & Drink", sale.bankCategory());
        assertEquals("Sale", sale.bankType());
        assertEquals("Payment", f.txns.get(0).bankType());
    }

    @Test
    public void chaseCheckingCarriesBalance() {
        ParsedFile f = parse("Chase5678_Activity_20261202.csv",
                "Details,Posting Date,Description,Amount,Type,Balance,Check or Slip #\n"
                + "DEBIT,11/27/2026,\"MONTHLY SERVICE FEE\",-15.00,FEE_TRANSACTION,322.76,,\n"
                + "CREDIT,11/26/2026,\"Online Transfer from SAV ...1111 transaction#: 2\",500.00,ACCT_XFER,337.76,,\n");
        assertEquals(StatementFormat.CHASE_CHECKING, f.format);
        assertEquals(ParsedFile.AccountKind.CHECKING, f.accountKind);
        assertEquals("5678", f.last4);
        assertEquals(322.76, f.txns.get(0).balance(), 1e-9);
        assertEquals("FEE_TRANSACTION", f.txns.get(0).bankType());
        assertEquals(500.00, f.txns.get(1).amount(), 1e-9);
    }

    @Test
    public void bofaCardMonthlyFile() {
        ParsedFile f = parse("April2026_4321.csv",
                "Posted Date,Reference Number,Payee,Address,Amount\n"
                + "04/25/2026,10000000000000000000001,\"PAYMENT - THANK YOU\",\"\",506.18\n"
                + "04/25/2026,20000000000000000000002,\"HOTEL SOMEWHERE WEST LAKE HILTX\",\"WEST LAKE HIL TX \",-33.15\n");
        assertEquals(StatementFormat.BOFA_CARD, f.format);
        assertEquals("4321", f.last4);
        assertEquals("bankofamerica-card-4321", f.accountKey());
        assertEquals(-33.15, f.txns.get(1).amount(), 1e-9);
        assertEquals("20000000000000000000002", f.txns.get(1).reference());
    }

    @Test
    public void bofaTextStatementParsesFixedWidthLines() {
        String text = "Description                                                                         Summary Amt.\n"
                + "Beginning balance as of 11/03/2025                                                     1,000.00\n"
                + "Total credits                                                                              1.00\n"
                + "\n"
                + "Date        Description                                                                   Amount  Running Bal.\n"
                + "11/03/2025  Beginning balance as of 11/03/2025                                                        1,000.00\n"
                + "11/07/2025  WATER CO DES:WATER ID:100001 INDN:SOMEONE CO ID:1000000002 WEB                 -187.65       812.35\n"
                + "11/10/2025  Zelle payment to PLUMBER LLC for \"\"Sprinklers\"\"; Conf# abcdef123               -10.00       802.35\n"
                + "11/14/2025  EMPLOYER INC DES:PAYROLL ID:600000001 INDN:SOMEONE CO ID:1100000003 PPD       5,210.40     6,012.75\n";
        ParsedFile f = parse("stmt.txt", text);
        assertEquals(StatementFormat.BOFA_TEXT_STATEMENT, f.format);
        assertEquals(ParsedFile.AccountKind.CHECKING, f.accountKind);
        assertNull(f.last4);
        assertEquals(3, f.txns.size());
        assertEquals(-187.65, f.txns.get(0).amount(), 1e-9);
        assertEquals(812.35, f.txns.get(0).balance(), 1e-9);
        assertEquals(5210.40, f.txns.get(2).amount(), 1e-9);
        assertEquals("Zelle payment to PLUMBER LLC for \"Sprinklers\"; Conf# abcdef123", f.txns.get(1).description());
    }

    @Test
    public void bofaTextStatementWithOnlyInterestIsSavings() {
        String text = "Description                                                                         Summary Amt.\n"
                + "Beginning balance as of 11/03/2025                                                        616.09\n"
                + "Date        Description                                                                   Amount  Running Bal.\n"
                + "11/05/2025  Interest Earned                                                                 0.02        616.11\n"
                + "12/09/2025  Interest Earned                                                                 0.02        616.13\n";
        ParsedFile f = parse("stmt (2).txt", text);
        assertEquals(ParsedFile.AccountKind.SAVINGS, f.accountKind);
        assertEquals(2, f.txns.size());
    }

    @Test
    public void amazonOrdersAndRefunds() {
        String orders = "﻿ASIN,\"Billing Address\",Currency,Department,\"Order Date\",\"Order ID\",\"Order Status\",\"Original Quantity\",\"Payment Method Type\",\"Product Name\",\"Ship Date\",\"Shipment Item Subtotal\",\"Total Amount\",Website\n"
                + "B000000001,\"X\",USD,Kitchen,2026-07-19T15:31:10Z,111-0000000-0000001,Closed,1,\"Visa - 1234\",\"A kettle, 1.7 L\",2026-07-20T01:26:28.928Z,60.49,60.49,Amazon.com\n"
                + "B000000002,\"X\",USD,Grocery,2026-07-21T10:00:00Z,111-0000000-0000002,Closed,2,\"AmazonPLCC - 9999 and Gift Certificate/Card\",\"Oats\",2026-07-21T12:00:00Z,8.29,8.29,wholefoods.com\n"
                + "B000000003,\"X\",USD,Not Available,2026-07-22T10:00:00Z,111-0000000-0000003,Cancelled,1,\"Not Available\",\"Cancelled thing\",Not Available,Not Available,0,Amazon.com\n";
        ParsedFile f = parse("Order History.csv", orders);
        assertEquals(StatementFormat.AMAZON_ORDERS, f.format);
        assertEquals(3, f.items.size());
        AmazonItem kettle = f.items.get(0);
        assertEquals("1234", kettle.paymentLast4());
        assertEquals(60.49, kettle.itemTotal(), 1e-9);
        assertEquals(LocalDate.of(2026, 7, 20), kettle.shipDate());
        assertEquals("Kitchen", kettle.department());
        assertTrue(AmazonItem.storeCard(f.items.get(1).paymentMethod()));
        assertEquals("9999", f.items.get(1).paymentLast4());
        assertEquals(2, f.items.get(1).quantity());
        assertTrue(f.items.get(2).cancelled());
        assertNull(f.items.get(2).shipDate());

        String refunds = "﻿\"Creation Date\",Currency,\"Direct Debit Refund Amount\",\"Disbursement Type\",\"Order ID\",\"Payment Status\",Quantity,\"Refund Amount\",\"Refund Date\",\"Reversal Amount State\",\"Reversal Reason\",\"Reversal Status\",Website\n"
                + "2026-09-26T17:34:25Z,USD,0,Refund,111-0000000-0000001,Completed,1,60.49,2026-09-26T22:14:37Z,Final,\"Unwanted\",Completed,Amazon.com\n";
        ParsedFile r = parse("Refund Details.csv", refunds);
        assertEquals(StatementFormat.AMAZON_REFUNDS, r.format);
        assertEquals(1, r.refunds.size());
        assertEquals(60.49, r.refunds.get(0).amount(), 1e-9);
        assertEquals(LocalDate.of(2026, 9, 26), r.refunds.get(0).refundDate());
    }

    @Test
    public void mortgageHistorySplitsEachPaymentIntoItsParts() {
        String text = "Mortgage Loan D...4444\r\nPosted Transactions\r\nTransaction History\r\n"
                + "Date\tDescription\tPrincipal\tInterest\tEscrow\tAmount\t\r\n"
                + "12/01/2026\tRegular Payment\t-$1,250.15\t-$1,650.25\t$0.00\t-$2,900.40\r\n"
                + "11/27/2026\tPrincipal Reduction\t-$9,999.99\t$0.00\t$0.00\t-$9,999.99\r\n"
                + "03/27/2026\tRegular Payment\t$0.00\t$0.00\t$0.00\t-$65.17\r\n"
                + "02/09/2026\tRegular Payment\t-$1,000.00\t-$1,600.00\t-$300.40\t-$2,900.40\r\n";
        ParsedFile f = parse("Mortgage.txt", text);
        assertEquals(StatementFormat.MORTGAGE_HISTORY, f.format);
        assertEquals(ParsedFile.AccountKind.LOAN, f.accountKind);
        assertEquals("4444", f.last4);
        assertEquals("mortgage-loan-4444", f.accountKey());
        assertEquals("Mortgage ·4444", f.accountLabel());
        assertEquals(7, f.txns.size());
        assertEquals("Regular Payment · interest", f.txns.get(0).description());
        assertEquals(-1650.25, f.txns.get(0).amount(), 1e-9);
        assertEquals("Regular Payment · principal", f.txns.get(1).description());
        assertEquals(-1250.15, f.txns.get(1).amount(), 1e-9);
        assertEquals(LocalDate.of(2026, 12, 1), f.txns.get(1).postedDate());
        assertEquals("Principal Reduction · principal", f.txns.get(2).description());
        assertEquals(-9999.99, f.txns.get(2).amount(), 1e-9);
        assertEquals("Regular Payment · unallocated", f.txns.get(3).description());
        assertEquals(-65.17, f.txns.get(3).amount(), 1e-9);
        assertEquals("Regular Payment · escrow", f.txns.get(5).description());
        assertEquals(-300.40, f.txns.get(5).amount(), 1e-9);
    }

    @Test
    public void unknownLayoutIsReportedNotGuessed() {
        ParsedFile f = parse("something.csv", "a,b,c\n1,2,3\n");
        assertEquals(StatementFormat.UNKNOWN, f.format);
        assertEquals(0, f.rowsRead());
    }
}
