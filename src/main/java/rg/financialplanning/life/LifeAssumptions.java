package rg.financialplanning.life;

import rg.financialplanning.export.PlanCharts;
import rg.financialplanning.model.YearlySummary;

import java.util.ArrayList;
import java.util.List;

/**
 * The assumptions behind the estate figure, written out for the report and
 * the Life Insurance tab so a reader can see what each year's figure rests on.
 */
public final class LifeAssumptions {

    private LifeAssumptions() {}

    /** The rule and its boundaries, then one line per policy. Empty when the plan has no policies. */
    public static List<String> lines(List<LifePolicy> policies, YearlySummary[] summaries) {
        List<String> out = new ArrayList<>();
        if (policies == null || policies.isEmpty()) return out;
        List<String> rules = rules();
        out.addAll(rules.subList(0, 2));
        for (LifePolicy p : policies) out.add(describe(p, summaries));
        out.add(rules.get(2));
        return out;
    }

    /** The rule, what it leaves to the heirs' taxes, and what is not modelled: the prose around the policy table. */
    public static List<String> rules() {
        return List.of(
                "The estate for a year is what the heirs would inherit if both insured people died at the end of that year: "
                        + "the household's net worth, less the cash value of the policies on their lives (a death claim pays the "
                        + "benefit in place of the cash value), plus every death benefit those policies pay. Policies on anyone "
                        + "else's life keep their cash value and pay nothing.",
                "A death benefit is received free of income tax, so the full amount joins the estate. Taxes on the estate "
                        + "itself are not applied: the federal estate tax above its exemption, any state estate or inheritance tax, "
                        + "and the income tax heirs owe as they draw down inherited retirement accounts, which the law requires "
                        + "within ten years for most heirs. Taxable holdings pass with their cost basis stepped up, so no capital "
                        + "gains tax is counted on them either way.",
                "Not modelled: the figure is a balance sheet on the day after, with every year's balances taken from the "
                        + "projection as if both people had lived to that year. It leaves out final expenses and the cost of settling "
                        + "the estate, the sale of the home, and what a first death earlier would have changed in the years between.");
    }

    /** One row of the report's policy table. */
    public record Row(String policy, String insured, String kind, String cover, String years, String basis) {}

    public static List<Row> rows(List<LifePolicy> policies, YearlySummary[] summaries) {
        List<Row> out = new ArrayList<>();
        if (policies == null) return out;
        for (LifePolicy p : policies) out.add(row(p, summaries));
        return out;
    }

    static Row row(LifePolicy p, YearlySummary[] summaries) {
        switch (p.kind()) {
            case WHOLE -> {
                LifeForecast f = p.activeForecast();
                if (f == null) {
                    return new Row(p.name(), p.personName(), "Whole life", PlanCharts.money(p.faceAmount()), "-",
                            "No illustration loaded; no cash value counted");
                }
                String basis = "Forecast \"" + f.name() + "\"";
                if (f.note() != null && !f.note().isBlank()) basis += " (" + f.note().trim() + ")";
                basis += String.format("; cash value %s in %d; held at its last row after %d",
                        PlanCharts.money(f.cashValue(f.firstYear())), f.firstYear(), f.lastYear());
                return new Row(p.name(), p.personName(), "Whole life",
                        PlanCharts.money(f.deathBenefit(f.firstYear())) + " in " + f.firstYear(),
                        f.firstYear() + " to " + f.lastYear(), basis);
            }
            case TERM -> {
                String years = p.endYear() > 0 ? (p.startYear() > 0 ? p.startYear() + " to " + p.endYear() : "through " + p.endYear())
                        : (p.startYear() > 0 ? "from " + p.startYear() : "no end year");
                return new Row(p.name(), p.personName(), "Term", PlanCharts.money(p.faceAmount()), years, "No cash value");
            }
            default -> {
                int[] span = wageYears(p, summaries);
                return new Row(p.name(), p.personName(), "Group", PlanCharts.money(p.faceAmount()),
                        span[0] == 0 ? "no year with wages" : span[0] + " to " + span[1],
                        "In force in any year with wages; no cash value");
            }
        }
    }

    /** The first and last projection years in which the person has wages and the group cover pays, or zeros. */
    private static int[] wageYears(LifePolicy p, YearlySummary[] summaries) {
        int first = 0, last = 0;
        if (summaries != null) {
            for (YearlySummary y : summaries) {
                if (y.deathBenefit(p.personName()) <= 0) continue;
                var ind = y.getIndividualSummary(p.personName());
                if (ind == null || ind.income() <= 0) continue;
                if (first == 0) first = y.year();
                last = y.year();
            }
        }
        return new int[] {first, last};
    }

    static String describe(LifePolicy p, YearlySummary[] summaries) {
        String who = p.personName() + "'s life";
        switch (p.kind()) {
            case WHOLE -> {
                LifeForecast f = p.activeForecast();
                if (f == null) {
                    return String.format("%s, whole life on %s: no illustration loaded; death benefit %s, no cash value counted.",
                            p.name(), who, PlanCharts.money(p.faceAmount()));
                }
                StringBuilder sb = new StringBuilder(String.format("%s, whole life on %s: cash value and death benefit by year from "
                        + "the forecast \"%s\"", p.name(), who, f.name()));
                if (f.note() != null && !f.note().isBlank()) sb.append(" (").append(f.note().trim()).append(')');
                sb.append(String.format(", %d to %d, held at its last row after; %s cash value and %s death benefit in %d.",
                        f.firstYear(), f.lastYear(), PlanCharts.money(f.cashValue(f.firstYear())),
                        PlanCharts.money(f.deathBenefit(f.firstYear())), f.firstYear()));
                return sb.toString();
            }
            case TERM -> {
                String span = p.endYear() > 0 ? "through " + p.endYear() : "with no end year";
                if (p.startYear() > 0) span = "from " + p.startYear() + " " + span;
                return String.format("%s, term on %s: %s death benefit %s, no cash value.", p.name(), who,
                        PlanCharts.money(p.faceAmount()), span);
            }
            default -> {
                int[] span = wageYears(p, summaries);
                int first = span[0], last = span[1];
                String years = first == 0 ? "no year of this projection has wages" : "in this projection " + first + " to " + last;
                return String.format("%s, group cover on %s: %s in force in any year with wages (%s), no cash value.",
                        p.name(), who, PlanCharts.money(p.faceAmount()), years);
            }
        }
    }
}
