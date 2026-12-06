package rg.financialplanning.life;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class LifePolicyTest {

    static LifeForecast forecast(boolean active) {
        return new LifeForecast(1, "Current scale", "5.75% dividend rate", active, List.of(
                new LifeForecast.Year(2028, 300_000, 900_000),
                new LifeForecast.Year(2026, 250_000, 1_500_000),
                new LifeForecast.Year(2027, 275_000, 800_000)));
    }

    @Test
    public void forecastRowsAreSortedAndHeldAtTheEnds() {
        LifeForecast f = forecast(true);
        assertEquals(2026, f.firstYear());
        assertEquals(2028, f.lastYear());
        assertEquals(250_000, f.cashValue(2020), 0.0);
        assertEquals(275_000, f.cashValue(2027), 0.0);
        assertEquals(800_000, f.deathBenefit(2027), 0.0);
        assertEquals(300_000, f.cashValue(2060), 0.0);
        assertEquals(900_000, f.deathBenefit(2060), 0.0);
    }

    @Test
    public void wholeLifeReadsItsActiveForecastAndSupersedesTheLinkedEntry() {
        LifeForecast guaranteed = new LifeForecast(2, "Guaranteed", null, false,
                List.of(new LifeForecast.Year(2026, 100_000, 700_000)));
        LifePolicy p = new LifePolicy(1, "A", "Whole life", LifePolicy.Kind.WHOLE, 0, 0, 0, "aggregator:64",
                List.of(guaranteed, forecast(true)));
        assertEquals("Current scale", p.activeForecast().name());
        assertTrue(p.hasForecast());
        assertEquals(275_000, p.cashValue(2027), 0.0);
        assertEquals(800_000, p.deathBenefit(2027, false), 0.0);
        assertTrue(p.supersedes("aggregator:64"));
        assertFalse(p.supersedes("aggregator:65"));
        assertFalse(p.supersedes(null));

        LifePolicy noneActive = new LifePolicy(1, "A", "Whole life", LifePolicy.Kind.WHOLE, 0, 0, 0, null,
                List.of(guaranteed, forecast(false)));
        assertEquals("the first forecast with rows stands in when none is marked active", "Guaranteed", noneActive.activeForecast().name());
        assertFalse("no source, so no entry is superseded", noneActive.supersedes("aggregator:64"));
    }

    @Test
    public void termPaysItsFaceInsideItsYearsAndCarriesNoCashValue() {
        LifePolicy term = new LifePolicy(2, "A", "Term 20", LifePolicy.Kind.TERM, 1_000_000, 0, 2031, null, List.of());
        assertEquals(1_000_000, term.deathBenefit(2026, false), 0.0);
        assertEquals(1_000_000, term.deathBenefit(2031, false), 0.0);
        assertEquals(0, term.deathBenefit(2032, true), 0.0);
        assertEquals(0, term.cashValue(2026), 0.0);
        assertFalse(term.hasForecast());
    }

    @Test
    public void groupCoverFollowsWages() {
        LifePolicy group = new LifePolicy(3, "A", "Employer", LifePolicy.Kind.GROUP, 300_000, 0, 0, null, List.of());
        assertEquals(300_000, group.deathBenefit(2026, true), 0.0);
        assertEquals(0, group.deathBenefit(2026, false), 0.0);
    }
}
