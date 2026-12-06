package rg.financialplanning.web.service;

import org.springframework.stereotype.Service;
import rg.financialplanning.calculator.PiaCalculator;
import rg.financialplanning.calculator.SocialSecurityCalculator;
import rg.financialplanning.calculator.SsaWageData;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;
import rg.financialplanning.web.dto.SocialSecurityReportDTO;
import rg.financialplanning.web.dto.SocialSecurityReportDTO.ClaimScenario;
import rg.financialplanning.web.dto.SocialSecurityReportDTO.Computation;
import rg.financialplanning.web.dto.SocialSecurityReportDTO.PersonBenefit;
import rg.financialplanning.web.dto.SocialSecurityReportDTO.YearRow;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Explains each person's benefit and compares claiming ages by running the
 * whole projection once per combination (9 for one person, 81 for two), so
 * taxes, withdrawals and growth are all counted, not just the checks.
 */
@Service
public class SocialSecurityService {

    /** Claiming ages are compared for this many persons; others keep theirs. */
    static final int MAX_GRID_PERSONS = 2;

    private final FinancialPlanService planService;

    public SocialSecurityService(FinancialPlanService planService) {
        this.planService = planService;
    }

    public SocialSecurityReportDTO report(FinancialPlanDTO plan) {
        List<PersonDTO> persons = plan.getPersons() == null ? List.of() : plan.getPersons();
        List<PersonBenefit> benefits = new ArrayList<>();
        for (PersonDTO p : persons) benefits.add(benefit(p, plan));

        double deflate = plan.getRates() == null ? 0.0 : plan.getRates().getOrDefault("EXPENSE", 0.0);
        List<ClaimScenario> scenarios = new ArrayList<>();
        int endYear = 0;
        int n = Math.min(persons.size(), MAX_GRID_PERSONS);
        if (n > 0) {
            List<Integer> current = new ArrayList<>();
            for (int i = 0; i < n; i++) current.add(benefits.get(i).claimAge());
            int ages = SocialSecurityCalculator.LATEST_CLAIM_AGE - SocialSecurityCalculator.EARLIEST_CLAIM_AGE + 1;
            int combos = (int) Math.pow(ages, n);
            for (int c = 0; c < combos; c++) {
                List<Integer> claim = new ArrayList<>();
                int rest = c;
                for (int i = 0; i < n; i++) {
                    claim.add(SocialSecurityCalculator.EARLIEST_CLAIM_AGE + rest % ages);
                    rest /= ages;
                }
                YearlySummary[] years = planService.project(withClaimAges(plan, claim));
                if (years.length == 0) continue;
                int first = years[0].year();
                endYear = years[years.length - 1].year();
                double life = 0, lifeToday = 0;
                for (YearlySummary y : years) {
                    life += y.totalSocialSecurity();
                    lifeToday += y.totalSocialSecurity() / Math.pow(1 + deflate / 100.0, y.year() - first);
                }
                double end = years[years.length - 1].netWorth();
                scenarios.add(new ClaimScenario(claim, life, lifeToday, end,
                        end / Math.pow(1 + deflate / 100.0, endYear - first), claim.equals(current)));
            }
        }
        return new SocialSecurityReportDTO(SsaWageData.LATEST_AWI_YEAR, SsaWageData.LATEST_BASE, benefits, scenarios,
                endYear, deflate);
    }

    static PersonBenefit benefit(PersonDTO p, FinancialPlanDTO plan) {
        int yob = p.getYearOfBirth();
        int fraMonths = SocialSecurityCalculator.fullRetirementAgeMonths(yob);
        int claimAge = p.getSocialSecurityClaimAge() != 0 ? p.getSocialSecurityClaimAge() : (int) Math.round(fraMonths / 12.0);
        PiaCalculator.Result r = SocialSecurityRecords.compute(p, plan);
        PiaCalculator.Result recordOnly = SocialSecurityRecords.computeRecordOnly(p);
        double fra = r == null ? p.getSocialSecurityFraMonthly() : r.pia();
        List<Double> byAge = new ArrayList<>();
        for (int a = SocialSecurityCalculator.EARLIEST_CLAIM_AGE; a <= SocialSecurityCalculator.LATEST_CLAIM_AGE; a++) {
            byAge.add(fra * SocialSecurityCalculator.ownBenefitFactor(yob, a));
        }
        return new PersonBenefit(p.getName(), yob, fraMonths, claimAge, p.getSocialSecurityFraMonthly(), fra, r != null,
                r == null ? null : computation(r, p.earningsByYear()), recordOnly == null ? null : recordOnly.pia(), byAge);
    }

    private static Computation computation(PiaCalculator.Result r, Map<Integer, Double> record) {
        List<YearRow> rows = r.years().stream()
                .map(y -> new YearRow(y.year(), y.earnings(), y.source().name(), y.indexFactor(), y.indexed(), y.counted()))
                .toList();
        int recFirst = record.keySet().stream().mapToInt(Integer::intValue).min().orElse(0);
        int recLast = record.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        int planFirst = r.years().stream().filter(y -> y.source() == PiaCalculator.Source.PLAN).mapToInt(PiaCalculator.Year::year).min().orElse(0);
        int planLast = r.years().stream().filter(y -> y.source() == PiaCalculator.Source.PLAN).mapToInt(PiaCalculator.Year::year).max().orElse(0);
        return new Computation(r.indexYear(), SsaWageData.awi(r.indexYear()), recFirst, recLast, planFirst, planLast, rows,
                r.countedYears(), r.indexedTotal(), r.aime(), r.bendPoint1(), r.bendPoint2(), r.tier1(), r.tier2(), r.tier3(),
                r.pia(), r.todaysWageLevel());
    }

    /** A copy of the plan with the first persons' claiming ages replaced. */
    static FinancialPlanDTO withClaimAges(FinancialPlanDTO plan, List<Integer> ages) {
        List<PersonDTO> persons = new ArrayList<>();
        for (int i = 0; i < plan.getPersons().size(); i++) {
            PersonDTO src = plan.getPersons().get(i);
            PersonDTO p = new PersonDTO(src.getName(), src.getYearOfBirth(), src.isSelfEmployed());
            p.setSocialSecurityFraMonthly(src.getSocialSecurityFraMonthly());
            p.setSocialSecurityClaimAge(i < ages.size() ? ages.get(i) : src.getSocialSecurityClaimAge());
            p.setPreMedicarePremiumMonthly(src.getPreMedicarePremiumMonthly());
            p.setMedicarePlanPremiumMonthly(src.getMedicarePlanPremiumMonthly());
            p.setEarnings(src.getEarnings());
            persons.add(p);
        }
        return new FinancialPlanDTO(persons, plan.getEntries(), plan.getRates(), plan.getStatesByYear());
    }
}
