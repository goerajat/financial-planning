package rg.financialplanning.strategy;

import rg.financialplanning.calculator.FederalTaxCalculator;
import rg.financialplanning.calculator.LongTermCapitalGainsCalculator;
import rg.financialplanning.calculator.MedicareTaxCalculator;
import rg.financialplanning.calculator.SocialSecurityTaxCalculator;
import rg.financialplanning.calculator.StateTaxCalculatorFactory;
import rg.financialplanning.calculator.TaxCalculator;
import rg.financialplanning.model.FilingStatus;
import rg.financialplanning.model.State;
import rg.financialplanning.model.StateByYear;
import rg.financialplanning.model.YearlySummary;

import java.util.ArrayList;
import java.util.List;

import static rg.financialplanning.calculator.LongTermCapitalGainsCalculator.DEFAULT_COST_BASIS_FACTOR;

/**
 * Strategy to calculate and store all taxes in the YearlySummary.
 *
 * This strategy runs AFTER all other optimization strategies have completed,
 * so it calculates taxes based on the final state of the YearlySummary including:
 * - RMD withdrawals
 * - Qualified withdrawals
 * - Non-qualified withdrawals (capital gains)
 * - Roth conversions
 * - Expense management adjustments
 *
 * Taxes calculated and stored:
 * - Federal income tax (on ordinary income: wages, RMD, qualified withdrawals, 85% SS, Roth conversions)
 * - State income tax (state tax based on year-specific configuration)
 * - Social Security tax (6.2% of earned income up to wage base)
 * - Medicare tax (1.45% of all earned income, plus additional 0.9% for high earners)
 * - Capital gains tax (on non-qualified withdrawals, assuming appreciation)
 */
public class TaxCalculationStrategy implements TaxOptimizationStrategy {

    private final FederalTaxCalculator federalTaxCalculator;
    private final SocialSecurityTaxCalculator socialSecurityTaxCalculator;
    private final MedicareTaxCalculator medicareTaxCalculator;
    private final LongTermCapitalGainsCalculator capitalGainsCalculator;
    private final FilingStatus filingStatus;
    private final List<StateByYear> statesByYear;

    /**
     * Creates a tax calculation strategy with default filing status (Married Filing Jointly)
     * and default state (NJ).
     */
    public TaxCalculationStrategy() {
        this(FilingStatus.MARRIED_FILING_JOINTLY);
    }

    /**
     * Creates a tax calculation strategy with the specified filing status and default state (NJ).
     *
     * @param filingStatus the filing status for tax calculations
     */
    public TaxCalculationStrategy(FilingStatus filingStatus) {
        this(filingStatus, new ArrayList<>());
    }

    /**
     * Creates a tax calculation strategy with the specified filing status and state configuration.
     *
     * @param filingStatus the filing status for tax calculations
     * @param statesByYear list of state configurations by year (empty list defaults to NJ)
     */
    public TaxCalculationStrategy(FilingStatus filingStatus, List<StateByYear> statesByYear) {
        this.federalTaxCalculator = new FederalTaxCalculator();
        this.socialSecurityTaxCalculator = new SocialSecurityTaxCalculator();
        this.medicareTaxCalculator = new MedicareTaxCalculator();
        this.capitalGainsCalculator = new LongTermCapitalGainsCalculator();
        this.filingStatus = filingStatus;
        this.statesByYear = statesByYear != null ? new ArrayList<>(statesByYear) : new ArrayList<>();
    }

    @Override
    public void optimize(YearlySummary previousYearlySummary, YearlySummary currentYearlySummary) {
        if (currentYearlySummary == null) {
            return;
        }

        // Calculate and store all taxes
        calculateAndStoreTaxes(currentYearlySummary);
     }

    /**
     * Calculates all taxes and stores them in the YearlySummary.
     *
     * @param summary the yearly summary to update with tax calculations
     */
    private void calculateAndStoreTaxes(YearlySummary summary) {
        // Calculate gross taxable income for federal and state income taxes
        double ordinaryIncome = calculateOrdinaryIncome(summary);

        // Federal income tax
        double federalIncomeTax = federalTaxCalculator.calculateTax(ordinaryIncome, filingStatus);
        summary.setFederalIncomeTax(federalIncomeTax);

        // State income tax (based on year-specific configuration)
        TaxCalculator stateTaxCalculator = StateTaxCalculatorFactory.getCalculatorForYear(summary.year(), statesByYear);
        double stateIncomeTax = stateTaxCalculator.calculateTax(summary, filingStatus);
        summary.setStateIncomeTax(stateIncomeTax);

        // Social Security and Medicare taxes - calculated per individual based on self-employment status
        double socialSecurityTax = socialSecurityTaxCalculator.calculateTax(summary, filingStatus);
        summary.setSocialSecurityTax(socialSecurityTax);

        double medicareTax = medicareTaxCalculator.calculateTax(summary, filingStatus);
        summary.setMedicareTax(medicareTax);

        // Capital gains tax on non-qualified withdrawals (sets the state share as it goes)
        summary.setStateCapitalGainsTax(0);
        double capitalGainsTax = calculateCapitalGainsTax(summary);
        summary.setCapitalGainsTax(capitalGainsTax);
    }

    /**
     * Calculates the ordinary taxable income for federal and state income taxes.
     *
     * Includes:
     * - Earned income (wages, salary)
     * - RMD withdrawals (taxable as ordinary income)
     * - Qualified withdrawals (taxable as ordinary income)
     * - 85% of Social Security benefits (taxable portion for higher earners)
     * - Roth conversions (taxable as ordinary income)
     *
     * @param summary the yearly summary
     * @return the ordinary taxable income
     */
    private double calculateOrdinaryIncome(YearlySummary summary) {
        double totalIncome = summary.totalIncome();
        double rmdWithdrawals = summary.rmdWithdrawals();
        double qualifiedWithdrawals = summary.qualifiedWithdrawals();

        // Social Security benefits - approximately 85% taxable for higher earners
        double taxableSocialSecurity = summary.totalSocialSecurity() * 0.85;

        return totalIncome + rmdWithdrawals + qualifiedWithdrawals + taxableSocialSecurity - summary.qualifiedContributions();
    }

    /**
     * Calculates capital gains tax on non-qualified withdrawals.
     *
     * Assumes a portion of non-qualified withdrawals represents capital gains
     * based on the default cost basis factor.
     *
     * @param summary the yearly summary
     * @return the capital gains tax
     */
    private double calculateCapitalGainsTax(YearlySummary summary) {
        double nonQualifiedWithdrawals = summary.nonQualifiedWithdrawals();

        if (nonQualifiedWithdrawals <= 0) {
            return 0.0;
        }

        // Calculate the gain portion (assuming default cost basis factor)
        double gainFactor = 1.0 - DEFAULT_COST_BASIS_FACTOR; // e.g., 0.75 if cost basis is 25%
        double capitalGain = nonQualifiedWithdrawals * gainFactor;

        // Apply capital gains rate (federal long-term rate)
        double federalCapGainsTax = capitalGain * capitalGainsCalculator.getCapitalGainsRate();

        // NJ and NY tax gains as ordinary income: the state's charge is the extra tax from
        // stacking the gain on top of the year's ordinary income. Florida charges nothing.
        TaxCalculator stateTaxCalculator = StateTaxCalculatorFactory.getCalculatorForYear(summary.year(), statesByYear);
        double ordinaryIncome = Math.max(0, stateTaxCalculator.calculateOrdinaryIncome(summary));
        double stateCapGainsTax = 0.0;
        if (stateTaxCalculator instanceof rg.financialplanning.calculator.NJStateTaxCalculator njCalc) {
            stateCapGainsTax = njCalc.calculateTax(ordinaryIncome + capitalGain, filingStatus)
                    - njCalc.calculateTax(ordinaryIncome, filingStatus);
        } else if (stateTaxCalculator instanceof rg.financialplanning.calculator.NYStateTaxCalculator nyCalc) {
            stateCapGainsTax = nyCalc.calculateTax(ordinaryIncome + capitalGain, filingStatus)
                    - nyCalc.calculateTax(ordinaryIncome, filingStatus);
        }
        summary.setStateCapitalGainsTax(stateCapGainsTax);

        return federalCapGainsTax + stateCapGainsTax;
    }

    /**
     * Returns the filing status used for tax calculations.
     *
     * @return the filing status
     */
    public FilingStatus getFilingStatus() {
        return filingStatus;
    }

    /**
     * Returns the state-by-year configuration.
     *
     * @return the list of state configurations
     */
    public List<StateByYear> getStatesByYear() {
        return new ArrayList<>(statesByYear);
    }

    @Override
    public String getStrategyName() {
        return "Tax Calculation";
    }

    @Override
    public String getDescription() {
        return "Calculates and stores all taxes in the YearlySummary after all other " +
                "optimization strategies have completed. Taxes include federal income tax, " +
                "state income tax (configurable by year), Social Security tax, Medicare tax, " +
                "and capital gains tax on non-qualified withdrawals.";
    }
}
