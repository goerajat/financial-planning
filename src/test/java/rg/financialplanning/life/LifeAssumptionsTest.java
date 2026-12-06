package rg.financialplanning.life;

import org.junit.Test;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class LifeAssumptionsTest {

    @Test
    public void namesEveryPolicyAndWhatTheFigureLeavesOut() {
        Person a = new Person("A", 1973);
        YearlySummary[] s = new YearlySummary[3];
        for (int i = 0; i < 3; i++) {
            int yr = 2026 + i;
            double wages = yr <= 2027 ? 100_000 : 0;
            IndividualYearlySummary ind = new IndividualYearlySummary(a, yr, wages, 0, 0, 0, 0);
            s[i] = new YearlySummary(yr, wages, 50_000, 0, 0, 0, 0, 0, 0, 0, Map.of("A", ind));
            s[i].setLifeInsurance(Map.of("A", wages > 0 ? 300_000.0 : 0.0), Map.of("A", 0.0));
        }
        List<LifePolicy> policies = List.of(
                new LifePolicy(1, "A", "Whole life", LifePolicy.Kind.WHOLE, 0, 0, 0, null, List.of(
                        new LifeForecast(1, "Current scale, Apr 2026", "5.75% dividend rate", true,
                                List.of(new LifeForecast.Year(2026, 250_000, 1_500_000), new LifeForecast.Year(2027, 260_000, 800_000))))),
                new LifePolicy(2, "A", "Term 20", LifePolicy.Kind.TERM, 1_000_000, 0, 2036, null, List.of()),
                new LifePolicy(3, "A", "Employer", LifePolicy.Kind.GROUP, 300_000, 0, 0, null, List.of()));
        List<String> lines = LifeAssumptions.lines(policies, s);
        String all = String.join("\n", lines);
        assertTrue(all, all.contains("Whole life, whole life on A's life: cash value and death benefit by year from the forecast \"Current scale, Apr 2026\" (5.75% dividend rate), 2026 to 2027"));
        assertTrue(all, all.contains("Term 20, term on A's life: $1.0M death benefit through 2036, no cash value."));
        assertTrue(all, all.contains("Employer, group cover on A's life: $300k in force in any year with wages (in this projection 2026 to 2027), no cash value."));
        assertTrue(all, all.contains("Not modelled"));
        assertTrue(all, all.contains("free of income tax"));
        assertTrue(all, all.contains("if both insured people died"));
        assertTrue(all, all.contains("estate tax"));
        assertTrue(LifeAssumptions.lines(List.of(), s).isEmpty());

        List<LifeAssumptions.Row> rows = LifeAssumptions.rows(policies, s);
        assertEquals(new LifeAssumptions.Row("Term 20", "A", "Term", "$1.0M", "through 2036", "No cash value"), rows.get(1));
        assertEquals("2026 to 2027", rows.get(2).years());
        assertEquals("$1.5M in 2026", rows.get(0).cover());
        assertTrue(rows.get(0).basis(), rows.get(0).basis().startsWith("Forecast \"Current scale, Apr 2026\" (5.75% dividend rate)"));
        assertEquals(3, LifeAssumptions.rules().size());
    }
}
