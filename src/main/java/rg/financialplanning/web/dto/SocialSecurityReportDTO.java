package rg.financialplanning.web.dto;

import java.util.List;

/**
 * Social Security for the plan: how each person's benefit is worked out, and
 * the projection run once for every combination of claiming ages.
 */
public record SocialSecurityReportDTO(
        int latestAwiYear,
        double latestTaxableMax,
        List<PersonBenefit> persons,
        List<ClaimScenario> scenarios,
        int endYear,
        double deflateRatePct) {

    public record PersonBenefit(
            String name,
            int yearOfBirth,
            int fullRetirementAgeMonths,
            int claimAge,
            /** The figure typed on the Persons tab, 0 if none. */
            double statementMonthly,
            /** The benefit the projection uses: computed from the record when there is one. */
            double fraMonthly,
            boolean fromRecord,
            Computation computation,
            /** The same computation with no wages after the record. */
            Double recordOnlyPia,
            /** Monthly own benefit at each claiming age 62..70, today's dollars. */
            List<Double> monthlyByClaimAge) {
    }

    public record Computation(
            int indexYear,
            double indexAwi,
            int recordFirstYear,
            int recordLastYear,
            int plannedFirstYear,
            int plannedLastYear,
            List<YearRow> years,
            int countedYears,
            double indexedTotal,
            int aime,
            int bendPoint1,
            int bendPoint2,
            double tier1,
            double tier2,
            double tier3,
            double pia,
            boolean todaysWageLevel) {
    }

    public record YearRow(int year, double earnings, String source, double indexFactor, double indexed, boolean counted) {
    }

    /** One run of the projection with these claiming ages, in the order of {@link #persons}. */
    public record ClaimScenario(
            List<Integer> claimAges,
            /** Benefits paid over the whole projection, nominal. */
            double lifetimeBenefits,
            double lifetimeBenefitsToday,
            double endNetWorth,
            double endNetWorthToday,
            boolean current) {
    }
}
