package rg.financialplanning.web.service;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.springframework.stereotype.Service;
import rg.financialplanning.export.FinancialPlanInputs;
import rg.financialplanning.life.LifeAssumptions;
import rg.financialplanning.life.LifePolicy;
import rg.financialplanning.web.db.LifePolicyRepository;
import rg.financialplanning.web.dto.LifeSummaryDTO;
import rg.financialplanning.export.PdfExporter;
import rg.financialplanning.export.PdfNarrative;
import rg.financialplanning.web.explain.ExplainPrompt;
import rg.financialplanning.web.explain.PdfNarrativeService;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.parser.FinancialDataProcessor;
import rg.financialplanning.web.dto.SaveData;
import rg.financialplanning.web.dto.FinancialEntryDTO;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;
import rg.financialplanning.web.dto.RateDTO;
import rg.financialplanning.web.dto.SensitivityAnalysisRequestDTO;
import rg.financialplanning.web.dto.SensitivityAnalysisResponseDTO;
import rg.financialplanning.web.dto.SensitivityRowDTO;
import rg.financialplanning.web.dto.SensitivityCellDTO;
import rg.financialplanning.web.dto.RothComparisonRequestDTO;
import rg.financialplanning.web.dto.RothComparisonResponseDTO;
import rg.financialplanning.web.dto.RothComparisonRowDTO;
import rg.financialplanning.web.dto.RothComparisonCellDTO;
import rg.financialplanning.web.dto.StateScenarioRequestDTO;
import rg.financialplanning.web.dto.StateScenarioResponseDTO;
import rg.financialplanning.web.dto.StateScenarioRowDTO;
import rg.financialplanning.web.dto.StateScenarioCellDTO;
import rg.financialplanning.web.dto.StateScenarioDTO;
import rg.financialplanning.model.FilingStatus;
import rg.financialplanning.calculator.StateTaxCalculatorFactory;
import rg.financialplanning.model.State;
import rg.financialplanning.model.StateByYear;
import rg.financialplanning.strategy.CompositeTaxOptimizationStrategy;
import rg.financialplanning.strategy.NoOpRothConversionStrategy;
import rg.financialplanning.strategy.RMDOptimizationStrategy;
import rg.financialplanning.strategy.ExpenseManagementStrategy;
import rg.financialplanning.strategy.RothConversionOptimizationStrategy;
import rg.financialplanning.strategy.TaxCalculationStrategy;
import rg.financialplanning.web.dto.StateByYearDTO;
import rg.financialplanning.model.HomeMove;
import rg.financialplanning.web.dto.HomeMoveDTO;
import rg.financialplanning.web.dto.ScenarioPdfRequestDTO;
import rg.financialplanning.web.dto.YearlySummaryDTO;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class FinancialPlanService {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Writes the PDF's narrative pages; absent in tests and when no store is wired, and the PDF then uses the planner's own text. */
    private PdfNarrativeService narratives;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNarratives(PdfNarrativeService narratives) {
        this.narratives = narratives;
    }

    /** The plan's life policies; absent in tests, and the projection then has no estate figure. */
    private LifePolicyRepository lifePolicies;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLifePolicies(LifePolicyRepository lifePolicies) {
        this.lifePolicies = lifePolicies;
    }

    public List<LifePolicy> policies() {
        return lifePolicies == null ? List.of() : lifePolicies.load();
    }

    /** A processor over the plan's life policies; callers set entries, moves and strategy. */
    private FinancialDataProcessor newProcessor() {
        FinancialDataProcessor processor = new FinancialDataProcessor();
        processor.setLifePolicies(policies());
        return processor;
    }

    /** Entries as the engine takes them; a row of a retired type (death benefit, premium) is left out. */
    static List<FinancialEntry> toEntries(List<FinancialEntryDTO> entries) {
        List<FinancialEntry> out = new ArrayList<>();
        if (entries == null) return out;
        for (FinancialEntryDTO e : entries) {
            if (ItemType.isRetired(e.getItemType())) continue;
            out.add(e.toEntry());
        }
        return out;
    }

    /** The projection with its estate figures and the assumptions they rest on, for the Life Insurance tab. */
    public LifeSummaryDTO lifeSummary(FinancialPlanDTO planData) {
        YearlySummary[] summaries = project(planData);
        LifeSummaryDTO out = new LifeSummaryDTO();
        out.assumptions = LifeAssumptions.lines(policies(), summaries);
        out.years = Arrays.stream(summaries).map(YearlySummaryDTO::from).collect(Collectors.toList());
        return out;
    }

    // Default rates for each item type
    private static final Map<ItemType, Double> DEFAULT_RATES = new LinkedHashMap<>();

    static {
        DEFAULT_RATES.put(ItemType.INCOME, 3.0);
        DEFAULT_RATES.put(ItemType.EXPENSE, 3.0);
        DEFAULT_RATES.put(ItemType.NON_QUALIFIED, 6.0);
        DEFAULT_RATES.put(ItemType.QUALIFIED, 6.0);
        DEFAULT_RATES.put(ItemType.ROTH, 6.0);
        DEFAULT_RATES.put(ItemType.CASH, 2.0);
        DEFAULT_RATES.put(ItemType.REAL_ESTATE, 3.0);
        DEFAULT_RATES.put(ItemType.LIFE_INSURANCE_CASH, 4.0);
        DEFAULT_RATES.put(ItemType.SOCIAL_SECURITY_BENEFITS, 2.0);
        DEFAULT_RATES.put(ItemType.ROTH_CONTRIBUTION, 0.0);
        DEFAULT_RATES.put(ItemType.QUALIFIED_CONTRIBUTION, 0.0);
        DEFAULT_RATES.put(ItemType.MORTGAGE, 6.5);
        DEFAULT_RATES.put(ItemType.MORTGAGE_REPAYMENT, 0.0);
        DEFAULT_RATES.put(ItemType.HEALTH_PREMIUM, 5.5);
    }

    public List<RateDTO> getDefaultRates() {
        return DEFAULT_RATES.entrySet().stream()
                .map(entry -> RateDTO.fromItemType(entry.getKey(), entry.getValue()))
                .collect(Collectors.toList());
    }

    /** The yearly projection as JSON rows, for the results table (the PDF carries the full report). */
    public List<YearlySummaryDTO> generateSummaries(FinancialPlanDTO planData) {
        return Arrays.stream(project(planData)).map(YearlySummaryDTO::from).collect(Collectors.toList());
    }

    /** The plan run year by year with the default strategy, notes included. */
    public YearlySummary[] project(FinancialPlanDTO planData) {
        List<FinancialEntry> entries = toEntries(planData.getEntries());
        Map<String, Person> personsByName = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));
        Map<ItemType, Double> rates = convertRates(planData.getRates());

        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);
        return processor.generateYearlySummaries(rates, personsByName);
    }

    public byte[] generatePdf(FinancialPlanDTO planData) throws IOException {
        return generatePdf(planData, false);
    }

    /** @param todaysDollars draw the charts in first-year dollars instead of nominal */
    public byte[] generatePdf(FinancialPlanDTO planData, boolean todaysDollars) throws IOException {
        return generatePdf(planData, todaysDollars, false);
    }

    /** @param refreshNarrative write the narrative pages again instead of reading the stored text */
    public byte[] generatePdf(FinancialPlanDTO planData, boolean todaysDollars, boolean refreshNarrative) throws IOException {
        // Convert DTOs to domain models
        List<FinancialEntry> entries = toEntries(planData.getEntries());

        List<Person> persons = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toList());

        Map<String, Person> personsByName = persons.stream()
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));

        Map<ItemType, Double> rates = convertRates(planData.getRates());

        // Use existing FinancialDataProcessor
        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);
        YearlySummary[] summaries = processor.generateYearlySummaries(rates, personsByName);

        // Generate PDF to temp file, then read bytes
        Path tempFile = Files.createTempFile("financial_plan_", ".pdf");
        try {
            FinancialPlanInputs inputs = new FinancialPlanInputs(entries, persons, rates, policies());
            PdfExporter exporter = new PdfExporter().todaysDollars(todaysDollars);
            PdfNarrative narrative = narrative(planData, summaries, todaysDollars ? rates.getOrDefault(ItemType.EXPENSE, 0.0) : 0.0,
                    null, refreshNarrative);
            exporter.exportYearlySummariesToPdf(summaries, inputs, tempFile, narrative);
            return Files.readAllBytes(tempFile);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private PdfNarrative narrative(FinancialPlanDTO planData, YearlySummary[] summaries, double deflateRate, String scenario,
                                   boolean refresh) {
        if (narratives == null) return null;
        try {
            return narratives.narrative(planData, summaries, deflateRate, scenario, refresh);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** One line naming what a scenario changes, for the prompt; null for the plain plan. */
    static String scenarioLine(ScenarioPdfRequestDTO r) {
        List<String> parts = new ArrayList<>();
        if (r.getScenarioName() != null && !r.getScenarioName().isBlank()) parts.add("named \"" + r.getScenarioName().trim() + "\"");
        if (r.getRothConversionThreshold() != null) {
            parts.add(r.getRothConversionThreshold() <= 0 ? "no Roth conversions at all"
                    : "Roth conversions up to a taxable income of " + rg.financialplanning.export.PlanCharts.money(r.getRothConversionThreshold()));
        }
        if (r.getRateType() != null && r.getRateValue() != null) {
            parts.add("the " + r.getRateType().toLowerCase(Locale.ROOT).replace('_', ' ') + " rate set to " + r.getRateValue() + "% a year");
        }
        if (r.getScenarioStatesByYear() != null && !r.getScenarioStatesByYear().isEmpty()) {
            parts.add("state of residence " + ExplainPrompt.stateSpans(r.getScenarioStatesByYear()));
        }
        if (r.getHomeMoves() != null && !r.getHomeMoves().isEmpty()) {
            parts.add(r.getHomeMoves().size() == 1 ? "the home sold and another bought on the move"
                    : r.getHomeMoves().size() + " home sales and purchases on the moves");
        }
        return parts.isEmpty() ? null : "This report is a scenario " + String.join("; ", parts) + ".";
    }

    /**
     * Generates a PDF for a specific scenario with custom parameters.
     * Supports:
     * - Roth conversion threshold override
     * - Rate type/value override for sensitivity analysis
     * - State configuration override for state scenarios
     */
    public byte[] generateScenarioPdf(ScenarioPdfRequestDTO request) throws IOException {
        return generateScenarioPdf(request, false);
    }

    public byte[] generateScenarioPdf(ScenarioPdfRequestDTO request, boolean refreshNarrative) throws IOException {
        FinancialPlanDTO planData = request.getPlanData();

        // Convert DTOs to domain models
        List<FinancialEntry> entries = toEntries(planData.getEntries());

        List<Person> persons = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toList());

        Map<String, Person> personsByName = persons.stream()
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));

        Map<ItemType, Double> rates = convertRates(planData.getRates());

        // Apply rate overrides for sensitivity analysis scenarios
        if (request.getRateType() != null && request.getRateValue() != null) {
            applyRateOverride(rates, request.getRateType(), request.getRateValue());
        }

        // Parse filing status
        FilingStatus filingStatus;
        try {
            filingStatus = FilingStatus.valueOf(request.getFilingStatus());
        } catch (IllegalArgumentException e) {
            filingStatus = FilingStatus.MARRIED_FILING_JOINTLY;
        }

        // Determine state configuration - use scenario override if provided
        List<StateByYear> statesByYear;
        if (request.getScenarioStatesByYear() != null && !request.getScenarioStatesByYear().isEmpty()) {
            statesByYear = convertStatesByYear(request.getScenarioStatesByYear());
        } else {
            statesByYear = convertStatesByYear(planData.getStatesByYear());
        }

        // Create the appropriate tax optimization strategy
        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);
        processor.setHomeMoves(toHomeMoves(request.getHomeMoves(), statesByYear));

        if (request.getRothConversionThreshold() != null) {
            // Roth comparison scenario with specific threshold
            if (request.getRothConversionThreshold() <= 0) {
                // No conversion scenario
                processor.setTaxOptimizationStrategy(
                        new CompositeTaxOptimizationStrategy(
                                new RMDOptimizationStrategy(),
                                new ExpenseManagementStrategy(),
                                new NoOpRothConversionStrategy(filingStatus),
                                new TaxCalculationStrategy(filingStatus, statesByYear)
                        )
                );
            } else {
                // Specific bracket threshold
                processor.setTaxOptimizationStrategy(
                        new CompositeTaxOptimizationStrategy(filingStatus, statesByYear, request.getRothConversionThreshold())
                );
            }
        } else {
            // Default strategy with state configuration
            processor.setTaxOptimizationStrategy(
                    new CompositeTaxOptimizationStrategy(filingStatus, statesByYear)
            );
        }

        YearlySummary[] summaries = processor.generateYearlySummaries(rates, personsByName);

        // Generate PDF to temp file, then read bytes
        Path tempFile = Files.createTempFile("financial_plan_scenario_", ".pdf");
        try {
            FinancialPlanInputs inputs = new FinancialPlanInputs(entries, persons, rates, policies());
            PdfExporter exporter = new PdfExporter();
            PdfNarrative narrative = narrative(planData, summaries, 0.0, scenarioLine(request), refreshNarrative);
            exporter.exportYearlySummariesToPdf(summaries, inputs, tempFile, narrative);
            return Files.readAllBytes(tempFile);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private void applyRateOverride(Map<ItemType, Double> rates, String rateType, double rateValue) {
        List<ItemType> targetItemTypes;
        switch (rateType.toUpperCase()) {
            case "ALL_ASSETS":
                targetItemTypes = List.of(ItemType.QUALIFIED, ItemType.NON_QUALIFIED, ItemType.ROTH);
                break;
            case "QUALIFIED":
                targetItemTypes = List.of(ItemType.QUALIFIED);
                break;
            case "NON_QUALIFIED":
                targetItemTypes = List.of(ItemType.NON_QUALIFIED);
                break;
            case "ROTH":
                targetItemTypes = List.of(ItemType.ROTH);
                break;
            case "EXPENSE":
            default:
                targetItemTypes = List.of(ItemType.EXPENSE);
                break;
        }

        for (ItemType targetType : targetItemTypes) {
            rates.put(targetType, rateValue);
        }
    }

    public String exportAsJson(FinancialPlanDTO planData) {
        SaveData saveData = convertToSaveData(planData);
        return GSON.toJson(saveData);
    }

    public FinancialPlanDTO importFromJson(String json) {
        SaveData saveData = GSON.fromJson(json, SaveData.class);
        return convertFromSaveData(saveData);
    }

    private Map<ItemType, Double> convertRates(Map<String, Double> stringRates) {
        Map<ItemType, Double> rates = new HashMap<>();
        for (Map.Entry<String, Double> entry : stringRates.entrySet()) {
            try {
                ItemType type = ItemType.valueOf(entry.getKey());
                rates.put(type, entry.getValue());
            } catch (IllegalArgumentException e) {
                // Skip invalid item types
            }
        }
        // Fill in any missing rates with defaults
        for (Map.Entry<ItemType, Double> defaultEntry : DEFAULT_RATES.entrySet()) {
            rates.putIfAbsent(defaultEntry.getKey(), defaultEntry.getValue());
        }
        return rates;
    }

    private List<StateByYear> convertStatesByYear(List<StateByYearDTO> statesByYearDTO) {
        if (statesByYearDTO == null || statesByYearDTO.isEmpty()) {
            return List.of();
        }

        List<StateByYear> statesByYear = new ArrayList<>();
        for (StateByYearDTO dto : statesByYearDTO) {
            try {
                State state = State.valueOf(dto.getState());
                statesByYear.add(new StateByYear(state, dto.getStartYear(), dto.getEndYear()));
            } catch (IllegalArgumentException e) {
                // Skip invalid states
            }
        }
        return statesByYear;
    }

    private SaveData convertToSaveData(FinancialPlanDTO planData) {
        SaveData saveData = new SaveData();

        // Convert persons
        List<SaveData.PersonData> personDataList = planData.getPersons().stream()
                .map(p -> {
                    SaveData.PersonData d = new SaveData.PersonData(p.getName(), p.getYearOfBirth(), p.isSelfEmployed());
                    d.setSocialSecurityFraMonthly(p.getSocialSecurityFraMonthly());
                    d.setSocialSecurityClaimAge(p.getSocialSecurityClaimAge());
                    d.setPreMedicarePremiumMonthly(p.getPreMedicarePremiumMonthly());
                    d.setMedicarePlanPremiumMonthly(p.getMedicarePlanPremiumMonthly());
                    d.setEarnings(p.getEarnings());
                    return d;
                })
                .collect(Collectors.toList());
        saveData.setPersons(personDataList);

        // Convert entries
        List<SaveData.EntryData> entryDataList = planData.getEntries().stream()
                .map(e -> {
                    SaveData.EntryData d = new SaveData.EntryData(
                            e.getPersonName(), e.getItemType(), e.getDescription(),
                            e.getValue(), e.getStartYear(), e.getEndYear());
                    d.setSource(e.getSource());
                    d.setAnnualPayment(e.getAnnualPayment());
                    return d;
                })
                .collect(Collectors.toList());
        saveData.setEntries(entryDataList);

        // Convert rates
        saveData.setRates(new HashMap<>(planData.getRates()));

        if (planData.getStatesByYear() != null) {
            saveData.setStatesByYear(planData.getStatesByYear().stream()
                    .map(s -> new SaveData.StateByYearData(s.getState(), s.getStartYear(), s.getEndYear()))
                    .collect(Collectors.toList()));
        }

        return saveData;
    }

    private FinancialPlanDTO convertFromSaveData(SaveData saveData) {
        FinancialPlanDTO dto = new FinancialPlanDTO();

        // Convert persons
        if (saveData.getPersons() != null) {
            List<PersonDTO> persons = saveData.getPersons().stream()
                    .map(p -> {
                        PersonDTO d = new PersonDTO(p.getName(), p.getYearOfBirth(), p.isSelfEmployed());
                        d.setSocialSecurityFraMonthly(p.getSocialSecurityFraMonthly());
                        d.setSocialSecurityClaimAge(p.getSocialSecurityClaimAge());
                        d.setPreMedicarePremiumMonthly(p.getPreMedicarePremiumMonthly());
                        d.setMedicarePlanPremiumMonthly(p.getMedicarePlanPremiumMonthly());
                        d.setEarnings(p.getEarnings());
                        return d;
                    })
                    .collect(Collectors.toList());
            dto.setPersons(persons);
        }

        // Convert entries
        if (saveData.getEntries() != null) {
            List<FinancialEntryDTO> entries = new ArrayList<>();
            long id = 1;
            for (SaveData.EntryData e : saveData.getEntries()) {
                if (ItemType.isRetired(e.getItemType())) continue;
                FinancialEntryDTO entryDTO = new FinancialEntryDTO(
                        e.getPersonName(),
                        e.getItemType(),
                        e.getDescription(),
                        e.getValue(),
                        e.getStartYear(),
                        e.getEndYear());
                entryDTO.setId(id++);
                entryDTO.setSource(e.getSource());
                entryDTO.setAnnualPayment(e.getAnnualPayment());
                entries.add(entryDTO);
            }
            dto.setEntries(entries);
        }

        // Convert rates
        if (saveData.getRates() != null) {
            Map<String, Double> rates = new HashMap<>(saveData.getRates());
            rates.keySet().removeIf(ItemType::isRetired);
            dto.setRates(rates);
        }

        if (saveData.getStatesByYear() != null) {
            dto.setStatesByYear(saveData.getStatesByYear().stream()
                    .map(s -> new StateByYearDTO(s.getState(), s.getStartYear(), s.getEndYear()))
                    .collect(Collectors.toList()));
        }

        return dto;
    }

    public SensitivityAnalysisResponseDTO runSensitivityAnalysis(SensitivityAnalysisRequestDTO request) {
        FinancialPlanDTO planData = request.getPlanData();
        String rateTypeStr = request.getRateType();
        double minRate = request.getMinRate();
        double maxRate = request.getMaxRate();
        double rateIncrement = request.getRateIncrement();
        int yearIncrement = request.getYearIncrement();

        // Determine which ItemType(s) to vary based on rateType
        List<ItemType> targetItemTypes;
        String rateTypeLabel;
        switch (rateTypeStr.toUpperCase()) {
            case "ALL_ASSETS":
                targetItemTypes = List.of(ItemType.QUALIFIED, ItemType.NON_QUALIFIED, ItemType.ROTH);
                rateTypeLabel = "All Asset Growth";
                break;
            case "QUALIFIED":
                targetItemTypes = List.of(ItemType.QUALIFIED);
                rateTypeLabel = "Qualified Asset Growth";
                break;
            case "NON_QUALIFIED":
                targetItemTypes = List.of(ItemType.NON_QUALIFIED);
                rateTypeLabel = "Non-Qualified Asset Growth";
                break;
            case "ROTH":
                targetItemTypes = List.of(ItemType.ROTH);
                rateTypeLabel = "Roth Asset Growth";
                break;
            case "EXPENSE":
            default:
                targetItemTypes = List.of(ItemType.EXPENSE);
                rateTypeLabel = "Expense Growth";
                break;
        }

        // Convert DTOs to domain models
        List<FinancialEntry> entries = toEntries(planData.getEntries());

        List<Person> persons = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toList());

        Map<String, Person> personsByName = persons.stream()
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));

        Map<ItemType, Double> baseRates = convertRates(planData.getRates());

        // Setup processor to find year range
        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);

        int firstDataYear = processor.getEarliestStartYear();
        int lastDataYear = processor.getLatestEndYear();

        // Calculate milestone years (Year 5, Year 10, etc. from first data year)
        List<Integer> milestoneYears = new ArrayList<>();
        for (int year = firstDataYear + yearIncrement; year <= lastDataYear; year += yearIncrement) {
            milestoneYears.add(year);
        }
        // Always include the final year if not already included
        if (milestoneYears.isEmpty() || milestoneYears.get(milestoneYears.size() - 1) != lastDataYear) {
            milestoneYears.add(lastDataYear);
        }

        // Generate rows for each rate value
        List<SensitivityRowDTO> rows = new ArrayList<>();
        for (double rateValue = minRate; rateValue <= maxRate + 0.001; rateValue += rateIncrement) {
            // Round to avoid floating point issues
            double roundedRate = Math.round(rateValue * 100.0) / 100.0;

            // Clone rates and override the target rate type(s)
            Map<ItemType, Double> rates = new HashMap<>(baseRates);
            for (ItemType targetType : targetItemTypes) {
                rates.put(targetType, roundedRate);
            }

            // Generate summaries with this rate
            processor.setEntries(entries);
            YearlySummary[] summaries = processor.generateYearlySummaries(rates, personsByName);

            // Track first shortfall year
            Integer firstShortfallYear = null;
            for (YearlySummary summary : summaries) {
                if (summary.deficit() > 0) {
                    firstShortfallYear = summary.year();
                    break;
                }
            }

            // Build cells for each milestone
            List<SensitivityCellDTO> cells = new ArrayList<>();
            for (int milestoneYear : milestoneYears) {
                int index = milestoneYear - firstDataYear;
                if (index >= 0 && index < summaries.length) {
                    YearlySummary summary = summaries[index];

                    // Check if any year up to this milestone had a shortfall
                    boolean hasShortfall = firstShortfallYear != null && firstShortfallYear <= milestoneYear;

                    if (hasShortfall) {
                        cells.add(new SensitivityCellDTO(milestoneYear, null, true, firstShortfallYear));
                    } else {
                        cells.add(new SensitivityCellDTO(milestoneYear, summary.netWorth(), false, null));
                    }
                }
            }

            rows.add(new SensitivityRowDTO(roundedRate, cells));
        }

        SensitivityAnalysisResponseDTO response = new SensitivityAnalysisResponseDTO();
        response.setRateType(rateTypeStr);
        response.setRateTypeLabel(rateTypeLabel);
        response.setFirstDataYear(firstDataYear);
        response.setMilestoneYears(milestoneYears);
        response.setRows(rows);
        return response;
    }

    public RothComparisonResponseDTO runRothConversionComparison(RothComparisonRequestDTO request) {
        FinancialPlanDTO planData = request.getPlanData();
        int yearIncrement = request.getYearIncrement();

        // Parse filing status
        FilingStatus filingStatus;
        try {
            filingStatus = FilingStatus.valueOf(request.getFilingStatus());
        } catch (IllegalArgumentException e) {
            filingStatus = FilingStatus.MARRIED_FILING_JOINTLY;
        }

        // Convert DTOs to domain models
        List<FinancialEntry> entries = toEntries(planData.getEntries());

        List<Person> persons = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toList());

        Map<String, Person> personsByName = persons.stream()
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));

        Map<ItemType, Double> rates = convertRates(planData.getRates());

        // Setup processor to find year range
        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);

        int firstDataYear = processor.getEarliestStartYear();
        int lastDataYear = processor.getLatestEndYear();

        // Calculate milestone years
        List<Integer> milestoneYears = new ArrayList<>();
        for (int year = firstDataYear + yearIncrement; year <= lastDataYear; year += yearIncrement) {
            milestoneYears.add(year);
        }
        if (milestoneYears.isEmpty() || milestoneYears.get(milestoneYears.size() - 1) != lastDataYear) {
            milestoneYears.add(lastDataYear);
        }

        // Define scenarios with bracket thresholds
        double bracket12 = filingStatus == FilingStatus.SINGLE || filingStatus == FilingStatus.MARRIED_FILING_SEPARATELY
                ? RothConversionOptimizationStrategy.SINGLE_12_PERCENT_BRACKET
                : RothConversionOptimizationStrategy.MFJ_12_PERCENT_BRACKET;
        double bracket22 = filingStatus == FilingStatus.SINGLE || filingStatus == FilingStatus.MARRIED_FILING_SEPARATELY
                ? RothConversionOptimizationStrategy.SINGLE_22_PERCENT_BRACKET
                : RothConversionOptimizationStrategy.MFJ_22_PERCENT_BRACKET;
        double bracket24 = filingStatus == FilingStatus.SINGLE || filingStatus == FilingStatus.MARRIED_FILING_SEPARATELY
                ? RothConversionOptimizationStrategy.SINGLE_24_PERCENT_BRACKET
                : RothConversionOptimizationStrategy.MFJ_24_PERCENT_BRACKET;

        // Convert states by year
        List<StateByYear> statesByYear = convertStatesByYear(planData.getStatesByYear());

        // Generate baseline summaries (no conversion)
        FinancialDataProcessor baselineProcessor = newProcessor();
        baselineProcessor.setEntries(entries);
        baselineProcessor.setTaxOptimizationStrategy(
                new CompositeTaxOptimizationStrategy(
                        new RMDOptimizationStrategy(),
                        new ExpenseManagementStrategy(),
                        new NoOpRothConversionStrategy(filingStatus),
                        new TaxCalculationStrategy(filingStatus, statesByYear)
                )
        );
        YearlySummary[] baselineSummaries = baselineProcessor.generateYearlySummaries(rates, personsByName);

        // Build rows for each scenario
        List<RothComparisonRowDTO> rows = new ArrayList<>();

        // Scenario 1: No Conversion (baseline)
        rows.add(buildRothComparisonRow("No Conversion", null, entries, rates, personsByName,
                filingStatus, statesByYear, milestoneYears, firstDataYear, baselineSummaries, baselineSummaries));

        // Scenario 2: Fill 12% Bracket
        rows.add(buildRothComparisonRow("Fill 12% Bracket", bracket12, entries, rates, personsByName,
                filingStatus, statesByYear, milestoneYears, firstDataYear, baselineSummaries, null));

        // Scenario 3: Fill 22% Bracket
        rows.add(buildRothComparisonRow("Fill 22% Bracket", bracket22, entries, rates, personsByName,
                filingStatus, statesByYear, milestoneYears, firstDataYear, baselineSummaries, null));

        // Scenario 4: Fill 24% Bracket
        rows.add(buildRothComparisonRow("Fill 24% Bracket", bracket24, entries, rates, personsByName,
                filingStatus, statesByYear, milestoneYears, firstDataYear, baselineSummaries, null));

        RothComparisonResponseDTO response = new RothComparisonResponseDTO();
        response.setFirstDataYear(firstDataYear);
        response.setMilestoneYears(milestoneYears);
        response.setRows(rows);
        return response;
    }

    private RothComparisonRowDTO buildRothComparisonRow(
            String scenarioName,
            Double bracketThreshold,
            List<FinancialEntry> entries,
            Map<ItemType, Double> rates,
            Map<String, Person> personsByName,
            FilingStatus filingStatus,
            List<StateByYear> statesByYear,
            List<Integer> milestoneYears,
            int firstDataYear,
            YearlySummary[] baselineSummaries,
            YearlySummary[] precomputedSummaries) {

        YearlySummary[] summaries;
        if (precomputedSummaries != null) {
            summaries = precomputedSummaries;
        } else {
            FinancialDataProcessor processor = newProcessor();
            processor.setEntries(entries);
            processor.setTaxOptimizationStrategy(
                    new CompositeTaxOptimizationStrategy(filingStatus, statesByYear, bracketThreshold)
            );
            summaries = processor.generateYearlySummaries(rates, personsByName);
        }

        // Track first shortfall year
        Integer firstShortfallYear = null;
        for (YearlySummary summary : summaries) {
            if (summary.deficit() > 0) {
                firstShortfallYear = summary.year();
                break;
            }
        }

        // Build cells for each milestone
        List<RothComparisonCellDTO> cells = new ArrayList<>();
        for (int milestoneYear : milestoneYears) {
            int index = milestoneYear - firstDataYear;
            if (index >= 0 && index < summaries.length) {
                YearlySummary summary = summaries[index];
                YearlySummary baseline = baselineSummaries[index];

                // Calculate cumulative taxes
                double cumulativeTaxes = 0;
                for (int i = 0; i <= index; i++) {
                    cumulativeTaxes += summaries[i].federalIncomeTax() + summaries[i].stateIncomeTax();
                }

                boolean hasShortfall = firstShortfallYear != null && firstShortfallYear <= milestoneYear;

                cells.add(new RothComparisonCellDTO(
                        milestoneYear,
                        summary.netWorth(),
                        summary.netWorth() - baseline.netWorth(),
                        cumulativeTaxes,
                        summary.rothAssets(),
                        hasShortfall,
                        hasShortfall ? firstShortfallYear : null
                ));
            }
        }

        return new RothComparisonRowDTO(scenarioName, bracketThreshold, cells);
    }

    public StateScenarioResponseDTO runStateScenarioAnalysis(StateScenarioRequestDTO request) {
        FinancialPlanDTO planData = request.getPlanData();
        List<StateScenarioDTO> scenarios = request.getScenarios();
        int yearIncrement = request.getYearIncrement();

        // Validate request
        if (scenarios == null || scenarios.size() < 2) {
            throw new IllegalArgumentException("At least 2 scenarios are required for comparison");
        }
        if (scenarios.size() > 5) {
            throw new IllegalArgumentException("Maximum 5 scenarios are allowed");
        }

        // Parse filing status
        FilingStatus filingStatus;
        try {
            filingStatus = FilingStatus.valueOf(request.getFilingStatus());
        } catch (IllegalArgumentException e) {
            filingStatus = FilingStatus.MARRIED_FILING_JOINTLY;
        }

        // Convert DTOs to domain models
        List<FinancialEntry> entries = toEntries(planData.getEntries());

        List<Person> persons = planData.getPersons().stream()
                .map(p -> SocialSecurityRecords.toPerson(p, planData))
                .collect(Collectors.toList());

        Map<String, Person> personsByName = persons.stream()
                .collect(Collectors.toMap(Person::name, p -> p, (a, b) -> a));

        Map<ItemType, Double> rates = convertRates(planData.getRates());

        // Setup processor to find year range
        FinancialDataProcessor processor = newProcessor();
        processor.setEntries(entries);

        int firstDataYear = processor.getEarliestStartYear();
        int lastDataYear = processor.getLatestEndYear();

        // Calculate milestone years
        List<Integer> milestoneYears = new ArrayList<>();
        for (int year = firstDataYear + yearIncrement; year <= lastDataYear; year += yearIncrement) {
            milestoneYears.add(year);
        }
        if (milestoneYears.isEmpty() || milestoneYears.get(milestoneYears.size() - 1) != lastDataYear) {
            milestoneYears.add(lastDataYear);
        }

        // Generate baseline summaries from first scenario
        StateScenarioDTO baselineScenario = scenarios.get(0);
        List<StateByYear> baselineStatesByYear = convertStatesByYear(baselineScenario.getStatesByYear());

        FinancialDataProcessor baselineProcessor = newProcessor();
        baselineProcessor.setEntries(entries);
        baselineProcessor.setTaxOptimizationStrategy(
                new CompositeTaxOptimizationStrategy(filingStatus, baselineStatesByYear)
        );
        baselineProcessor.setHomeMoves(toHomeMoves(baselineScenario.getHomeMoves(), baselineStatesByYear));
        YearlySummary[] baselineSummaries = baselineProcessor.generateYearlySummaries(rates, personsByName);

        // Build rows for each scenario
        List<StateScenarioRowDTO> rows = new ArrayList<>();

        for (int i = 0; i < scenarios.size(); i++) {
            StateScenarioDTO scenario = scenarios.get(i);
            List<StateByYear> scenarioStatesByYear = convertStatesByYear(scenario.getStatesByYear());

            rows.add(buildStateScenarioRow(
                    scenario.getName(),
                    scenarioStatesByYear,
                    toHomeMoves(scenario.getHomeMoves(), scenarioStatesByYear),
                    entries,
                    rates,
                    personsByName,
                    filingStatus,
                    milestoneYears,
                    firstDataYear,
                    baselineSummaries,
                    i == 0 ? baselineSummaries : null  // Use precomputed for baseline
            ));
        }

        StateScenarioResponseDTO response = new StateScenarioResponseDTO();
        response.setFirstDataYear(firstDataYear);
        response.setMilestoneYears(milestoneYears);
        response.setRows(rows);
        return response;
    }

    /** The engine's events for a scenario's home moves; an empty list when it has none. */
    static List<HomeMove> toHomeMoves(List<HomeMoveDTO> moves, List<StateByYear> statesByYear) {
        List<HomeMove> out = new ArrayList<>();
        if (moves != null) for (HomeMoveDTO m : moves) if (m != null && m.getYear() > 0) out.add(m.toHomeMove(statesByYear));
        return out;
    }

    private StateScenarioRowDTO buildStateScenarioRow(
            String scenarioName,
            List<StateByYear> statesByYear,
            List<HomeMove> homeMoves,
            List<FinancialEntry> entries,
            Map<ItemType, Double> rates,
            Map<String, Person> personsByName,
            FilingStatus filingStatus,
            List<Integer> milestoneYears,
            int firstDataYear,
            YearlySummary[] baselineSummaries,
            YearlySummary[] precomputedSummaries) {

        YearlySummary[] summaries;
        if (precomputedSummaries != null) {
            summaries = precomputedSummaries;
        } else {
            FinancialDataProcessor processor = newProcessor();
            processor.setEntries(entries);
            processor.setHomeMoves(homeMoves);
            processor.setTaxOptimizationStrategy(
                    new CompositeTaxOptimizationStrategy(filingStatus, statesByYear)
            );
            summaries = processor.generateYearlySummaries(rates, personsByName);
        }

        // Track first shortfall year
        Integer firstShortfallYear = null;
        for (YearlySummary summary : summaries) {
            if (summary.deficit() > 0) {
                firstShortfallYear = summary.year();
                break;
            }
        }

        // Build cells for each milestone
        List<StateScenarioCellDTO> cells = new ArrayList<>();
        for (int milestoneYear : milestoneYears) {
            int index = milestoneYear - firstDataYear;
            if (index >= 0 && index < summaries.length) {
                YearlySummary summary = summaries[index];
                YearlySummary baseline = baselineSummaries[index];

                // Calculate cumulative taxes (federal + state)
                double cumulativeTaxes = 0;
                double cumulativeStateTaxes = 0;
                double baselineCumulativeStateTaxes = 0;
                for (int i = 0; i <= index; i++) {
                    cumulativeTaxes += summaries[i].totalTaxes();
                    cumulativeStateTaxes += summaries[i].stateTaxes();
                    baselineCumulativeStateTaxes += baselineSummaries[i].stateTaxes();
                }

                // State tax savings = baseline state taxes - this scenario's state taxes
                double stateTaxSavings = baselineCumulativeStateTaxes - cumulativeStateTaxes;

                // Get active state for this year
                State state = StateTaxCalculatorFactory.getStateForYear(milestoneYear, statesByYear);
                String activeState = state.getDisplayName();

                boolean hasShortfall = firstShortfallYear != null && firstShortfallYear <= milestoneYear;

                cells.add(new StateScenarioCellDTO(
                        milestoneYear,
                        summary.netWorth(),
                        summary.netWorth() - baseline.netWorth(),
                        cumulativeTaxes,
                        cumulativeStateTaxes,
                        stateTaxSavings,
                        activeState,
                        hasShortfall,
                        hasShortfall ? firstShortfallYear : null
                ));
            }
        }

        // Generate scenario description from states
        String description = generateStateScenarioDescription(statesByYear);

        StateScenarioRowDTO row = new StateScenarioRowDTO(scenarioName, description, cells);
        List<String> moveNotes = new ArrayList<>();
        for (YearlySummary y : summaries) {
            for (String n : y.notes()) if (n.startsWith("Home sold")) moveNotes.add(y.year() + ": " + n);
        }
        row.setHomeMoveNotes(moveNotes);
        return row;
    }

    private String generateStateScenarioDescription(List<StateByYear> statesByYear) {
        if (statesByYear == null || statesByYear.isEmpty()) {
            return "NJ (default)";
        }

        return statesByYear.stream()
                .map(sby -> sby.state().name() + " " + sby.startYear() + "-" + sby.endYear())
                .collect(Collectors.joining(", "));
    }
}
