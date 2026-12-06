package rg.financialplanning.web.explain;

import org.junit.Test;
import rg.financialplanning.export.PlanFacts;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;
import rg.financialplanning.web.dto.StateByYearDTO;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class NarrativePromptTest {

    static FinancialPlanDTO plan() {
        FinancialPlanDTO plan = new FinancialPlanDTO();
        plan.setPersons(new ArrayList<>(List.of(new PersonDTO("Blake", 1975), new PersonDTO("Avery", 1973))));
        plan.setStatesByYear(new ArrayList<>(List.of(new StateByYearDTO("NJ", 2034, 2070))));
        Map<String, Double> rates = new HashMap<>();
        rates.put("QUALIFIED", 8.0);
        rates.put("EXPENSE", 3.0);
        plan.setRates(rates);
        return plan;
    }

    static YearlySummary[] summaries() {
        Person a = new Person("Avery", 1973);
        Person b = new Person("Blake", 1975);
        YearlySummary[] s = new YearlySummary[4];
        for (int i = 0; i < s.length; i++) {
            int yr = 2034 + i;
            double income = yr <= 2035 ? 300_000 : 0;
            Map<String, IndividualYearlySummary> ind = new HashMap<>();
            ind.put("Avery", new IndividualYearlySummary(a, yr, income, 1_000_000, 2_000_000, 50_000, 0));
            ind.put("Blake", new IndividualYearlySummary(b, yr, 0, 500_000, 0, 0, 0));
            s[i] = new YearlySummary(yr, income, 120_000, 1_500_000, 2_000_000, 50_000, 80_000, 600_000, 0, 0, ind);
            s[i].setFederalIncomeTax(30_000);
        }
        s[2].addNote("Roth conversion: $100k moved from Avery\u2019s retirement account to Roth.");
        return s;
    }

    @Test
    public void promptCarriesFactsEventsSeriesAndNoNames() {
        FinancialPlanDTO plan = plan();
        YearlySummary[] s = summaries();
        ExplainPrompt.Labels labels = ExplainPrompt.Labels.of(plan.getPersons());
        String p = NarrativePrompt.build(plan, s, PlanFacts.of(s, 0), labels, "This report is a scenario named \"Avery retires early\".");

        for (String section : List.of("PEOPLE", "NUMBERS", "HOW THE MODEL WORKS", "HOUSEHOLD", "FACTS", "EVENTS", "SERIES", "WRITE", "STYLE")) {
            assertTrue(section, p.contains("\n" + section));
        }
        assertFalse(p, p.contains("Avery"));
        assertFalse(p, p.contains("Blake"));
        assertTrue(p, p.contains("The older spouse: born 1973"));
        assertTrue(p, p.contains("the older spouse: age 61 in 2034"));
        assertTrue(p, p.contains("Scenario: This report is a scenario named \"the older spouse retires early\"."));
        assertTrue(p, p.contains("All amounts are in nominal dollars."));
        assertTrue(p, p.contains("\"summary\": an array of 4 paragraphs"));
        assertTrue(p, p.contains("Year,Net worth,Qualified"));
        assertTrue(p, p.contains("2036: ") && p.contains("Roth conversion: $100k moved from the older spouse"));
    }

    @Test
    public void todaysDollarsAreNamedOnce() {
        FinancialPlanDTO plan = plan();
        YearlySummary[] s = summaries();
        String p = NarrativePrompt.build(plan, s, PlanFacts.of(s, 3), ExplainPrompt.Labels.of(plan.getPersons()), null);
        assertTrue(p, p.contains("All amounts are in 2034 dollars"));
        assertTrue(p, p.contains("Dollar basis: 2034 dollars."));
        assertFalse(p, p.contains("Scenario:"));
    }
}
