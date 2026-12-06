package rg.financialplanning.web.service;

import rg.financialplanning.calculator.PiaCalculator;
import rg.financialplanning.model.Person;
import rg.financialplanning.web.dto.FinancialEntryDTO;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;

import java.util.Map;
import java.util.TreeMap;

/**
 * Turns a person's SSA earnings record into the benefit at full retirement age
 * the projection uses. The record supplies the years already worked; the
 * plan's INCOME rows for that person supply the years still to come, each
 * capped at the latest taxable maximum and taken in today's dollars. Without
 * a record the statement figure typed on the Persons tab stands.
 */
public final class SocialSecurityRecords {

    private SocialSecurityRecords() {
    }

    /** Wages the plan expects for the person, by year, summed over their INCOME rows. */
    public static Map<Integer, Double> plannedEarnings(PersonDTO person, FinancialPlanDTO plan) {
        Map<Integer, Double> out = new TreeMap<>();
        if (plan == null || plan.getEntries() == null) return out;
        for (FinancialEntryDTO e : plan.getEntries()) {
            if (!"INCOME".equals(e.getItemType()) || !person.getName().equals(e.getPersonName())) continue;
            if (e.getValue() <= 0) continue;
            for (int y = e.getStartYear(); y <= e.getEndYear(); y++) out.merge(y, (double) e.getValue(), Double::sum);
        }
        return out;
    }

    /** The computation from the record and the planned wages, or null without a record. */
    public static PiaCalculator.Result compute(PersonDTO person, FinancialPlanDTO plan) {
        if (!person.hasEarningsRecord()) return null;
        return PiaCalculator.compute(person.getYearOfBirth(), person.earningsByYear(), plannedEarnings(person, plan));
    }

    /** The computation from the record alone, as if no more wages were earned. */
    public static PiaCalculator.Result computeRecordOnly(PersonDTO person) {
        if (!person.hasEarningsRecord()) return null;
        return PiaCalculator.compute(person.getYearOfBirth(), person.earningsByYear(), Map.of());
    }

    /** The benefit at full retirement age the projection uses, per month. */
    public static double fraMonthly(PersonDTO person, FinancialPlanDTO plan) {
        PiaCalculator.Result r = compute(person, plan);
        return r == null ? person.getSocialSecurityFraMonthly() : r.pia();
    }

    public static Person toPerson(PersonDTO person, FinancialPlanDTO plan) {
        return person.toPerson(fraMonthly(person, plan));
    }
}
