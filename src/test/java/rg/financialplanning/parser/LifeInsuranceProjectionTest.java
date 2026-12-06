package rg.financialplanning.parser;

import org.junit.Test;
import rg.financialplanning.life.LifeForecast;
import rg.financialplanning.life.LifePolicy;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class LifeInsuranceProjectionTest {

    private static final double EPS = 0.01;

    private static YearlySummary[] run(List<LifeForecast.Year> rows, FinancialEntry... extra) {
        FinancialDataProcessor processor = new FinancialDataProcessor();
        processor.setValidationEnabled(false);
        List<FinancialEntry> entries = new java.util.ArrayList<>(List.of(
                new FinancialEntry("A", ItemType.INCOME, "Wages", 100_000, 2026, 2027),
                new FinancialEntry("A", ItemType.EXPENSE, "Living", 10_000, 2026, 2029),
                new FinancialEntry("A", ItemType.CASH, "Bank", 1_000_000, 2026, 2029),
                // The aggregator's row for the illustrated policy: superseded by the forecast.
                new FinancialEntry("A", ItemType.LIFE_INSURANCE_CASH, "Policy (as of today)", 240_000, 2026, 2029, 0, "aggregator:64"),
                // A policy with no illustration: keeps growing at the rate.
                new FinancialEntry("A", ItemType.LIFE_INSURANCE_CASH, "Child's policy", 10_000, 2026, 2029, 0, "aggregator:61")));
        entries.addAll(List.of(extra));
        processor.setEntries(entries);
        processor.setLifePolicies(List.of(
                new LifePolicy(1, "A", "Whole life", LifePolicy.Kind.WHOLE, 0, 0, 0, "aggregator:64",
                        List.of(new LifeForecast(1, "Current scale", null, true, rows))),
                new LifePolicy(2, "A", "Term", LifePolicy.Kind.TERM, 1_000_000, 0, 2027, null, List.of()),
                new LifePolicy(3, "A", "Employer", LifePolicy.Kind.GROUP, 300_000, 0, 0, null, List.of()),
                new LifePolicy(4, "B", "Term", LifePolicy.Kind.TERM, 500_000, 0, 2040, null, List.of())));
        Map<ItemType, Double> rates = new HashMap<>();
        rates.put(ItemType.LIFE_INSURANCE_CASH, 4.0);
        rates.put(ItemType.CASH, 0.0);
        rates.put(ItemType.EXPENSE, 0.0);
        rates.put(ItemType.INCOME, 0.0);
        Map<String, Person> persons = Map.of("A", new Person("A", 1973), "B", new Person("B", 1974));
        return processor.generateYearlySummaries(rates, persons);
    }

    @Test
    public void forecastCashValueReplacesTheLinkedEntryAndTheRestCompounds() {
        YearlySummary[] s = run(List.of(new LifeForecast.Year(2026, 250_000, 1_500_000),
                new LifeForecast.Year(2027, 260_000, 800_000), new LifeForecast.Year(2028, 270_000, 820_000)));
        assertEquals(4, s.length);
        assertEquals(250_000 + 10_000, s[0].lifeInsuranceCash(), EPS);
        assertEquals(260_000 + 10_000 * 1.04, s[1].lifeInsuranceCash(), EPS);
        assertEquals(270_000 + 10_000 * 1.04 * 1.04, s[2].lifeInsuranceCash(), EPS);
        assertEquals("held at the last row after the table ends", 270_000 + 10_000 * Math.pow(1.04, 3), s[3].lifeInsuranceCash(), EPS);
    }

    @Test
    public void deathBenefitAndEstateFigureFollowThePoliciesYearByYear() {
        YearlySummary[] s = run(List.of(new LifeForecast.Year(2026, 250_000, 1_500_000),
                new LifeForecast.Year(2027, 260_000, 800_000)));
        assertEquals(List.of("A", "B"), s[0].insuredNames());
        // 2026: whole life 1.5M + term 1M + group 300k (wages).
        assertEquals(2_800_000, s[0].deathBenefit("A"), EPS);
        assertEquals(250_000, s[0].insuredCashValue("A"), EPS);
        // Both die: A's 2.8M and B's 500k term replace A's 250k cash value; the child's policy keeps its cash value.
        assertEquals(s[0].netWorth() - 250_000 + 2_800_000 + 500_000, s[0].estateNetWorth(), EPS);
        assertEquals(3_300_000, s[0].totalDeathBenefit(), EPS);
        assertEquals(250_000, s[0].totalInsuredCashValue(), EPS);
        // 2027: the rider drops to 800k; term still in force; last year of wages.
        assertEquals(800_000 + 1_000_000 + 300_000, s[1].deathBenefit("A"), EPS);
        // 2028: term ended, no wages, so only the whole life.
        assertEquals(800_000, s[2].deathBenefit("A"), EPS);
        assertEquals(s[2].netWorth() - 260_000 + 800_000 + s[2].deathBenefit("B"), s[2].estateNetWorth(), EPS);
        // B's term alone; nothing of B's cash value to subtract.
        assertEquals(500_000, s[0].deathBenefit("B"), EPS);
        assertEquals(0, s[0].insuredCashValue("B"), EPS);
        // The child's policy's cash value stays in net worth and is subtracted from nobody.
        assertTrue(s[0].netWorth() > 1_000_000 + 250_000);
    }

    @Test
    public void withoutPoliciesNothingChanges() {
        FinancialDataProcessor processor = new FinancialDataProcessor();
        processor.setValidationEnabled(false);
        processor.setEntries(List.of(new FinancialEntry("A", ItemType.LIFE_INSURANCE_CASH, "Policy", 100_000, 2026, 2027, 0, "aggregator:64")));
        Map<ItemType, Double> rates = Map.of(ItemType.LIFE_INSURANCE_CASH, 4.0);
        YearlySummary[] s = processor.generateYearlySummaries(rates, Map.of("A", new Person("A", 1973)));
        assertEquals(100_000, s[0].lifeInsuranceCash(), EPS);
        assertEquals(104_000, s[1].lifeInsuranceCash(), EPS);
        assertFalse(s[0].hasLifeInsurance());
        assertTrue(s[0].insuredNames().isEmpty());
        assertEquals(s[0].netWorth(), s[0].estateNetWorth(), EPS);
    }
}
