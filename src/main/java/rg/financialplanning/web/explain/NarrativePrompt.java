package rg.financialplanning.web.explain;

import rg.financialplanning.export.PlanFacts;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.PersonDTO;

import java.util.List;

/**
 * The prompt that writes the PDF's narrative pages: executive summary, chart
 * notes and table guide, as one JSON object. The model gets the facts the
 * planner computed, the event trace and the yearly series, and is told not to
 * calculate. People are "the older spouse" and "the younger spouse".
 */
public final class NarrativePrompt {

    private NarrativePrompt() {}

    static String estateTable(YearlySummary[] summaries) {
        StringBuilder sb = new StringBuilder("Year,Net worth,Death benefits in force,Estate if both die\n");
        for (YearlySummary y : summaries) {
            sb.append(y.year()).append(',').append(Math.round(y.netWorth() / 1000)).append(',')
              .append(Math.round(y.totalDeathBenefit() / 1000)).append(',').append(Math.round(y.estateNetWorth() / 1000)).append('\n');
        }
        return sb.toString();
    }

    public static String build(FinancialPlanDTO plan, YearlySummary[] summaries, PlanFacts facts,
                               ExplainPrompt.Labels labels, String scenario) {
        int firstYear = summaries[0].year();
        int lastYear = summaries[summaries.length - 1].year();
        String basis = facts.todaysDollars() ? firstYear + " dollars (later years brought back at the plan\u2019s expense inflation rate)"
                : "nominal dollars";
        List<String> who = labels.labels();
        String people = who.isEmpty() ? "\"the household\"" : "\"the " + String.join("\" and \"the ", who) + "\" (or \"the household\")";

        StringBuilder sb = new StringBuilder();
        sb.append("You are writing the narrative pages of a household\u2019s long-range financial projection report. ")
          .append("The projection was produced by a deterministic planning model whose rules are given below. ")
          .append("Write as a fee-only financial planner addressing the household: plain, precise, measured. ")
          .append("No hype, no product or investment recommendations, no disclaimers beyond at most one sentence.\n\n");

        sb.append("PEOPLE\n")
          .append("Refer to the people only as ").append(people)
          .append(". Never use a name, even if one appears in the data.\n\n");

        sb.append("NUMBERS\n")
          .append("- Use only figures that appear in the FACTS, EVENTS or SERIES blocks. Do not calculate, extrapolate or estimate ")
          .append("anything. If a figure you want is not provided, write around it.\n")
          .append("- Write money as $1.2M, $450k or $8,400. Years as four digits. Ages as \"at 67\".\n")
          .append("- All amounts are in ").append(basis).append(". Say so once, in the first paragraph, and not again.\n\n");

        sb.append("HOW THE MODEL WORKS\n").append(ExplainPrompt.RULEBOOK.trim()).append("\n\n");

        sb.append("HOUSEHOLD\n");
        sb.append("Horizon: ").append(firstYear).append(" to ").append(lastYear).append(".\n");
        List<PersonDTO> persons = plan.getPersons() == null ? List.of() : plan.getPersons();
        for (PersonDTO p : persons) {
            String label = labels.label(p.getName());
            if (label == null) continue;
            sb.append("The ").append(label).append(": born ").append(p.getYearOfBirth()).append(", claims Social Security at ")
              .append(p.getSocialSecurityClaimAge() > 0 ? "age " + p.getSocialSecurityClaimAge() : "full retirement age")
              .append(p.hasOwnBenefit() ? "" : " (no benefit record of their own)").append(".\n");
        }
        sb.append(persons.size() >= 2 ? "Married, one joint tax return." : "Single filer.").append('\n');
        String states = ExplainPrompt.stateSpans(plan.getStatesByYear());
        if (!states.isEmpty()) sb.append("State of residence: ").append(states).append(".\n");
        if (scenario != null && !scenario.isBlank()) sb.append("Scenario: ").append(labels.toPrompt(scenario.trim())).append('\n');
        String rates = ExplainPrompt.rateLine(plan.getRates());
        if (!rates.isEmpty()) sb.append("Assumptions, each year: ").append(rates).append(".\n");
        sb.append('\n');

        sb.append("FACTS (computed by the model; authoritative)\n");
        for (String line : facts.lines()) sb.append(labels.toPrompt(line)).append('\n');
        sb.append('\n');

        sb.append("EVENTS (what the model did, year by year)\n");
        for (String line : ExplainEvents.lines(summaries, plan)) sb.append(labels.toPrompt(line)).append('\n');
        sb.append('\n');

        sb.append("SERIES (thousands of dollars, nominal; balances at the end of each year, flows during the year)\n")
          .append(ExplainPrompt.table(summaries)).append('\n');
        if (facts.hasEstate()) {
            sb.append("ESTATE SERIES (thousands of dollars, nominal; what the heirs would inherit if both people died that year)\n");
            sb.append(estateTable(summaries)).append('\n');
        }

        sb.append("WRITE\n")
          .append("Reply with one JSON object and nothing else: no code fence, no commentary before or after.\n")
          .append("{\n")
          .append("  \"headline\": one sentence, at most 25 words, stating where the plan lands and the single thing that most shapes it,\n")
          .append("  \"summary\": an array of 4 paragraphs, at most 220 words in total:\n")
          .append("     1. where the household stands at the start and where the plan ends;\n")
          .append("     2. the arc: the working years, the transition into retirement, the late years, naming the two or three pivotal years and what turns in each;\n")
          .append("     3. what the numbers show about risk: shortfalls, thin balances, tax spikes, the Medicare income tiers, dependence on the growth rates;\n")
          .append("     4. the decisions ahead as exactly three questions the household can take up, not instructions; each question names a figure or year already given in paragraphs 1 to 3 and asks what to do about it (for example: with withdrawals starting in a given year, how much should sit in cash by then?),\n")
          .append("  \"assetsChart\": at most 90 words on the stacked assets chart: its shape over the horizon, which bands grow and which shrink and why in the model\u2019s terms, the peak, and the marked events,\n")
          .append("  \"cashFlowChart\": at most 90 words on the cash-flow chart: when spending first exceeds wages and Social Security, what fills the gap, where the tax bars rise and why, and the last years,\n");
        if (facts.hasEstate()) {
            sb.append("  \"estateChart\": at most 90 words on the estate chart, which covers only the first thirty years: the household net worth line against the estate the heirs would inherit if both people died in the year (net worth less the cash value of the policies on their lives, plus every death benefit); how far the estate sits above net worth at the start, when term and group cover end and the gap steps down, and how small the difference is by the end of the window,\n");
        }
        sb
          .append("  \"tables\": at most 60 words telling the reader how to read the tables and what to look for first. The summary table shows net worth, each kind of asset and the mortgage at five-year intervals; the yearly tables that follow show every year\u2019s cash inflows, outflows, assets and liabilities, split by person, ten years to a page\n")
          .append("}\n\n");

        sb.append("STYLE\n")
          .append("- Short sentences. Present tense for the plan.\n")
          .append("- No markdown, no bullet characters, no headings inside the strings.\n")
          .append("- Do not repeat the same figure in two places.\n")
          .append("- Do not use: robust, leverage, journey, navigate, comfortable, healthy, on track.\n")
          .append("- Do not address the reader as \"you\" more than twice in the whole response.\n")
          .append("- No mention of this material, of a model answering, or of being an AI.\n");
        return sb.toString();
    }
}
