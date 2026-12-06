package rg.financialplanning.export;

import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfOutline;
import com.itextpdf.kernel.pdf.PdfReader;
import com.itextpdf.kernel.pdf.canvas.parser.PdfTextExtractor;
import org.junit.Test;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

public class PdfExporterTest {

    private static YearlySummary[] longPlan() {
        Person p = new Person("Avery", 1973);
        YearlySummary[] s = new YearlySummary[14];
        for (int i = 0; i < s.length; i++) {
            int yr = 2034 + i;
            s[i] = PlanFactsTest.year(yr, yr <= 2035 ? 300_000 : 0, yr >= 2039 ? 60_000 : 0, p, 50_000 + 100_000 * i);
        }
        return s;
    }

    private static List<String> pages(Path file) throws Exception {
        List<String> out = new ArrayList<>();
        try (PdfDocument pdf = new PdfDocument(new PdfReader(file.toFile()))) {
            for (int i = 1; i <= pdf.getNumberOfPages(); i++) out.add(PdfTextExtractor.getTextFromPage(pdf.getPage(i)));
        }
        return out;
    }

    @Test
    public void summaryPageContentsAndBookmarksPointAtTheRightPages() throws Exception {
        Path file = Files.createTempFile("plan", ".pdf");
        try {
            YearlySummary[] s = longPlan();
            FinancialPlanInputs inputs = new FinancialPlanInputs(List.of(), List.of(new Person("Avery", 1973)),
                    Map.of(ItemType.EXPENSE, 3.0));
            PdfNarrative n = new PdfNarrative("Wages carry the plan to 2035, then the accounts do.",
                    List.of("One.", "Two.", "Three.", "Four?"), PlanFacts.of(s, 0).keyFigures(),
                    "The Roth band widens from 2036.", "Bars pass the line in 2036.", null, "Read the net worth row first.",
                    PdfNarrative.SOURCE_MODEL, null);
            new PdfExporter().exportYearlySummariesToPdf(s, inputs, file, n);
            if (System.getProperty("pdf.keep") != null) Files.copy(file, Path.of(System.getProperty("pdf.keep")), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            List<String> pages = pages(file);
            String first = pages.get(0);
            assertTrue(first, first.contains("Executive Summary"));
            assertTrue(first, first.contains("Wages carry the plan to 2035, then the accounts do."));
            assertTrue(first, first.contains("Key figures"));
            assertTrue(first, first.contains("Contents"));
            assertTrue(first, first.contains("Page 1 of " + pages.size()));
            assertFalse(first, first.contains("was not generated"));

            Matcher m = Pattern.compile("Assets over time\\s+(\\d+)").matcher(first);
            assertTrue(first, m.find());
            int projections = Integer.parseInt(m.group(1));
            assertTrue(pages.get(projections - 1).contains("Assets Over Time"));
            assertTrue("the running header reads the page's title", pages.get(projections - 1).contains("Assets over time"));
            assertTrue("a reading from the planner's figures", pages.get(projections - 1).contains("Net worth grows from"));
            assertTrue("a legend under the chart", pages.get(projections - 1).contains("Taxable (non-qualified)"));
            assertTrue(pages.get(projections - 1).contains("The Roth band widens from 2036."));

            m = Pattern.compile("Cash flow\\s+(\\d+)").matcher(first);
            assertTrue(first, m.find());
            String cashFlow = pages.get(Integer.parseInt(m.group(1)) - 1);
            assertTrue("the chart page carries its own heading", cashFlow.contains("Cash Flow"));
            assertTrue(cashFlow, cashFlow.contains("Bars pass the line in 2036."));

            m = Pattern.compile("Years 2044 to 2047\\s+(\\d+)").matcher(first);
            assertTrue(first, m.find());
            int lastTable = Integer.parseInt(m.group(1));
            assertTrue(lastTable <= pages.size());
            assertTrue(pages.get(lastTable - 1).contains("Cash Flows and Balance Sheet, 2044 to 2047"));
            for (int i = lastTable; i < pages.size(); i++) {
                assertTrue("a page after the last table's first page continues that table: " + pages.get(i),
                        pages.get(i).contains("NET WORTH") || pages.get(i).contains("ASSETS"));
            }

            m = Pattern.compile("Summary table\\s+(\\d+)").matcher(first);
            assertTrue(first, m.find());
            String summaryTable = pages.get(Integer.parseInt(m.group(1)) - 1);
            assertTrue(summaryTable, summaryTable.contains("Summary Table"));
            assertTrue(summaryTable, summaryTable.contains("Read the net worth row first."));
            assertTrue("ages under the year header", summaryTable.contains("Avery age"));
            assertTrue("the running header names the section", summaryTable.contains("Financial Plan Report Summary table")
                    || summaryTable.contains("Summary table"));

            try (PdfDocument pdf = new PdfDocument(new PdfReader(file.toFile()))) {
                List<PdfOutline> marks = pdf.getOutlines(false).getAllChildren();
                List<String> titles = marks.stream().map(PdfOutline::getTitle).toList();
                assertTrue(titles.toString(), titles.containsAll(List.of("Executive summary", "Inputs and assumptions",
                        "Projections", "Cash flow", "Summary table", "Cash flows and balance sheet", "Years 2044 to 2047")));
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void withoutANarrativeThePlannerWritesItsOwnSummary() throws Exception {
        Path file = Files.createTempFile("plan", ".pdf");
        try {
            new PdfExporter().exportYearlySummariesToPdf(longPlan(), file);
            String first = pages(file).get(0);
            assertTrue(first, first.contains("Executive Summary"));
            assertTrue(first, first.contains("was not generated"));
            assertTrue(first, first.contains("Wages end after 2035."));
            assertFalse(first, first.contains("Inputs and assumptions"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void inputsPageShowsAccountsWithTheirCaptureDateAndRatesInPlainWords() throws Exception {
        Path file = Files.createTempFile("plan", ".pdf");
        try {
            YearlySummary[] s = longPlan();
            List<FinancialEntry> entries = List.of(
                    new FinancialEntry("Avery", ItemType.INCOME, "Employer", 300_000, 2034, 2035),
                    new FinancialEntry("Avery", ItemType.NON_QUALIFIED, "Broker Individual", 900_000, 2034, 2047, 0,
                            "aggregator:1", "2034-01-15"),
                    new FinancialEntry("Avery", ItemType.CASH, "Bank Checking", 20_000, 2034, 2047, 0, "aggregator:2", "2034-01-14"),
                    new FinancialEntry("Avery", ItemType.REAL_ESTATE, "Home", 500_000, 2034, 2047),
                    new FinancialEntry("Avery", ItemType.CASH, "Old Savings", 400, 2034, 2047),
                    new FinancialEntry("Avery", ItemType.NON_QUALIFIED, "Stock Grant", 300, 2034, 2047));
            Map<ItemType, Double> rates = new java.util.LinkedHashMap<>();
            rates.put(ItemType.EXPENSE, 3.0);
            rates.put(ItemType.NON_QUALIFIED, 6.5);
            rates.put(ItemType.MORTGAGE_REPAYMENT, 0.0);
            rates.put(ItemType.HEALTH_PREMIUM, 6.0);
            FinancialPlanInputs inputs = new FinancialPlanInputs(entries, List.of(new Person("Avery", 1973)), rates);
            new PdfExporter().exportYearlySummariesToPdf(s, inputs, file);
            if (System.getProperty("pdf.keep") != null) Files.copy(file, Path.of(System.getProperty("pdf.keep")), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            String all = String.join("\n", pages(file));
            assertTrue(all, all.contains("Inputs and Assumptions"));
            assertTrue("as-of in its own column", all.contains("Jan 15, 2034"));
            assertTrue(all, all.contains("Jan 14, 2034"));
            assertTrue(all, all.contains("Broker Individual"));
            assertTrue("largest balance first within a kind, cash before taxable", all.indexOf("Bank Checking") < all.indexOf("Broker Individual"));
            assertTrue("a total under the balances", all.contains("$1,420,700"));
            assertTrue("small balances fold into one line", all.contains("Other small accounts (2)"));
            assertTrue(all, all.contains("$700"));
            assertFalse(all, all.contains("Old Savings"));
            assertTrue(all, all.contains("Taxable accounts 6.5%") || all.contains("Taxable accounts\n6.5%") || all.contains("6.5%"));
            assertTrue(all, all.contains("Living expenses"));
            assertTrue(all, all.contains("Growth of assets"));
            assertFalse("a zero extra-payment rate is noise", all.contains("Extra mortgage payments"));
            assertFalse("no enum names", all.contains("HEALTH_PREMIUM"));
            assertFalse("the date is no longer in the description", all.contains("as of 2034"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    public void estatePageAppearsWithItsChartNoteRowsAndAssumptions() throws Exception {
        Path file = Files.createTempFile("plan", ".pdf");
        try {
            YearlySummary[] s = longPlan();
            for (YearlySummary y : s) {
                y.setLifeInsurance(Map.of("Avery", y.year() <= 2035 ? 1_800_000.0 : 1_500_000.0), Map.of("Avery", 250_000.0));
            }
            rg.financialplanning.life.LifePolicy whole = new rg.financialplanning.life.LifePolicy(1, "Avery", "Whole life",
                    rg.financialplanning.life.LifePolicy.Kind.WHOLE, 0, 0, 0, null,
                    List.of(new rg.financialplanning.life.LifeForecast(1, "Current scale", "illustration of April 2034", true,
                            List.of(new rg.financialplanning.life.LifeForecast.Year(2034, 250_000, 1_500_000)))));
            rg.financialplanning.life.LifePolicy group = new rg.financialplanning.life.LifePolicy(2, "Avery", "Employer",
                    rg.financialplanning.life.LifePolicy.Kind.GROUP, 300_000, 0, 0, null, List.of());
            FinancialPlanInputs inputs = new FinancialPlanInputs(List.of(), List.of(new Person("Avery", 1973)),
                    Map.of(ItemType.EXPENSE, 3.0), List.of(whole, group));
            PdfNarrative n = new PdfNarrative("Headline.", List.of("One.", "Two.", "Three.", "Four?"),
                    PlanFacts.of(s, 0).keyFigures(), "Assets note.", "Cash note.", "The blue line steps down after 2035.",
                    "Tables note.", PdfNarrative.SOURCE_MODEL, null);
            new PdfExporter().exportYearlySummariesToPdf(s, inputs, file, n);
            if (System.getProperty("pdf.keep") != null) Files.copy(file, Path.of(System.getProperty("pdf.keep")), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            List<String> pages = pages(file);
            String first = pages.get(0);
            Matcher m = Pattern.compile("Estate for heirs\\s+(\\d+)").matcher(first);
            assertTrue(first, m.find());
            String estatePage = pages.get(Integer.parseInt(m.group(1)) - 1);
            assertTrue(estatePage, estatePage.contains("Estate for Heirs"));
            assertTrue(estatePage, estatePage.contains("The blue line steps down after 2035."));
            Matcher ma = Pattern.compile("Estate assumptions\\s+(\\d+)").matcher(first);
            assertTrue(first, ma.find());
            String assumptionsPage = pages.get(Integer.parseInt(ma.group(1)) - 1);
            assertEquals("the assumptions follow the chart", Integer.parseInt(m.group(1)) + 1, Integer.parseInt(ma.group(1)));
            assertTrue(assumptionsPage, assumptionsPage.contains("Estate for Heirs: Assumptions"));
            assertTrue("a policy table, not a paragraph per policy", assumptionsPage.contains("Death benefit"));
            assertTrue(assumptionsPage, assumptionsPage.contains("Whole life"));
            assertTrue(assumptionsPage, assumptionsPage.contains("Forecast \"Current scale\""));
            assertTrue(assumptionsPage, assumptionsPage.contains("In force in any year with wages"));
            assertFalse(assumptionsPage, assumptionsPage.contains("group cover on Avery's life"));
            assertTrue(assumptionsPage, assumptionsPage.contains("Not modelled"));
            assertTrue("the estate page reads its own figures", estatePage.contains("Life cover adds"));
            assertTrue("a legend under the chart", estatePage.contains("Added by the policies on Avery"));
            String all = String.join("\n", pages);
            assertTrue(all, all.contains("Death benefit in force, Avery"));
            assertTrue(all, all.contains("ESTATE FOR HEIRS"));
            assertFalse(all, all.contains("Life Insurance Benefits"));
            assertFalse(all, all.contains("SURVIVOR"));
            try (PdfDocument pdf = new PdfDocument(new PdfReader(file.toFile()))) {
                List<String> titles = new ArrayList<>();
                for (PdfOutline o : pdf.getOutlines(false).getAllChildren()) {
                    titles.add(o.getTitle());
                    for (PdfOutline c : o.getAllChildren()) titles.add(c.getTitle());
                }
                assertTrue(titles.toString(), titles.contains("Estate for heirs"));
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
