package rg.financialplanning.calculator;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class PiaCalculatorTest {

    @Test
    public void bendPointsMatchSsaPublishedAmounts() {
        // Eligibility 2022, 2026 and 2027 bend points come from the 2020, 2024 and 2025 indexes.
        assertArrayEquals(new int[] {1024, 6172}, SsaWageData.bendPoints(2020));
        assertArrayEquals(new int[] {1286, 7749}, SsaWageData.bendPoints(2024));
        assertArrayEquals(new int[] {1340, 8077}, SsaWageData.bendPoints(2025));
    }

    @Test
    public void averageWageEveryYearGivesTheFormulaPia() {
        // Earning exactly the average wage each year indexes every year to AWI(2025).
        Map<Integer, Double> record = new HashMap<>();
        for (int y = 1991; y <= 2025; y++) record.put(y, SsaWageData.awi(y));
        PiaCalculator.Result r = PiaCalculator.compute(1980, record, Map.of());

        assertEquals(2025, r.indexYear());
        assertEquals(35, r.countedYears());
        assertEquals(6066, r.aime()); // 35 x 72,800.33 / 420 = 6,066.69, rounded down
        assertEquals(0.90 * 1340, r.tier1(), 1e-9);
        assertEquals(0.32 * (6066 - 1340), r.tier2(), 1e-9);
        assertEquals(0.0, r.tier3(), 1e-9);
        assertEquals(2718.3, r.pia(), 1e-9); // 1,206 + 1,512.32, down to the dime
        assertTrue(r.todaysWageLevel());
    }

    @Test
    public void fewerThan35YearsAverageInZeros() {
        Map<Integer, Double> record = Map.of(2025, 420.0 * 10);
        PiaCalculator.Result r = PiaCalculator.compute(1980, record, Map.of());
        assertEquals(1, r.countedYears());
        assertEquals(10, r.aime());
        assertEquals(9.0, r.pia(), 1e-9);
    }

    @Test
    public void onlyTheHighest35IndexedYearsCount() {
        Map<Integer, Double> record = new HashMap<>();
        for (int y = 1986; y <= 2025; y++) record.put(y, SsaWageData.awi(y)); // 40 years at the average wage
        record.put(1990, 1000.0); // one poor year
        PiaCalculator.Result r = PiaCalculator.compute(1965, record, Map.of());
        assertEquals(40, r.years().size());
        assertEquals(35, r.years().stream().filter(PiaCalculator.Year::counted).count());
        assertFalse(r.years().stream().filter(y -> y.year() == 1990).findFirst().orElseThrow().counted());
    }

    @Test
    public void indexesToTheYearTheWorkerTurns60() {
        Map<Integer, Double> record = Map.of(2000, 30_000.0, 2021, 30_000.0);
        PiaCalculator.Result r = PiaCalculator.compute(1960, record, Map.of());
        assertEquals(2020, r.indexYear());
        assertEquals(1024, r.bendPoint1());
        PiaCalculator.Year y2000 = r.years().get(0);
        assertEquals(SsaWageData.awi(2020) / SsaWageData.awi(2000), y2000.indexFactor(), 1e-12);
        assertEquals(1.0, r.years().get(1).indexFactor(), 0.0); // after the index year: face value
        assertFalse(r.todaysWageLevel());
    }

    @Test
    public void plannedYearsAreCappedAndNeverOverrideTheRecord() {
        Map<Integer, Double> record = Map.of(2025, 100_000.0);
        Map<Integer, Double> planned = Map.of(2025, 999_999.0, 2026, 500_000.0, 2027, 50_000.0);
        PiaCalculator.Result r = PiaCalculator.compute(1980, record, planned);
        assertEquals(3, r.years().size());
        assertEquals(100_000.0, r.years().get(0).earnings(), 0.0);
        assertEquals(PiaCalculator.Source.RECORD, r.years().get(0).source());
        assertEquals(SsaWageData.LATEST_BASE, r.years().get(1).earnings(), 0.0);
        assertEquals(PiaCalculator.Source.PLAN, r.years().get(1).source());
        assertEquals(50_000.0, r.years().get(2).earnings(), 0.0);
        assertTrue(r.usesPlan());
    }

    @Test
    public void piaRisesThroughAllThreeTiers() {
        Map<Integer, Double> record = new HashMap<>();
        for (int y = 1991; y <= 2025; y++) record.put(y, 3 * SsaWageData.awi(y));
        PiaCalculator.Result r = PiaCalculator.compute(1980, record, Map.of());
        assertTrue(r.tier3() > 0);
        assertEquals(Math.floor((r.tier1() + r.tier2() + r.tier3()) * 10) / 10, r.pia(), 1e-9);
    }
}
