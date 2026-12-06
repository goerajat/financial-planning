package rg.financialplanning.export;

import org.junit.Test;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class PlanFactsTest {

    static YearlySummary year(int year, double income, double ss, Person person, double roth) {
        IndividualYearlySummary ind = new IndividualYearlySummary(person, year, income, 1_000_000, 2_000_000, roth, ss);
        YearlySummary y = new YearlySummary(year, income, 120_000, 1_000_000, 2_000_000, roth, 80_000, 600_000, ss, 0,
                Map.of(person.name(), ind));
        y.setFederalIncomeTax(year == 2036 ? 90_000 : 30_000);
        return y;
    }

    static YearlySummary[] plan() {
        Person p = new Person("Avery", 1973);
        YearlySummary[] s = new YearlySummary[6];
        for (int i = 0; i < s.length; i++) {
            int yr = 2034 + i;
            s[i] = year(yr, yr <= 2035 ? 300_000 : 0, yr >= 2039 ? 60_000 : 0, p, 50_000 + 100_000 * i);
            s[i].setMortgageBalance(yr <= 2036 ? 100_000 : 0);
            s[i].setMortgagePayment(yr <= 2036 ? 40_000 : 0);
            if (yr >= 2036) s[i].setHealthPremiums(20_000);
            if (yr == 2036 || yr == 2037) s[i].addNote("Roth conversion: $100k moved from Avery\u2019s retirement account to Roth.");
        }
        s[5].setDeficit(10_000);
        s[4].setIrmaaSurcharge(3_000);
        return s;
    }

    @Test
    public void factsReadTheTurningPointsOffTheProjection() {
        PlanFacts f = PlanFacts.of(plan(), 0);
        assertEquals(2034, f.firstYear());
        assertEquals(2039, f.lastYear());
        assertEquals(2035, f.lastWageYear());
        assertEquals(2036, f.firstGapYear());
        assertEquals(2037, f.mortgagePayoffYear());
        assertEquals(2036, f.maxTaxYear());
        assertEquals(2, f.conversionYears());
        assertEquals(2036, f.firstConversionYear());
        assertEquals(List.of(2039), f.shortfallYears());
        assertEquals(2038, f.firstIrmaaYear());
        assertEquals(2039, f.peakYear());
        assertTrue(f.rothShareEnd() > f.rothShareStart());
    }

    @Test
    public void linesCarryNamesForTheLabelsToReplaceAndFiguresInTheBasis() {
        PlanFacts nominal = PlanFacts.of(plan(), 0);
        String text = String.join("\n", nominal.lines());
        assertTrue(text, text.contains("Dollar basis: nominal dollars."));
        assertTrue(text, text.contains("Avery: age 61 in 2034 and 66 in 2039; last year with wages 2035; Social Security from 2039 at 66; Medicare from 2038."));
        assertTrue(text, text.contains("Mortgage paid off in 2037."));
        assertTrue(text, text.contains("Shortfall in 1 year (2039), $10k in all."));

        PlanFacts today = PlanFacts.of(plan(), 3);
        assertTrue(today.todaysDollars());
        assertTrue(today.endNetWorth() < nominal.endNetWorth());
        assertEquals(nominal.startNetWorth(), today.startNetWorth(), 1e-6);
    }

    @Test
    public void keyFiguresAndFallbackComeFromTheSameFacts() {
        PlanFacts f = PlanFacts.of(plan(), 0);
        List<PdfNarrative.KeyFigure> k = f.keyFigures();
        assertEquals("Net worth, 2039", k.get(0).label());
        assertTrue(k.stream().anyMatch(x -> x.label().equals("Years with a shortfall") && x.value().equals("1")));
        PdfNarrative n = PdfNarrative.fallback(f, "claude not found");
        assertFalse(n.fromModel());
        assertEquals(3, n.summary().size());
        assertTrue(n.summary().get(1).contains("Wages end after 2035."));
        assertEquals(k.size(), n.keyFigures().size());
        assertNull(n.assetsChart());
    }

    @Test
    public void chartReadingsComeFromTheFactsNotTheModel() {
        PlanFacts f = PlanFacts.of(plan(), 0);
        assertTrue(f.assetsInsight(), f.assetsInsight().startsWith("Net worth grows from "));
        assertTrue(f.assetsInsight(), f.assetsInsight().endsWith("by 2039, 47% of assets then in taxable accounts."));
        assertEquals("From 2036 the accounts pay what wages and Social Security do not; 1 year cannot be covered, the first in 2039.",
                f.cashFlowInsight());
        assertNull("no policies, no estate reading", f.estateInsight());

        YearlySummary[] s = plan();
        for (YearlySummary y : s) y.setLifeInsurance(Map.of("Avery", 1_000_000.0), Map.of("Avery", 0.0));
        assertEquals("Life cover adds $1.0M to the heirs' estate in 2034 and $1.0M by 2039.", PlanFacts.of(s, 0).estateInsight());
    }
}
