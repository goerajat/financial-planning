package rg.financialplanning.parser;

import org.junit.Test;
import rg.financialplanning.calculator.NJStateTaxCalculator;
import rg.financialplanning.model.FilingStatus;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.HomeMove;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.State;
import rg.financialplanning.model.YearlySummary;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class HomeMoveProcessorTest {

    private static final int MOVE = 2031;

    private static FinancialDataProcessor processor() {
        FinancialDataProcessor p = new FinancialDataProcessor();
        p.setEntries(List.of(
                new FinancialEntry("Avery", ItemType.REAL_ESTATE, "Home", 1_000_000, 2026, 2040),
                new FinancialEntry("Avery", ItemType.MORTGAGE, "Mortgage", 200_000, 2026, 2040, 20_000),
                new FinancialEntry("Avery", ItemType.NON_QUALIFIED, "Brokerage", 500_000, 2026, 2040),
                new FinancialEntry("Avery", ItemType.INCOME, "Salary", 100_000, 2026, 2030),
                new FinancialEntry("Avery", ItemType.EXPENSE, "Living", 50_000, 2026, 2040)));
        return p;
    }

    private static Map<ItemType, Double> rates() {
        Map<ItemType, Double> r = new HashMap<>();
        r.put(ItemType.REAL_ESTATE, 2.0);
        r.put(ItemType.MORTGAGE, 5.0);
        r.put(ItemType.EXPENSE, 0.0);
        r.put(ItemType.NON_QUALIFIED, 0.0);
        return r;
    }

    private static Map<String, Person> persons() {
        return Map.of("Avery", new Person("Avery", 1973));
    }

    private static HomeMove move(double newHomeToday, double rent, HomeMove.Destination dest, boolean sell) {
        return new HomeMove(MOVE, sell, "Home", 400_000, 6, newHomeToday, rent, dest, -10_000, State.NJ);
    }

    @Test
    public void saleSwapsTheHomePaysTheMortgageTaxesTheGainAndInvestsTheRest() {
        FinancialDataProcessor p = processor();
        p.setHomeMoves(List.of(move(300_000, 0, HomeMove.Destination.NON_QUALIFIED, true)));
        YearlySummary[] s = p.generateYearlySummaries(rates(), persons());
        YearlySummary before = s[MOVE - 1 - 2026];
        YearlySummary y = s[MOVE - 2026];

        double growth = Math.pow(1.02, MOVE - 2026);
        double sold = 1_000_000 * growth;
        double costs = sold * 0.06;
        double newHome = 300_000 * growth;
        double payoff = before.mortgageBalance();
        double taxableGain = sold - costs - 400_000 - HomeMove.EXCLUSION_SINGLE;
        double tax = taxableGain * 0.20
                + new NJStateTaxCalculator().calculateTax(taxableGain, FilingStatus.SINGLE);

        assertTrue(payoff > 0);
        assertEquals(newHome, y.realEstate(), 1);
        assertEquals(0, y.mortgageBalance(), 0.0);
        assertEquals(0, y.mortgagePayment(), 0.0);
        assertEquals(sold - costs - payoff - tax - newHome, y.oneOffProceeds(), 1);
        assertEquals(40_000, y.totalExpenses(), 0.01);
        assertEquals(50_000, before.totalExpenses(), 0.01);
        assertEquals(newHome * 1.02, s[MOVE + 1 - 2026].realEstate(), 1);

        String note = y.notes().get(0);
        assertTrue(note, note.startsWith("Home sold for $1.1M: $66k selling costs, "));
        assertTrue(note, note.contains("mortgage paid off"));
        assertTrue(note, note.contains("tax on the gain beyond the $250k exclusion"));
        assertTrue(note, note.contains("new home bought for $331k"));
        assertTrue(note, note.contains("invested in the taxable accounts."));
        assertTrue(note, note.endsWith("Living expenses fall by $10k a year from now."));
        assertTrue(before.notes().isEmpty());
    }

    @Test
    public void rentingLeavesNoRealEstateAndAddsTheRent() {
        FinancialDataProcessor p = processor();
        p.setHomeMoves(List.of(move(0, 24_000, HomeMove.Destination.CASH, true)));
        YearlySummary[] s = p.generateYearlySummaries(rates(), persons());
        YearlySummary before = s[MOVE - 1 - 2026];
        YearlySummary y = s[MOVE - 2026];

        assertEquals(0, y.realEstate(), 0.0);
        assertEquals(50_000 - 10_000 + 24_000, y.totalExpenses(), 0.01);
        assertEquals(0, y.oneOffProceeds(), 0.0);
        assertTrue("proceeds kept as cash", y.cash() > before.cash() + 500_000);
        assertTrue(y.notes().get(0).contains("renting from now at $24k a year"));
        assertTrue(y.notes().get(0).contains("kept as cash."));
    }

    @Test
    public void keepingTheHomeAppliesOnlyTheExpenseChange() {
        FinancialDataProcessor p = processor();
        p.setHomeMoves(List.of(move(300_000, 0, HomeMove.Destination.NON_QUALIFIED, false)));
        YearlySummary[] s = p.generateYearlySummaries(rates(), persons());
        YearlySummary y = s[MOVE - 2026];

        assertEquals(1_000_000 * Math.pow(1.02, MOVE - 2026), y.realEstate(), 1);
        assertTrue(y.mortgageBalance() > 0);
        assertEquals(40_000, y.totalExpenses(), 0.01);
        assertTrue(y.notes().isEmpty());
    }
}
