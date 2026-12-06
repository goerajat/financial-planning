package rg.financialplanning.parser;

import rg.financialplanning.calculator.MedicarePremiumCalculator;
import rg.financialplanning.calculator.MortgageCalculator;
import rg.financialplanning.calculator.LongTermCapitalGainsCalculator;
import rg.financialplanning.calculator.NJStateTaxCalculator;
import rg.financialplanning.calculator.NYStateTaxCalculator;
import rg.financialplanning.calculator.StateTaxCalculatorFactory;
import rg.financialplanning.calculator.TaxCalculator;
import rg.financialplanning.model.HomeMove;
import rg.financialplanning.model.State;
import rg.financialplanning.calculator.SocialSecurityCalculator;
import rg.financialplanning.model.FilingStatus;
import rg.financialplanning.life.LifePolicy;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.strategy.CompositeTaxOptimizationStrategy;
import rg.financialplanning.strategy.TaxOptimizationStrategy;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Processes financial data from a CSV file and generates yearly summaries.
 */
public class FinancialDataProcessor {

    private final List<FinancialEntry> entries;
    private int earliestStartYear;
    private int latestEndYear;
    private TaxOptimizationStrategy taxOptimizationStrategy;
    private boolean validationEnabled;
    private List<HomeMove> homeMoves = List.of();
    private List<LifePolicy> lifePolicies = List.of();

    public FinancialDataProcessor() {
        this.entries = new ArrayList<>();
        this.earliestStartYear = Integer.MAX_VALUE;
        this.latestEndYear = Integer.MIN_VALUE;
        this.taxOptimizationStrategy = new CompositeTaxOptimizationStrategy();
        this.validationEnabled = true;
    }

    /**
     * Sets a custom tax optimization strategy.
     *
     * @param strategy the tax optimization strategy to use
     */
    /** Changes of home in a scenario; each is applied in its year, before the strategies run. */
    /** The household's life policies: a whole-life policy with an illustration supplies its own cash value by year. */
    public void setLifePolicies(List<LifePolicy> policies) {
        this.lifePolicies = policies == null ? List.of() : List.copyOf(policies);
    }

    public List<LifePolicy> getLifePolicies() {
        return lifePolicies;
    }

    /** True when an aggregator entry's account is the policy a forecast already prices. */
    private boolean supersededByForecast(FinancialEntry entry) {
        for (LifePolicy p : lifePolicies) if (p.supersedes(entry.source())) return true;
        return false;
    }

    public void setHomeMoves(List<HomeMove> homeMoves) {
        this.homeMoves = homeMoves == null ? List.of() : List.copyOf(homeMoves);
    }

    public void setTaxOptimizationStrategy(TaxOptimizationStrategy strategy) {
        this.taxOptimizationStrategy = strategy;
    }

    /**
     * Gets the current tax optimization strategy.
     *
     * @return the tax optimization strategy
     */
    public TaxOptimizationStrategy getTaxOptimizationStrategy() {
        return taxOptimizationStrategy;
    }

    /**
     * Enables or disables validation of yearly summaries after tax optimization.
     * When enabled (default), an IllegalStateException is thrown if validation fails.
     *
     * @param enabled true to enable validation, false to disable
     */
    public void setValidationEnabled(boolean enabled) {
        this.validationEnabled = enabled;
    }

    /**
     * Returns whether validation is enabled.
     *
     * @return true if validation is enabled
     */
    public boolean isValidationEnabled() {
        return validationEnabled;
    }

    public void loadFromCsv(String filePath) throws IOException {
        loadFromCsv(Path.of(filePath));
    }

    public void loadFromCsv(Path filePath) throws IOException {
        entries.clear();
        earliestStartYear = Integer.MAX_VALUE;
        latestEndYear = Integer.MIN_VALUE;

        try (BufferedReader reader = Files.newBufferedReader(filePath)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                throw new IOException("CSV file is empty");
            }

            String line;
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    FinancialEntry entry = parseLine(line);
                    entries.add(entry);
                    updateYearBounds(entry);
                } catch (Exception e) {
                    throw new IOException("Error parsing line " + lineNumber + ": " + e.getMessage(), e);
                }
            }
        }
    }

    private FinancialEntry parseLine(String line) {
        String[] parts = line.split(",", -1);
        if (parts.length < 6) {
            throw new IllegalArgumentException("Expected 6 columns, found " + parts.length);
        }

        String nameStr = parts[0].trim();
        String itemTypeStr = parts[1].trim();
        String description = parts[2].trim();
        String valueStr = parts[3].trim();
        String startYearStr = parts[4].trim();
        String endYearStr = parts[5].trim();

        if (itemTypeStr.isEmpty()) {
            throw new IllegalArgumentException("Item type cannot be empty");
        }

        String name = nameStr.isEmpty() ? null : nameStr;
        ItemType item = ItemType.fromString(itemTypeStr);
        String desc = description.isEmpty() ? null : description;
        int value = valueStr.isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(valueStr);
        int startYear = startYearStr.isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(startYearStr);
        int endYear = endYearStr.isEmpty() ? Integer.MIN_VALUE : Integer.parseInt(endYearStr);

        return new FinancialEntry(name, item, desc, value, startYear, endYear);
    }

    private void updateYearBounds(FinancialEntry entry) {
        if (entry.startYear() < earliestStartYear) {
            earliestStartYear = entry.startYear();
        }
        if (entry.endYear() > latestEndYear) {
            latestEndYear = entry.endYear();
        }
    }

    public int getEarliestStartYear() {
        if (entries.isEmpty()) {
            throw new IllegalStateException("No entries loaded");
        }
        return earliestStartYear;
    }

    public int getLatestEndYear() {
        if (entries.isEmpty()) {
            throw new IllegalStateException("No entries loaded");
        }
        return latestEndYear;
    }

    public List<FinancialEntry> getEntries() {
        return List.copyOf(entries);
    }

    /**
     * Sets the entries directly (for use by UI instead of loading from CSV).
     *
     * @param newEntries the list of financial entries to set
     */
    public void setEntries(List<FinancialEntry> newEntries) {
        entries.clear();
        earliestStartYear = Integer.MAX_VALUE;
        latestEndYear = Integer.MIN_VALUE;

        if (newEntries != null) {
            for (FinancialEntry entry : newEntries) {
                entries.add(entry);
                updateYearBounds(entry);
            }
        }
    }

    /**
     * Generates yearly summaries as an array using the provided percentage rates.
     * Index 0 represents earliestStartYear, array length is (latestEndYear - earliestStartYear + 1).
     *
     * Calculation logic:
     * - If it's the start year of an entry, add the entry's base value
     * - Apply percentage increase to previous year's totals and add to current year
     *
     * @param percentageRates map of ItemType to percentage increase rates
     * @param personsByName map of name to Person for individual summaries
     * @return array of YearlySummary, or empty array if no entries loaded
     */
    public YearlySummary[] generateYearlySummaries(Map<ItemType, Double> percentageRates, Map<String, Person> personsByName) {
        if (entries.isEmpty()) {
            return new YearlySummary[0];
        }

        int arrayLength = latestEndYear - earliestStartYear + 1;
        YearlySummary[] summaries = new YearlySummary[arrayLength];
        // Cash value held in entries (policies without an illustration), compounding at the rate year over year.
        double entryLifeCash = 0;

        for (int i = 0; i < arrayLength; i++) {
            int year = earliestStartYear + i;
            YearlySummary previousSummary = i > 0 ? summaries[i - 1] : null;

            // Income, Expenses, Social Security, Contributions, and One-off Proceeds: Calculate from active entries
            double totalIncome = 0;
            double totalExpenses = 0;
            double totalSocialSecurity = 0;
            double rothContributions = 0;
            double qualifiedContributions = 0;
            double oneOffProceeds = 0;
            Map<String, Double> incomeByName = new HashMap<>();
            Map<String, Double> socialSecurityByName = new HashMap<>();
            Map<String, Double> rothContributionsByName = new HashMap<>();
            Map<String, Double> qualifiedContributionsByName = new HashMap<>();
            Map<String, Double> oneOffProceedsByName = new HashMap<>();

            for (FinancialEntry entry : entries) {
                if (entry.isActiveInYear(year)) {
                    double calculatedValue = entry.getValueForYear(year,
                            percentageRates.getOrDefault(entry.item(), 0.0));
                    String name = entry.name() != null ? entry.name() : "Unknown";

                    switch (entry.item()) {
                        case INCOME -> {
                            totalIncome += calculatedValue;
                            incomeByName.merge(name, calculatedValue, Double::sum);
                        }
                        case EXPENSE -> totalExpenses += calculatedValue;
                        case SOCIAL_SECURITY_BENEFITS -> {
                            totalSocialSecurity += calculatedValue;
                            socialSecurityByName.merge(name, calculatedValue, Double::sum);
                        }
                        case ROTH_CONTRIBUTION -> {
                            rothContributions += calculatedValue;
                            rothContributionsByName.merge(name, calculatedValue, Double::sum);
                        }
                        case QUALIFIED_CONTRIBUTION -> {
                            qualifiedContributions += calculatedValue;
                            qualifiedContributionsByName.merge(name, calculatedValue, Double::sum);
                        }
                        case ONE_OFF_PROCEEDS -> {
                            oneOffProceeds += calculatedValue;
                            oneOffProceedsByName.merge(name, calculatedValue, Double::sum);
                        }
                        default -> { /* handled below */ }
                    }
                }
            }

            // A home move can change living expenses, or add a rent, from its year on.
            for (HomeMove move : homeMoves) {
                if (year < move.year()) continue;
                double inflation = Math.pow(1 + percentageRates.getOrDefault(ItemType.EXPENSE, 0.0) / 100.0,
                        year - earliestStartYear);
                totalExpenses += move.expenseChangeYearly() * inflation;
                if (move.rents()) totalExpenses += move.rentYearly() * inflation;
            }
            totalExpenses = Math.max(0, totalExpenses);

            // Social Security from each person's benefit at full retirement age and claiming age,
            // quoted in first-year dollars and grown by COLA from the plan's first year.
            if (personsByName != null && !personsByName.isEmpty()) {
                double cola = Math.pow(1 + percentageRates.getOrDefault(ItemType.SOCIAL_SECURITY_BENEFITS, 0.0) / 100.0,
                        year - earliestStartYear);
                for (Person person : personsByName.values()) {
                    double benefit = computedSocialSecurity(person, personsByName.values(), year) * cola;
                    if (benefit > 0) {
                        totalSocialSecurity += benefit;
                        socialSecurityByName.merge(person.name(), benefit, Double::sum);
                    }
                }
            }

            // Other item types: Compound from previous year + add new entries (new behavior)
            double qualifiedAssets = applyPercentageIncrease(previousSummary != null ? previousSummary.qualifiedAssets() : 0,
                    percentageRates.getOrDefault(ItemType.QUALIFIED, 0.0));
            // Add qualified contributions to the balance
            qualifiedAssets += qualifiedContributions;
            double nonQualifiedAssets = applyPercentageIncrease(previousSummary != null ? previousSummary.nonQualifiedAssets() : 0,
                    percentageRates.getOrDefault(ItemType.NON_QUALIFIED, 0.0));
            double rothAssets = applyPercentageIncrease(previousSummary != null ? previousSummary.rothAssets() : 0,
                    percentageRates.getOrDefault(ItemType.ROTH, 0.0));
            // Add roth contributions to the balance
            rothAssets += rothContributions;
            double cash = applyPercentageIncrease(previousSummary != null ? previousSummary.cash() : 0,
                    percentageRates.getOrDefault(ItemType.CASH, 0.0));
            double realEstate = applyPercentageIncrease(previousSummary != null ? previousSummary.realEstate() : 0,
                    percentageRates.getOrDefault(ItemType.REAL_ESTATE, 0.0));
            entryLifeCash = applyPercentageIncrease(entryLifeCash, percentageRates.getOrDefault(ItemType.LIFE_INSURANCE_CASH, 0.0));

            // Build individual summaries by carrying forward from previous year and applying percentage increases
            Map<String, IndividualYearlySummary> individualSummaries = new HashMap<>();

            // Step 1: Carry forward individuals from previous year with percentage increases applied to assets
            if (previousSummary != null && previousSummary.individualSummaries() != null) {
                for (Map.Entry<String, IndividualYearlySummary> entry : previousSummary.individualSummaries().entrySet()) {
                    String name = entry.getKey();
                    IndividualYearlySummary prevIndividual = entry.getValue();
                    Person person = prevIndividual.person();

                    // Apply percentage increases to assets from previous year
                    double prevQualified = applyPercentageIncrease(prevIndividual.qualifiedAssets(),
                            percentageRates.getOrDefault(ItemType.QUALIFIED, 0.0));
                    double prevNonQualified = applyPercentageIncrease(prevIndividual.nonQualifiedAssets(),
                            percentageRates.getOrDefault(ItemType.NON_QUALIFIED, 0.0));
                    double prevRoth = applyPercentageIncrease(prevIndividual.rothAssets(),
                            percentageRates.getOrDefault(ItemType.ROTH, 0.0));

                    // Create new individual with carried-forward assets (income and SS will be set below)
                    IndividualYearlySummary individual = new IndividualYearlySummary(
                            person, year,
                            0.0, // income will be set below
                            prevQualified,
                            prevNonQualified,
                            prevRoth,
                            0.0  // social security will be set below
                    );
                    individualSummaries.put(name, individual);
                }
            }

            // Step 2: Add base values for entries that start this year (for asset types)
            for (FinancialEntry entry : entries) {
                if (entry.startYear() == year) {
                    double baseValue = entry.value();
                    String name = entry.name() != null ? entry.name() : "Unknown";

                    switch (entry.item()) {
                        case QUALIFIED -> {
                            qualifiedAssets += baseValue;
                            // Add to individual if exists, or create new one
                            IndividualYearlySummary ind = getOrCreateIndividual(individualSummaries, name, year, personsByName);
                            ind.setQualifiedAssets(ind.qualifiedAssets() + baseValue);
                        }
                        case NON_QUALIFIED -> {
                            nonQualifiedAssets += baseValue;
                            IndividualYearlySummary ind = getOrCreateIndividual(individualSummaries, name, year, personsByName);
                            ind.setNonQualifiedAssets(ind.nonQualifiedAssets() + baseValue);
                        }
                        case ROTH -> {
                            rothAssets += baseValue;
                            IndividualYearlySummary ind = getOrCreateIndividual(individualSummaries, name, year, personsByName);
                            ind.setRothAssets(ind.rothAssets() + baseValue);
                        }
                        case CASH -> cash += baseValue;
                        case REAL_ESTATE -> realEstate += baseValue;
                        case LIFE_INSURANCE_CASH -> {
                            if (!supersededByForecast(entry)) entryLifeCash += baseValue;
                        }
                        default -> { /* Income/Expense/Social Security handled above */ }
                    }
                }
            }

            // Policies with an illustration carry their own cash value by year; the rest of the cash value grows at the rate.
            double lifeInsuranceCash = entryLifeCash;
            Map<String, Double> deathBenefitByName = new LinkedHashMap<>();
            Map<String, Double> insuredCashByName = new LinkedHashMap<>();
            for (LifePolicy policy : lifePolicies) {
                double cashValue = policy.cashValue(year);
                lifeInsuranceCash += cashValue;
                boolean hasWages = incomeByName.getOrDefault(policy.personName(), 0.0) > 0;
                deathBenefitByName.merge(policy.personName(), policy.deathBenefit(year, hasWages), Double::sum);
                insuredCashByName.merge(policy.personName(), cashValue, Double::sum);
            }

            // Step 3: Collect all unique names (from previous year + current year entries)
            java.util.Set<String> allNames = new java.util.HashSet<>(individualSummaries.keySet());
            allNames.addAll(incomeByName.keySet());
            allNames.addAll(socialSecurityByName.keySet());
            allNames.addAll(rothContributionsByName.keySet());
            allNames.addAll(qualifiedContributionsByName.keySet());
            allNames.addAll(oneOffProceedsByName.keySet());

            // Step 4: Apply income, social security, contributions, and one-off proceeds to individuals
            for (String name : allNames) {
                IndividualYearlySummary individual = getOrCreateIndividual(individualSummaries, name, year, personsByName);

                // Apply income and social security (need to recreate with correct values since they're final)
                double income = incomeByName.getOrDefault(name, 0.0);
                double socialSecurity = socialSecurityByName.getOrDefault(name, 0.0);

                if (income > 0 || socialSecurity > 0) {
                    // Recreate individual with income and social security
                    IndividualYearlySummary updatedIndividual = new IndividualYearlySummary(
                            individual.person(), year,
                            income,
                            individual.qualifiedAssets(),
                            individual.nonQualifiedAssets(),
                            individual.rothAssets(),
                            socialSecurity
                    );
                    individualSummaries.put(name, updatedIndividual);
                    individual = updatedIndividual;
                }

                // Apply contributions
                double rothContrib = rothContributionsByName.getOrDefault(name, 0.0);
                double qualifiedContrib = qualifiedContributionsByName.getOrDefault(name, 0.0);

                individual.setRothContributions(rothContrib);
                individual.setQualifiedContributions(qualifiedContrib);

                // Add contributions to asset balances
                individual.setRothAssets(individual.rothAssets() + rothContrib);
                individual.setQualifiedAssets(individual.qualifiedAssets() + qualifiedContrib);

                // Apply one-off proceeds
                double oneOffProceedsForName = oneOffProceedsByName.getOrDefault(name, 0.0);
                individual.setOneOffProceeds(oneOffProceedsForName);
            }

            // Mortgage: value = outstanding balance, annualPayment = fixed yearly payment,
            // interest from the MORTGAGE rate, balance tracked year over year.
            double mortgagePayment = 0;
            double mortgageInterest = 0;
            double mortgagePrincipal = 0;
            double mortgageBalance = 0;
            double mortgageRepayment = 0;
            MortgageCalculator mortgageCalculator = new MortgageCalculator();

            boolean mortgagePaidOffByMove = homeMoves.stream().anyMatch(m -> m.sellHome() && m.year() <= year);
            double extraScheduled = 0;
            for (FinancialEntry entry : entries) {
                if (mortgagePaidOffByMove) break;
                if (entry.item() == ItemType.MORTGAGE_REPAYMENT && entry.isActiveInYear(year)) {
                    extraScheduled += entry.getValueForYear(year,
                            percentageRates.getOrDefault(ItemType.MORTGAGE_REPAYMENT, 0.0));
                }
            }

            for (FinancialEntry entry : entries) {
                if (mortgagePaidOffByMove) break;
                if (entry.item() == ItemType.MORTGAGE && entry.isActiveInYear(year)) {
                    double interestRate = percentageRates.getOrDefault(ItemType.MORTGAGE, 0.0);

                    double startingBalance;
                    if (year == entry.startYear()) {
                        startingBalance = entry.value();
                    } else if (previousSummary != null) {
                        startingBalance = previousSummary.mortgageBalance();
                    } else {
                        startingBalance = entry.value();
                    }

                    double interest = mortgageCalculator.calculateInterestPortion(startingBalance, interestRate);
                    // Extra principal cannot exceed what is owed; the scheduled payment
                    // covers interest first and the last year pays only what is left.
                    double extra = Math.min(extraScheduled, startingBalance);
                    double owedAfterExtra = startingBalance - extra;
                    double principal = Math.min(entry.annualPayment() - interest, owedAfterExtra);
                    double endingBalance = Math.max(0, owedAfterExtra - principal);

                    mortgageInterest += interest;
                    mortgagePrincipal += principal;
                    mortgagePayment += interest + principal;
                    mortgageRepayment += extra;
                    mortgageBalance = endingBalance;
                }
            }

            List<String> moveNotes = new ArrayList<>();
            for (HomeMove move : homeMoves) {
                if (move.year() != year || !move.sellHome()) continue;
                HomeMoveResult r = applyHomeMove(move, year, realEstate, previousSummary, totalIncome,
                        percentageRates, personsByName);
                realEstate = r.realEstate();
                cash += r.cashAdded();
                oneOffProceeds += r.proceedsAdded();
                moveNotes.add(r.note());
            }

            summaries[i] = new YearlySummary(year, totalIncome, totalExpenses,
                    qualifiedAssets, nonQualifiedAssets, rothAssets, cash, realEstate,
                    totalSocialSecurity, rothContributions, individualSummaries);
            for (String note : moveNotes) summaries[i].addNote(note);

            // Set mortgage payment, repayment, and balance
            summaries[i].setMortgagePayment(mortgagePayment);
            summaries[i].setMortgageInterest(mortgageInterest);
            summaries[i].setMortgagePrincipal(mortgagePrincipal);
            summaries[i].setMortgageBalance(mortgageBalance);
            summaries[i].setMortgageRepayment(mortgageRepayment);
            summaries[i].setLifeInsuranceCash(lifeInsuranceCash);
            summaries[i].setLifeInsurance(deathBenefitByName, insuredCashByName);

            // Set one-off proceeds
            summaries[i].setOneOffProceeds(oneOffProceeds);

            // Health premiums: cover before 65 in years without wages, Medicare from 65 with IRMAA
            // set by the MAGI of two years earlier. Set before the strategies so the expense
            // strategy funds them like any other outflow.
            if (personsByName != null && !personsByName.isEmpty()) {
                FilingStatus irmaaStatus = personsByName.size() >= 2 ? FilingStatus.MARRIED_FILING_JOINTLY : FilingStatus.SINGLE;
                double medicalInflation = percentageRates.getOrDefault(ItemType.HEALTH_PREMIUM, 0.0);
                double userGrowth = Math.pow(1 + medicalInflation / 100.0, year - earliestStartYear);
                YearlySummary lookback = i >= MedicarePremiumCalculator.LOOKBACK_YEARS
                        ? summaries[i - MedicarePremiumCalculator.LOOKBACK_YEARS] : null;
                // Without two years of history the current year's income stands in for the lookback.
                double lookbackMagi = lookback != null ? lookback.modifiedAdjustedGrossIncome()
                        : totalIncome + totalSocialSecurity * 0.85;
                double premiums = 0;
                double irmaa = 0;
                for (Person person : personsByName.values()) {
                    if (person.getAgeInYear(year) >= MedicarePremiumCalculator.ELIGIBILITY_AGE) {
                        premiums += MedicarePremiumCalculator.annualPartB(year, medicalInflation)
                                + person.medicarePlanPremiumMonthly() * 12 * userGrowth;
                        double surcharge = MedicarePremiumCalculator.annualSurcharge(lookbackMagi, year, irmaaStatus, medicalInflation);
                        premiums += surcharge;
                        irmaa += surcharge;
                    } else if (totalIncome == 0 && person.preMedicarePremiumMonthly() > 0) {
                        premiums += person.preMedicarePremiumMonthly() * 12 * userGrowth;
                    }
                }
                summaries[i].setHealthPremiums(premiums);
                summaries[i].setIrmaaSurcharge(irmaa);
                summaries[i].setLookbackMagi(lookbackMagi);
            }

            // Apply tax optimization strategy after creating the summary
            if (taxOptimizationStrategy != null) {
                taxOptimizationStrategy.optimize(previousSummary, summaries[i]);
            }

            // Validate the yearly summary after optimization strategies have been applied
            validateYearlySummary(summaries[i]);
        }

        return summaries;
    }

    private record HomeMoveResult(double realEstate, double cashAdded, double proceedsAdded, String note) {}

    /**
     * Sells the home at its value grown to this year, pays off last year's mortgage
     * balance and the selling costs, taxes the gain beyond the exclusion, buys the new
     * home at today's price grown to this year, and sends what is left where the move
     * says. A purchase the sale cannot cover becomes a draw on the accounts.
     */
    private HomeMoveResult applyHomeMove(HomeMove move, int year, double realEstate, YearlySummary previous,
                                         double wages, Map<ItemType, Double> rates, Map<String, Person> persons) {
        double reRate = rates.getOrDefault(ItemType.REAL_ESTATE, 0.0);
        double sold = 0;
        for (FinancialEntry e : entries) {
            if (e.item() != ItemType.REAL_ESTATE || e.startYear() > year) continue;
            if (move.soldEntryDescription() != null && !move.soldEntryDescription().isBlank()
                    && !move.soldEntryDescription().trim().equalsIgnoreCase(String.valueOf(e.description()).trim())) continue;
            sold += e.value() * Math.pow(1 + reRate / 100.0, year - e.startYear());
        }
        sold = Math.min(sold, realEstate);
        double sellingCosts = sold * move.sellingCostPct() / 100.0;
        double payoff = previous != null ? previous.mortgageBalance() : 0;
        if (previous == null) {
            for (FinancialEntry e : entries) if (e.item() == ItemType.MORTGAGE && e.isActiveInYear(year)) payoff += e.value();
        }
        int household = persons == null ? 1 : Math.max(1, persons.size());
        double exclusion = household >= 2 ? HomeMove.EXCLUSION_JOINT : HomeMove.EXCLUSION_SINGLE;
        double taxableGain = Math.max(0, sold - sellingCosts - move.costBasis() - exclusion);
        double tax = 0;
        if (taxableGain > 0) {
            tax = taxableGain * new LongTermCapitalGainsCalculator().getCapitalGainsRate();
            tax += stateTaxOnGain(move.saleState(), wages, taxableGain, household >= 2
                    ? FilingStatus.MARRIED_FILING_JOINTLY : FilingStatus.SINGLE);
        }
        double newHome = move.newHomePriceToday() * Math.pow(1 + reRate / 100.0, year - earliestStartYear);
        double net = sold - sellingCosts - payoff - tax - newHome;
        double realEstateAfter = Math.max(0, realEstate - sold) + newHome;

        StringBuilder note = new StringBuilder();
        note.append("Home sold for ").append(money(sold)).append(": ").append(money(sellingCosts)).append(" selling costs");
        if (payoff > 0) note.append(", ").append(money(payoff)).append(" mortgage paid off");
        note.append(tax > 0 ? ", " + money(tax) + " tax on the gain beyond the " + money(exclusion) + " exclusion"
                : ", no tax after the " + money(exclusion) + " exclusion");
        if (move.rents()) {
            note.append("; renting from now at ").append(money(move.rentYearly())).append(" a year in today's dollars");
        } else {
            note.append("; new home bought for ").append(money(newHome));
        }
        double cashAdded = 0, proceedsAdded = 0;
        if (net >= 0) {
            if (move.excessTo() == HomeMove.Destination.CASH) {
                cashAdded = net;
                note.append("; ").append(money(net)).append(" kept as cash.");
            } else {
                proceedsAdded = net;
                note.append("; ").append(money(net)).append(" invested in the taxable accounts.");
            }
        } else {
            proceedsAdded = net;
            note.append("; ").append(money(-net)).append(" drawn from the accounts to complete the purchase.");
        }
        if (move.expenseChangeYearly() != 0) {
            note.append(" Living expenses ").append(move.expenseChangeYearly() < 0 ? "fall" : "rise").append(" by ")
                .append(money(Math.abs(move.expenseChangeYearly()))).append(" a year from now.");
        }
        return new HomeMoveResult(realEstateAfter, cashAdded, proceedsAdded, note.toString());
    }

    /** The state's extra tax when the gain is stacked on the year's wages; nothing in a no-tax state. */
    private static double stateTaxOnGain(State state, double wages, double gain, FilingStatus filing) {
        if (state == null) return 0;
        TaxCalculator calc = StateTaxCalculatorFactory.createCalculator(state);
        if (calc instanceof NJStateTaxCalculator nj) {
            return nj.calculateTax(wages + gain, filing) - nj.calculateTax(wages, filing);
        }
        if (calc instanceof NYStateTaxCalculator ny) {
            return ny.calculateTax(wages + gain, filing) - ny.calculateTax(wages, filing);
        }
        return 0;
    }

    private static String money(double v) {
        double a = Math.abs(v);
        if (a >= 1_000_000) return String.format(java.util.Locale.US, "$%.1fM", a / 1_000_000);
        return String.format(java.util.Locale.US, "$%dk", Math.round(a / 1000));
    }

    private double applyPercentageIncrease(double value, double percentageRate) {
        return value * (1 + percentageRate / 100);
    }

    /**
     * Gets an existing IndividualYearlySummary from the map, or creates a new one if it doesn't exist.
     *
     * @param individualSummaries the map of individual summaries
     * @param name the name of the individual
     * @param year the year for the summary
     * @param personsByName map of name to Person
     * @return the existing or newly created IndividualYearlySummary
     */
    /**
     * A person's own Social Security benefit, or the spousal benefit on another
     * household member's record if that is larger and that member has claimed.
     * In the dollars the benefits were quoted in; zero before the claiming age.
     */
    static double computedSocialSecurity(Person person, java.util.Collection<Person> household, int year) {
        int claimAge = person.socialSecurityClaimAgeOrFra();
        if (person.getAgeInYear(year) < claimAge) {
            return 0;
        }
        double best = person.socialSecurityFraMonthly() > 0
                ? SocialSecurityCalculator.annualOwnBenefit(person.socialSecurityFraMonthly(), person.yearOfBirth(), claimAge)
                : 0;
        for (Person worker : household) {
            if (worker == person || worker.socialSecurityFraMonthly() <= 0) continue;
            if (worker.getAgeInYear(year) < worker.socialSecurityClaimAgeOrFra()) continue;
            double spousal = SocialSecurityCalculator.annualSpousalBenefit(worker.socialSecurityFraMonthly(),
                    person.yearOfBirth(), claimAge);
            best = Math.max(best, spousal);
        }
        return best;
    }

    private IndividualYearlySummary getOrCreateIndividual(Map<String, IndividualYearlySummary> individualSummaries,
                                                          String name, int year, Map<String, Person> personsByName) {
        return individualSummaries.computeIfAbsent(name, n -> {
            Person person = personsByName != null ? personsByName.get(n) : null;
            return new IndividualYearlySummary(person, year, 0.0, 0.0, 0.0, 0.0, 0.0);
        });
    }

    /**
     * Validates a YearlySummary after tax optimization strategies have been applied.
     * Checks both individual totals consistency and cash flow balance.
     * Only performs validation if validationEnabled is true.
     *
     * @param summary the YearlySummary to validate
     * @throws IllegalStateException if validation is enabled and fails
     */
    private void validateYearlySummary(YearlySummary summary) {
        if (!validationEnabled) {
            return;
        }

        if (!summary.validateIndividualTotals()) {
            throw new IllegalStateException(
                    "Year " + summary.year() + " validation failed - individual totals mismatch:\n" +
                    summary.getIndividualTotalsValidationDetails());
        }

        if (!summary.validateCashFlow()) {
            throw new IllegalStateException(
                    "Year " + summary.year() + " validation failed - cash flow imbalance:\n" +
                    summary.getCashFlowValidationDetails());
        }
    }

    /**
     * Gets the summary for a specific year.
     *
     * @param year the year to get summary for
     * @param percentageRates map of ItemType to percentage increase rates
     * @param personsByName map of name to Person for individual summaries
     * @return YearlySummary for the year, or null if year is out of range
     */
    public YearlySummary getSummaryForYear(int year, Map<ItemType, Double> percentageRates, Map<String, Person> personsByName) {
        if (entries.isEmpty() || year < earliestStartYear || year > latestEndYear) {
            return null;
        }
        int index = year - earliestStartYear;
        return generateYearlySummaries(percentageRates, personsByName)[index];
    }

    /**
     * Exports yearly summaries to a CSV file.
     *
     * The CSV format has years as columns and the following rows:
     * - {Person Name} Age (for each individual)
     * - Total Income, {Person Name} Income (for each individual)
     * - Total RMD Withdrawals, {Person Name} RMD Withdrawals (for each individual)
     * - Total Qualified Withdrawals, {Person Name} Qualified Withdrawals (for each individual)
     * - Total Non-Qualified Withdrawals, {Person Name} Non-Qualified Withdrawals (for each individual)
     * - Total Cash Withdrawals, {Person Name} Cash Withdrawals (for each individual)
     * - Total Social Security Benefits, {Person Name} Social Security Benefits (for each individual)
     * - Total Qualified Contributions, {Person Name} Qualified Contributions (for each individual)
     * - Total Non-Qualified Contributions, {Person Name} Non-Qualified Contributions (for each individual)
     * - Total Roth Contributions, {Person Name} Roth Contributions (for each individual)
     * - Total Federal Income Tax
     * - Total State Income Tax
     * - Total Capital Gains Tax
     * - Total Social Security Tax
     * - Total Medicare Tax
     * - Total Expenses
     * - Total Qualified Assets, {Person Name} Qualified Assets (for each individual)
     * - Total Non-Qualified Assets, {Person Name} Non-Qualified Assets (for each individual)
     * - Total Roth Assets, {Person Name} Roth Assets (for each individual)
     * - Total Cash
     * - Total Real Estate
     *
     * @param summaries the array of yearly summaries to export
     * @param filePath the path to write the CSV file
     * @throws IOException if writing fails
     */
    public void exportYearlySummariesToCsv(YearlySummary[] summaries, String filePath) throws IOException {
        exportYearlySummariesToCsv(summaries, Path.of(filePath));
    }

    /**
     * Exports yearly summaries to a CSV file.
     *
     * @param summaries the array of yearly summaries to export
     * @param filePath the path to write the CSV file
     * @throws IOException if writing fails
     */
    public void exportYearlySummariesToCsv(YearlySummary[] summaries, Path filePath) throws IOException {
        if (summaries == null || summaries.length == 0) {
            throw new IllegalArgumentException("Summaries array cannot be null or empty");
        }

        // Collect all unique individual names across all years
        Set<String> allNames = new LinkedHashSet<>();
        for (YearlySummary summary : summaries) {
            if (summary != null && summary.individualSummaries() != null) {
                allNames.addAll(summary.individualSummaries().keySet());
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(filePath)) {
            // Write header row with years
            writeHeaderRow(writer, summaries);

            // Write age row for each individual
            writeAgeRows(writer, summaries, allNames);

            // === CASH INFLOWS SECTION ===
            writeSectionHeader(writer, "CASH INFLOWS", summaries.length);

            // Income
            writeTotalRow(writer, "Total Income", summaries, YearlySummary::totalIncome);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Income", summaries, name,
                        ind -> ind.income());
            }

            // Withdrawals
            writeTotalRow(writer, "Total RMD Withdrawals", summaries, YearlySummary::rmdWithdrawals);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " RMD Withdrawals", summaries, name,
                        ind -> ind.rmdWithdrawals());
            }

            writeTotalRow(writer, "Total Qualified Withdrawals", summaries, YearlySummary::qualifiedWithdrawals);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Qualified Withdrawals", summaries, name,
                        ind -> ind.qualifiedWithdrawals());
            }

            writeTotalRow(writer, "Total Non-Qualified Withdrawals", summaries, YearlySummary::nonQualifiedWithdrawals);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Non-Qualified Withdrawals", summaries, name,
                        ind -> ind.nonQualifiedWithdrawals());
            }

            writeTotalRow(writer, "Total Roth Withdrawals", summaries, YearlySummary::rothWithdrawals);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Roth Withdrawals", summaries, name,
                        ind -> ind.rothWithdrawals());
            }

            writeTotalRow(writer, "Total Cash Withdrawals", summaries, YearlySummary::cashWithdrawals);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Cash Withdrawals", summaries, name,
                        ind -> ind.cashWithdrawals());
            }

            // One-off Proceeds
            writeTotalRow(writer, "Total One-off Proceeds", summaries, YearlySummary::oneOffProceeds);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " One-off Proceeds", summaries, name,
                        ind -> ind.oneOffProceeds());
            }

            // Social Security Benefits
            writeTotalRow(writer, "Total Social Security Benefits", summaries, YearlySummary::totalSocialSecurity);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Social Security Benefits", summaries, name,
                        ind -> ind.socialSecurityBenefits());
            }

            writeTotalRow(writer, "TOTAL CASH INFLOWS", summaries, YearlySummary::totalCashInflows);

            // === CASH OUTFLOWS SECTION ===
            writeSectionHeader(writer, "CASH OUTFLOWS", summaries.length);

            // Expenses
            writeTotalRow(writer, "Total Expenses", summaries, YearlySummary::totalExpenses);

            // Contributions
            writeTotalRow(writer, "Total Roth Contributions", summaries, YearlySummary::rothContributions);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Roth Contributions", summaries, name,
                        ind -> ind.rothContributions());
            }

            writeTotalRow(writer, "Total Qualified Contributions", summaries, YearlySummary::qualifiedContributions);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Qualified Contributions", summaries, name,
                        ind -> ind.qualifiedContributions());
            }

            writeTotalRow(writer, "Total Non-Qualified Contributions", summaries, YearlySummary::nonQualifiedContributions);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Non-Qualified Contributions", summaries, name,
                        ind -> ind.nonQualifiedContributions());
            }

            // Taxes
            writeTotalRow(writer, "Federal Income Tax", summaries, YearlySummary::federalIncomeTax);
            writeTotalRow(writer, "State Income Tax", summaries, YearlySummary::stateIncomeTax);
            writeTotalRow(writer, "Capital Gains Tax", summaries, YearlySummary::capitalGainsTax);
            writeTotalRow(writer, "Social Security Tax", summaries, YearlySummary::socialSecurityTax);
            writeTotalRow(writer, "Medicare Tax", summaries, YearlySummary::medicareTax);

            // Mortgage Payments
            writeTotalRow(writer, "Mortgage Payment", summaries, YearlySummary::mortgagePayment);
            writeTotalRow(writer, "  Mortgage Interest", summaries, YearlySummary::mortgageInterest);
            writeTotalRow(writer, "  Mortgage Principal", summaries, YearlySummary::mortgagePrincipal);
            writeTotalRow(writer, "Mortgage Repayment (Extra Principal)", summaries, YearlySummary::mortgageRepayment);
            writeTotalRow(writer, "Health Premiums", summaries, YearlySummary::healthPremiums);
            writeTotalRow(writer, "  of which IRMAA", summaries, YearlySummary::irmaaSurcharge);

            writeTotalRow(writer, "TOTAL CASH OUTFLOWS", summaries, YearlySummary::totalCashOutflows);

            // Deficit
            writeTotalRow(writer, "Deficit", summaries, YearlySummary::deficit);

            // === ASSETS SECTION ===
            writeSectionHeader(writer, "ASSETS", summaries.length);

            writeTotalRow(writer, "Total Qualified Assets", summaries, YearlySummary::qualifiedAssets);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Qualified Assets", summaries, name,
                        ind -> ind.qualifiedAssets());
            }

            writeTotalRow(writer, "Total Non-Qualified Assets", summaries, YearlySummary::nonQualifiedAssets);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Non-Qualified Assets", summaries, name,
                        ind -> ind.nonQualifiedAssets());
            }

            writeTotalRow(writer, "Total Roth Assets", summaries, YearlySummary::rothAssets);
            for (String name : allNames) {
                writeIndividualRow(writer, name + " Roth Assets", summaries, name,
                        ind -> ind.rothAssets());
            }

            writeTotalRow(writer, "Total Cash", summaries, YearlySummary::cash);
            writeTotalRow(writer, "Total Real Estate", summaries, YearlySummary::realEstate);
            writeTotalRow(writer, "Total Life Insurance Cash Value", summaries, YearlySummary::lifeInsuranceCash);

            writeTotalRow(writer, "TOTAL ASSETS", summaries, YearlySummary::totalAssets);

            // === LIABILITIES SECTION ===
            writeSectionHeader(writer, "LIABILITIES", summaries.length);

            writeTotalRow(writer, "Outstanding Mortgage Balance", summaries, YearlySummary::mortgageBalance);
        }
    }

    /**
     * Writes a section header row.
     */
    private void writeSectionHeader(BufferedWriter writer, String sectionName, int yearCount) throws IOException {
        StringBuilder sb = new StringBuilder("--- " + sectionName + " ---");
        for (int i = 0; i < yearCount; i++) {
            sb.append(",");
        }
        writer.write(sb.toString());
        writer.newLine();
    }

    /**
     * Writes the header row with "Item" and all years.
     */
    private void writeHeaderRow(BufferedWriter writer, YearlySummary[] summaries) throws IOException {
        StringBuilder sb = new StringBuilder("Item");
        for (YearlySummary summary : summaries) {
            if (summary != null) {
                sb.append(",").append(summary.year());
            }
        }
        writer.write(sb.toString());
        writer.newLine();
    }

    /**
     * Writes a row with total values from YearlySummary.
     */
    private void writeTotalRow(BufferedWriter writer, String label, YearlySummary[] summaries,
                               java.util.function.ToDoubleFunction<YearlySummary> valueExtractor) throws IOException {
        StringBuilder sb = new StringBuilder(label);
        for (YearlySummary summary : summaries) {
            if (summary != null) {
                sb.append(",").append(formatValue(valueExtractor.applyAsDouble(summary)));
            }
        }
        writer.write(sb.toString());
        writer.newLine();
    }

    /**
     * Writes a row with individual values from IndividualYearlySummary.
     */
    private void writeIndividualRow(BufferedWriter writer, String label, YearlySummary[] summaries,
                                    String individualName,
                                    java.util.function.ToDoubleFunction<IndividualYearlySummary> valueExtractor) throws IOException {
        StringBuilder sb = new StringBuilder(label);
        for (YearlySummary summary : summaries) {
            double value = 0.0;
            if (summary != null) {
                IndividualYearlySummary individual = summary.getIndividualSummary(individualName);
                if (individual != null) {
                    value = valueExtractor.applyAsDouble(individual);
                }
            }
            sb.append(",").append(formatValue(value));
        }
        writer.write(sb.toString());
        writer.newLine();
    }

    /**
     * Writes a row for each individual showing their name and age for each year.
     */
    private void writeAgeRows(BufferedWriter writer, YearlySummary[] summaries, Set<String> allNames) throws IOException {
        for (String name : allNames) {
            StringBuilder sb = new StringBuilder(name + " Age");
            for (YearlySummary summary : summaries) {
                if (summary != null) {
                    IndividualYearlySummary individual = summary.getIndividualSummary(name);
                    if (individual != null && individual.person() != null) {
                        int age = individual.person().getAgeInYear(summary.year());
                        sb.append(",").append(age);
                    } else {
                        sb.append(",");
                    }
                }
            }
            writer.write(sb.toString());
            writer.newLine();
        }
    }

    /**
     * Formats a double value for CSV output (2 decimal places).
     */
    private String formatValue(double value) {
        return String.format("%.2f", value);
    }
}
