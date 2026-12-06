package rg.financialplanning.web.service;

import org.junit.Test;
import rg.financialplanning.calculator.SsaWageData;
import rg.financialplanning.web.dto.EarningsYearDTO;
import rg.financialplanning.web.dto.FinancialEntryDTO;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;
import rg.financialplanning.web.dto.SocialSecurityReportDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class SocialSecurityServiceTest {

    private static FinancialPlanDTO plan() {
        PersonDTO a = new PersonDTO("A", 1980);
        List<EarningsYearDTO> rec = new ArrayList<>();
        for (int y = 2001; y <= 2025; y++) rec.add(new EarningsYearDTO(y, 60_000));
        a.setEarnings(rec);
        a.setSocialSecurityFraMonthly(1); // ignored once there is a record
        PersonDTO b = new PersonDTO("B", 1982);
        b.setSocialSecurityFraMonthly(1500);
        FinancialPlanDTO plan = new FinancialPlanDTO();
        plan.getPersons().add(a);
        plan.getPersons().add(b);
        plan.getEntries().add(new FinancialEntryDTO("A", "INCOME", "Salary", 300_000, 2026, 2030));
        plan.getEntries().add(new FinancialEntryDTO("B", "INCOME", "Salary", 80_000, 2026, 2040));
        plan.getEntries().add(new FinancialEntryDTO("A", "CASH", "Bank", 2_000_000, 2026, 2026));
        plan.getEntries().add(new FinancialEntryDTO("A", "EXPENSE", "Living", 60_000, 2026, 2075));
        plan.setRates(new java.util.HashMap<>(Map.of("EXPENSE", 3.0, "SOCIAL_SECURITY_BENEFITS", 2.0)));
        return plan;
    }

    @Test
    public void plannedWagesComeFromThePersonsIncomeRows() {
        FinancialPlanDTO plan = plan();
        Map<Integer, Double> planned = SocialSecurityRecords.plannedEarnings(plan.getPersons().get(0), plan);
        assertEquals(5, planned.size());
        assertEquals(300_000.0, planned.get(2026), 0.0);
    }

    @Test
    public void recordReplacesTheStatementFigure() {
        FinancialPlanDTO plan = plan();
        double withPlan = SocialSecurityRecords.fraMonthly(plan.getPersons().get(0), plan);
        double recordOnly = SocialSecurityRecords.computeRecordOnly(plan.getPersons().get(0)).pia();
        assertTrue(withPlan > recordOnly); // five capped years replace zeros
        assertEquals(withPlan, SocialSecurityRecords.toPerson(plan.getPersons().get(0), plan).socialSecurityFraMonthly(), 0.0);
        assertEquals(1500, SocialSecurityRecords.fraMonthly(plan.getPersons().get(1), plan), 0.0);
    }

    @Test
    public void gridRunsEveryPairOfClaimingAges() {
        SocialSecurityService svc = new SocialSecurityService(new FinancialPlanService());
        SocialSecurityReportDTO r = svc.report(plan());
        assertEquals(81, r.scenarios().size());
        assertEquals(1, r.scenarios().stream().filter(SocialSecurityReportDTO.ClaimScenario::current).count());
        assertEquals(List.of(67, 67), r.scenarios().stream().filter(SocialSecurityReportDTO.ClaimScenario::current)
                .findFirst().orElseThrow().claimAges());
        assertEquals(SsaWageData.LATEST_AWI_YEAR, r.latestAwiYear());

        SocialSecurityReportDTO.PersonBenefit a = r.persons().get(0);
        assertTrue(a.fromRecord());
        assertEquals(30, a.computation().years().size());
        assertEquals(2026, a.computation().plannedFirstYear());
        assertEquals(2030, a.computation().plannedLastYear());
        assertEquals(9, a.monthlyByClaimAge().size());
        assertEquals(a.fraMonthly() * 0.70, a.monthlyByClaimAge().get(0), 1e-6); // 62 with FRA 67: 30% less
        assertEquals(a.fraMonthly() * 1.24, a.monthlyByClaimAge().get(8), 1e-6);

        // Claiming later pays more per check, so 70/70 pays the most if both live to the end.
        double at62 = scenario(r, 62, 62).lifetimeBenefits();
        double at70 = scenario(r, 70, 70).lifetimeBenefits();
        assertTrue(at70 > at62);
    }

    private static SocialSecurityReportDTO.ClaimScenario scenario(SocialSecurityReportDTO r, int a, int b) {
        return r.scenarios().stream().filter(s -> s.claimAges().equals(List.of(a, b))).findFirst().orElseThrow();
    }
}
