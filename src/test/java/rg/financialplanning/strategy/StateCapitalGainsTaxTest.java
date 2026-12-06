package rg.financialplanning.strategy;

import org.junit.Test;
import rg.financialplanning.calculator.NJStateTaxCalculator;
import rg.financialplanning.model.FilingStatus;
import rg.financialplanning.model.State;
import rg.financialplanning.model.StateByYear;
import rg.financialplanning.model.YearlySummary;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** NJ stacks capital gains on top of ordinary income; Florida charges nothing; the state share is kept apart. */
public class StateCapitalGainsTaxTest {

    private static YearlySummary retiredYear(int year) {
        YearlySummary y = new YearlySummary(year, 0, 120_000, 1_000_000, 2_000_000, 50_000, 80_000, 0, 0, 0, Map.of());
        y.setNonQualifiedWithdrawals(100_000);
        return y;
    }

    @Test
    public void newJerseyTaxesTheGainAsStackedIncome() {
        TaxCalculationStrategy nj = new TaxCalculationStrategy(FilingStatus.MARRIED_FILING_JOINTLY,
                List.of(new StateByYear(State.NJ, 2026, 2070)));
        YearlySummary y = retiredYear(2040);
        nj.optimize(null, y);

        double gain = 75_000; // three quarters of the sale
        double expected = new NJStateTaxCalculator().calculateTax(gain, FilingStatus.MARRIED_FILING_JOINTLY);
        assertEquals(expected, y.stateCapitalGainsTax(), 0.01);
        assertTrue("stacked brackets, not the bottom rate", y.stateCapitalGainsTax() > gain * 0.014 * 1.3);
        assertEquals(y.stateIncomeTax() + y.stateCapitalGainsTax(), y.stateTaxes(), 0.01);
        assertTrue("federal share is on top", y.capitalGainsTax() > y.stateCapitalGainsTax());
    }

    @Test
    public void floridaChargesNothingOnTheGain() {
        TaxCalculationStrategy fl = new TaxCalculationStrategy(FilingStatus.MARRIED_FILING_JOINTLY,
                List.of(new StateByYear(State.FL, 2026, 2070)));
        YearlySummary y = retiredYear(2040);
        fl.optimize(null, y);
        assertEquals(0, y.stateCapitalGainsTax(), 0.0);
        assertEquals(0, y.stateTaxes(), 0.0);
        assertTrue(y.capitalGainsTax() > 0);
    }
}
