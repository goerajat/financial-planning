package rg.financialplanning.web.dto;

import rg.financialplanning.calculator.StateTaxCalculatorFactory;
import rg.financialplanning.model.HomeMove;
import rg.financialplanning.model.StateByYear;

import java.util.List;
import java.util.Locale;

/** A change of home in a scenario, as the editor holds it. Prices are in first-year dollars. */
public class HomeMoveDTO {
    private int year;
    private boolean sellHome = true;
    private String soldEntryDescription;
    private double costBasis;
    private double sellingCostPct = 6;
    private double newHomePriceToday;
    private double rentYearly;
    private String excessTo = "NON_QUALIFIED";
    private double expenseChangeYearly;

    public HomeMoveDTO() {
    }

    /** The engine's event; the sold home is taxed by the state of the year before the move. */
    public HomeMove toHomeMove(List<StateByYear> statesByYear) {
        HomeMove.Destination dest;
        try {
            dest = HomeMove.Destination.valueOf(excessTo == null ? "NON_QUALIFIED" : excessTo.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            dest = HomeMove.Destination.NON_QUALIFIED;
        }
        return new HomeMove(year, sellHome, soldEntryDescription, costBasis, sellingCostPct, newHomePriceToday, rentYearly,
                dest, expenseChangeYearly, StateTaxCalculatorFactory.getStateForYear(year - 1, statesByYear));
    }

    public int getYear() { return year; }
    public void setYear(int year) { this.year = year; }
    public boolean isSellHome() { return sellHome; }
    public void setSellHome(boolean sellHome) { this.sellHome = sellHome; }
    public String getSoldEntryDescription() { return soldEntryDescription; }
    public void setSoldEntryDescription(String soldEntryDescription) { this.soldEntryDescription = soldEntryDescription; }
    public double getCostBasis() { return costBasis; }
    public void setCostBasis(double costBasis) { this.costBasis = costBasis; }
    public double getSellingCostPct() { return sellingCostPct; }
    public void setSellingCostPct(double sellingCostPct) { this.sellingCostPct = sellingCostPct; }
    public double getNewHomePriceToday() { return newHomePriceToday; }
    public void setNewHomePriceToday(double newHomePriceToday) { this.newHomePriceToday = newHomePriceToday; }
    public double getRentYearly() { return rentYearly; }
    public void setRentYearly(double rentYearly) { this.rentYearly = rentYearly; }
    public String getExcessTo() { return excessTo; }
    public void setExcessTo(String excessTo) { this.excessTo = excessTo; }
    public double getExpenseChangeYearly() { return expenseChangeYearly; }
    public void setExpenseChangeYearly(double expenseChangeYearly) { this.expenseChangeYearly = expenseChangeYearly; }
}
