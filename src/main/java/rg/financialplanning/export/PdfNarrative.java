package rg.financialplanning.export;

import java.util.ArrayList;
import java.util.List;

/**
 * The written pages of the report: the executive summary, a note under each
 * chart and a guide to the tables. The prose comes from the model; the key
 * figures always come from {@link PlanFacts}, so the summary page cannot
 * print a number the planner did not compute.
 */
public record PdfNarrative(String headline, List<String> summary, List<KeyFigure> keyFigures,
                           String assetsChart, String cashFlowChart, String estateChart, String tables, String source,
                           String note) {

    public static final String SOURCE_MODEL = "model";
    public static final String SOURCE_PLANNER = "planner";

    public record KeyFigure(String label, String value, String note) {}

    public PdfNarrative {
        summary = summary == null ? List.of() : List.copyOf(summary);
        keyFigures = keyFigures == null ? List.of() : List.copyOf(keyFigures);
    }

    public boolean fromModel() {
        return SOURCE_MODEL.equals(source);
    }

    /** The planner's own words from its figures, used when no model text is available. */
    public static PdfNarrative fallback(PlanFacts f, String reason) {
        List<String> paras = new ArrayList<>();
        String basis = f.todaysDollars() ? f.firstYear() + " dollars" : "nominal dollars";
        paras.add(String.format("This report projects the household's finances from %d to %d, in %s. Net worth is %s at the "
                        + "start and %s at the end, with a peak of %s in %d.",
                f.firstYear(), f.lastYear(), basis, PlanCharts.money(f.startNetWorth()), PlanCharts.money(f.endNetWorth()),
                PlanCharts.money(f.peakNetWorth()), f.peakYear()));
        StringBuilder arc = new StringBuilder();
        if (f.lastWageYear() > 0) arc.append(String.format("Wages end after %d. ", f.lastWageYear()));
        if (f.firstGapYear() > 0) {
            arc.append(String.format("From %d the year's spending, taxes, premiums and mortgage payments exceed wages and "
                    + "Social Security, and withdrawals from the accounts cover the difference. ", f.firstGapYear()));
        }
        if (f.mortgagePayoffYear() > 0) arc.append(String.format("The mortgage is paid off in %d. ", f.mortgagePayoffYear()));
        if (f.conversionYears() > 0) {
            arc.append(String.format("Roth conversions run in %d year%s, the first in %d; Roth holds %.0f%% of the invested "
                            + "assets at the end against %.0f%% at the start. ", f.conversionYears(),
                    f.conversionYears() == 1 ? "" : "s", f.firstConversionYear(), f.rothShareEnd() * 100, f.rothShareStart() * 100));
        }
        if (arc.length() > 0) paras.add(arc.toString().trim());
        StringBuilder risk = new StringBuilder();
        risk.append(String.format("Taxes over the whole horizon come to %s, with the largest single year %s in %d. ",
                PlanCharts.money(f.lifetimeTaxes()), PlanCharts.money(f.maxTaxes()), f.maxTaxYear()));
        if (!f.shortfallYears().isEmpty()) {
            risk.append(String.format("The plan cannot be covered in %d year%s (the first is %d), %s in all. ",
                    f.shortfallYears().size(), f.shortfallYears().size() == 1 ? "" : "s", f.shortfallYears().get(0),
                    PlanCharts.money(f.totalShortfall())));
        } else {
            risk.append(String.format("Every year is covered; the invested balance is lowest in %d at %s. ",
                    f.lowestLiquidYear(), PlanCharts.money(f.lowestLiquid())));
        }
        if (f.firstIrmaaYear() > 0) risk.append(String.format("Medicare IRMAA surcharges first apply in %d. ", f.firstIrmaaYear()));
        paras.add(risk.toString().trim());
        return new PdfNarrative(
                String.format("Net worth of %s in %d, %s in %d.", PlanCharts.money(f.startNetWorth()), f.firstYear(),
                        PlanCharts.money(f.endNetWorth()), f.lastYear()),
                paras, f.keyFigures(), null, null, null, null, SOURCE_PLANNER, reason);
    }
}
