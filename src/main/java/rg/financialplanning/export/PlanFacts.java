package rg.financialplanning.export;

import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The figures the narrative is allowed to quote, computed once from the
 * finished projection. Money is in the report's dollar basis: nominal, or
 * first-year dollars deflated at the expense rate when the charts are.
 * People appear by name here; the prompt swaps the names for labels.
 */
public final class PlanFacts {

    private static final int MEDICARE_AGE = 65;

    private final int firstYear;
    private final int lastYear;
    private final boolean todaysDollars;
    private final double startNetWorth;
    private final double endNetWorth;
    private final double peakNetWorth;
    private final int peakYear;
    private final int lastWageYear;
    private final int firstGapYear;
    private final int mortgagePayoffYear;
    private final double lifetimeTaxes;
    private final double maxTaxes;
    private final int maxTaxYear;
    private final int conversionYears;
    private final int firstConversionYear;
    private final int lastConversionYear;
    private final double rothShareStart;
    private final double rothShareEnd;
    private final double lowestLiquid;
    private final int lowestLiquidYear;
    private final List<Integer> shortfallYears;
    private final double totalShortfall;
    private final int firstIrmaaYear;
    private final double endMortgage;
    private final Map<String, Double> endAssets = new LinkedHashMap<>();
    private final List<String> personLines = new ArrayList<>();
    private final List<String> estateLines = new ArrayList<>();
    /** What the policies add to the estate (estate less net worth) at the start and at the end of the estate window. */
    private double estateGapStart;
    private double estateGapEnd;
    private int estateWindowEnd;

    public static PlanFacts of(YearlySummary[] s, double deflateRatePct) {
        return new PlanFacts(s, deflateRatePct);
    }

    private PlanFacts(YearlySummary[] s, double deflateRatePct) {
        firstYear = s[0].year();
        lastYear = s[s.length - 1].year();
        todaysDollars = deflateRatePct > 0;
        double peak = Double.NEGATIVE_INFINITY;
        int peakY = firstYear;
        int lastWage = 0, firstGap = 0, payoff = 0, maxTaxY = firstYear, firstConv = 0, lastConv = 0, convYears = 0;
        int lowY = firstYear, irmaa = 0;
        double taxes = 0, maxTax = Double.NEGATIVE_INFINITY, low = Double.POSITIVE_INFINITY, shortfall = 0;
        List<Integer> shortYears = new ArrayList<>();
        for (int i = 0; i < s.length; i++) {
            YearlySummary y = s[i];
            double d = PlanCharts.deflator(deflateRatePct, firstYear, y.year());
            double nw = y.netWorth() / d;
            if (nw > peak) { peak = nw; peakY = y.year(); }
            if (y.totalIncome() > 0) lastWage = y.year();
            double in = y.totalIncome() + y.totalSocialSecurity();
            double out = y.totalExpenses() + y.totalTaxes() + y.healthPremiums() + y.mortgagePayment();
            if (firstGap == 0 && out > in) firstGap = y.year();
            if (i > 0 && s[i - 1].mortgageBalance() > 0 && y.mortgageBalance() == 0) payoff = y.year();
            double t = y.totalTaxes() / d;
            taxes += t;
            if (t > maxTax) { maxTax = t; maxTaxY = y.year(); }
            if (hasConversion(y)) {
                convYears++;
                if (firstConv == 0) firstConv = y.year();
                lastConv = y.year();
            }
            double liquid = (y.qualifiedAssets() + y.nonQualifiedAssets() + y.rothAssets() + y.cash()) / d;
            if (liquid < low) { low = liquid; lowY = y.year(); }
            if (y.deficit() > 0) { shortYears.add(y.year()); shortfall += y.deficit() / d; }
            if (irmaa == 0 && y.irmaaSurcharge() > 0) irmaa = y.year();
        }
        YearlySummary first = s[0];
        YearlySummary last = s[s.length - 1];
        double dl = PlanCharts.deflator(deflateRatePct, firstYear, lastYear);
        startNetWorth = first.netWorth();
        endNetWorth = last.netWorth() / dl;
        peakNetWorth = peak;
        peakYear = peakY;
        lastWageYear = lastWage;
        firstGapYear = firstGap;
        mortgagePayoffYear = payoff;
        lifetimeTaxes = taxes;
        maxTaxes = maxTax;
        maxTaxYear = maxTaxY;
        conversionYears = convYears;
        firstConversionYear = firstConv;
        lastConversionYear = lastConv;
        rothShareStart = share(first.rothAssets(), first.qualifiedAssets() + first.nonQualifiedAssets() + first.rothAssets());
        rothShareEnd = share(last.rothAssets(), last.qualifiedAssets() + last.nonQualifiedAssets() + last.rothAssets());
        lowestLiquid = low;
        lowestLiquidYear = lowY;
        shortfallYears = List.copyOf(shortYears);
        totalShortfall = shortfall;
        firstIrmaaYear = irmaa;
        endMortgage = last.mortgageBalance() / dl;
        endAssets.put("retirement accounts", last.qualifiedAssets() / dl);
        endAssets.put("taxable accounts", last.nonQualifiedAssets() / dl);
        endAssets.put("Roth", last.rothAssets() / dl);
        endAssets.put("cash", last.cash() / dl);
        endAssets.put("real estate and life insurance cash value", (last.realEstate() + last.lifeInsuranceCash()) / dl);
        personFacts(s);
        estateFacts(s, deflateRatePct);
    }

    private void personFacts(YearlySummary[] s) {
        Map<String, Integer> ssStart = new LinkedHashMap<>();
        Map<String, Integer> rmdStart = new LinkedHashMap<>();
        Map<String, Integer> lastWage = new LinkedHashMap<>();
        Map<String, Person> people = new LinkedHashMap<>();
        for (YearlySummary y : s) {
            for (IndividualYearlySummary ind : y.individualSummaries().values()) {
                people.putIfAbsent(ind.name(), ind.person());
                if (ind.socialSecurityBenefits() > 0) ssStart.putIfAbsent(ind.name(), y.year());
                if (ind.rmdWithdrawals() > 0) rmdStart.putIfAbsent(ind.name(), y.year());
                if (ind.income() > 0) lastWage.put(ind.name(), y.year());
            }
        }
        for (Map.Entry<String, Person> e : people.entrySet()) {
            String who = e.getKey();
            Person p = e.getValue();
            StringBuilder sb = new StringBuilder(who).append(':');
            if (p != null) sb.append(" age ").append(p.getAgeInYear(firstYear)).append(" in ").append(firstYear)
                    .append(" and ").append(p.getAgeInYear(lastYear)).append(" in ").append(lastYear).append(';');
            Integer lw = lastWage.get(who);
            sb.append(lw == null ? " no wages in the plan;" : " last year with wages " + lw + ";");
            Integer ss = ssStart.get(who);
            if (ss != null) sb.append(" Social Security from ").append(ss).append(p != null ? " at " + p.getAgeInYear(ss) : "").append(';');
            Integer rmd = rmdStart.get(who);
            if (rmd != null) sb.append(" required distributions from ").append(rmd).append(';');
            if (p != null) {
                int m = p.yearOfBirth() + MEDICARE_AGE;
                if (m >= firstYear && m <= lastYear) sb.append(" Medicare from ").append(m).append(';');
            }
            personLines.add(sb.substring(0, sb.length() - 1) + ".");
        }
    }

    private void estateFacts(YearlySummary[] s, double deflateRatePct) {
        if (PlanCharts.insuredNames(s).isEmpty()) return;
        YearlySummary first = s[0];
        int end = Math.min(s.length, PlanCharts.ESTATE_YEARS) - 1;
        YearlySummary last = s[end];
        double dl = PlanCharts.deflator(deflateRatePct, firstYear, last.year());
        estateGapStart = first.estateNetWorth() - first.netWorth();
        estateGapEnd = (last.estateNetWorth() - last.netWorth()) / dl;
        estateWindowEnd = last.year();
        estateLines.add(String.format("Estate if both died that year (net worth less the cash value of the policies on their "
                        + "lives plus every death benefit): %s at the end of %d against net worth of %s; %s in %d against %s. "
                        + "Death benefits in force on both lives together: %s in %d, %s in %d.",
                m(first.estateNetWorth()), firstYear, m(first.netWorth()), m(last.estateNetWorth() / dl), last.year(),
                m(last.netWorth() / dl), m(first.totalDeathBenefit()), firstYear, m(last.totalDeathBenefit() / dl), last.year()));
        for (String n : PlanCharts.insuredNames(s)) {
            int lastCover = 0;
            double peakDb = 0;
            int peakDbYear = firstYear;
            for (YearlySummary y : s) {
                if (y.deathBenefit(n) > 0) lastCover = y.year();
                double db = y.deathBenefit(n) / PlanCharts.deflator(deflateRatePct, firstYear, y.year());
                if (db > peakDb) { peakDb = db; peakDbYear = y.year(); }
            }
            estateLines.add(String.format("%s: death benefit in force %s in %d and %s in %d (largest %s in %d%s).",
                    n, m(first.deathBenefit(n)), firstYear, m(last.deathBenefit(n) / dl), last.year(), m(peakDb), peakDbYear,
                    lastCover > 0 && lastCover < lastYear ? "; no cover after " + lastCover : ""));
        }
    }

    public boolean hasEstate() {
        return !estateLines.isEmpty();
    }

    static boolean hasConversion(YearlySummary y) {
        for (String n : y.notes()) if (n.startsWith("Roth conversion:")) return true;
        return false;
    }

    private static double share(double part, double whole) {
        return whole <= 0 ? 0 : part / whole;
    }

    /** One fact per line, for the prompt. */
    public List<String> lines() {
        List<String> out = new ArrayList<>();
        out.add("Dollar basis: " + (todaysDollars ? firstYear + " dollars" : "nominal dollars") + ".");
        out.add(String.format("Net worth: %s at the start of %d; %s at the end of %d; peak %s in %d.",
                m(startNetWorth), firstYear, m(endNetWorth), lastYear, m(peakNetWorth), peakYear));
        out.add(lastWageYear > 0 ? "Last year with any wages: " + lastWageYear + "." : "No wages in the plan.");
        out.add(firstGapYear > 0
                ? "First year spending, taxes, premiums and mortgage payments exceed wages plus Social Security: " + firstGapYear + "."
                : "Wages plus Social Security cover every year's spending, taxes, premiums and mortgage payments.");
        out.add(mortgagePayoffYear > 0 ? "Mortgage paid off in " + mortgagePayoffYear + "."
                : endMortgage > 0 ? "Mortgage balance at the end: " + m(endMortgage) + "." : "No mortgage.");
        out.add(String.format("Taxes over the horizon: %s; the largest year is %d at %s.", m(lifetimeTaxes), maxTaxYear, m(maxTaxes)));
        out.add(conversionYears > 0
                ? String.format("Roth conversions in %d year%s, %d to %d. Roth share of invested assets: %.0f%% at the start, %.0f%% at the end.",
                        conversionYears, conversionYears == 1 ? "" : "s", firstConversionYear, lastConversionYear, rothShareStart * 100, rothShareEnd * 100)
                : String.format("No Roth conversions. Roth share of invested assets: %.0f%% at the start, %.0f%% at the end.",
                        rothShareStart * 100, rothShareEnd * 100));
        out.add(String.format("Lowest invested balance (taxable, retirement, Roth and cash together): %s in %d.", m(lowestLiquid), lowestLiquidYear));
        out.add(shortfallYears.isEmpty() ? "No year has a shortfall."
                : String.format("Shortfall in %d year%s (%s), %s in all.", shortfallYears.size(), shortfallYears.size() == 1 ? "" : "s",
                        shortfallYears.toString().replaceAll("[\\[\\]]", ""), m(totalShortfall)));
        out.add(firstIrmaaYear > 0 ? "Medicare IRMAA surcharges first apply in " + firstIrmaaYear + "." : "No IRMAA surcharge in any year.");
        StringBuilder end = new StringBuilder("Assets at the end: ");
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Double> e : endAssets.entrySet()) if (e.getValue() > 0) parts.add(m(e.getValue()) + " " + e.getKey());
        out.add(end.append(String.join(", ", parts)).append('.').toString());
        out.addAll(personLines);
        out.addAll(estateLines);
        return out;
    }

    private static final Map<String, String> ASSET_NOUNS = Map.of(
            "retirement accounts", "retirement accounts", "taxable accounts", "taxable accounts", "Roth", "Roth accounts",
            "cash", "cash", "real estate and life insurance cash value", "real estate and insurance cash value");

    /** The one-line reading over the assets chart, from the planner's figures alone. */
    public String assetsInsight() {
        String largest = null;
        double largestValue = 0, total = 0;
        for (Map.Entry<String, Double> e : endAssets.entrySet()) {
            total += Math.max(0, e.getValue());
            if (e.getValue() > largestValue) { largestValue = e.getValue(); largest = e.getKey(); }
        }
        String share = largest == null || total <= 0 ? ""
                : String.format(", %.0f%% of assets then in %s", 100 * largestValue / total, ASSET_NOUNS.get(largest));
        if (peakYear == lastYear) {
            return String.format("Net worth grows from %s to %s by %d%s.", m(startNetWorth), m(endNetWorth), lastYear, share);
        }
        return String.format("Net worth peaks at %s in %d and ends at %s in %d%s.", m(peakNetWorth), peakYear, m(endNetWorth),
                lastYear, share);
    }

    /** The one-line reading over the cash-flow chart. */
    public String cashFlowInsight() {
        if (firstGapYear == 0) {
            return "Wages and Social Security cover every year's costs through " + lastYear + ".";
        }
        String tail = shortfallYears.isEmpty() ? ", and no year runs short."
                : String.format("; %d year%s cannot be covered, the first in %d.", shortfallYears.size(),
                        shortfallYears.size() == 1 ? "" : "s", shortfallYears.get(0));
        return "From " + firstGapYear + " the accounts pay what wages and Social Security do not" + tail;
    }

    /** The one-line reading over the estate chart; null when no policy is in the plan. */
    public String estateInsight() {
        if (!hasEstate()) return null;
        return String.format("Life cover adds %s to the heirs' estate in %d and %s by %d.", m(estateGapStart), firstYear,
                m(estateGapEnd), estateWindowEnd);
    }

    /** The strip on the summary page. */
    public List<PdfNarrative.KeyFigure> keyFigures() {
        List<PdfNarrative.KeyFigure> out = new ArrayList<>();
        out.add(new PdfNarrative.KeyFigure("Net worth, " + lastYear, m(endNetWorth), "from " + m(startNetWorth) + " in " + firstYear));
        out.add(new PdfNarrative.KeyFigure("Peak net worth", m(peakNetWorth), "in " + peakYear));
        if (lastWageYear > 0) out.add(new PdfNarrative.KeyFigure("Last year with wages", Integer.toString(lastWageYear), null));
        if (firstGapYear > 0) out.add(new PdfNarrative.KeyFigure("Withdrawals start covering spending", Integer.toString(firstGapYear), null));
        out.add(new PdfNarrative.KeyFigure("Taxes over the horizon", m(lifetimeTaxes), "largest year " + maxTaxYear + ", " + m(maxTaxes)));
        if (conversionYears > 0) {
            out.add(new PdfNarrative.KeyFigure("Roth conversions", conversionYears + " year" + (conversionYears == 1 ? "" : "s"),
                    firstConversionYear + " to " + lastConversionYear));
        }
        if (mortgagePayoffYear > 0) out.add(new PdfNarrative.KeyFigure("Mortgage paid off", Integer.toString(mortgagePayoffYear), null));
        if (!shortfallYears.isEmpty()) {
            out.add(new PdfNarrative.KeyFigure("Years with a shortfall", Integer.toString(shortfallYears.size()),
                    "first in " + shortfallYears.get(0) + ", " + m(totalShortfall) + " in all"));
        } else {
            out.add(new PdfNarrative.KeyFigure("Lowest invested balance", m(lowestLiquid), "in " + lowestLiquidYear));
        }
        return out;
    }

    private static String m(double v) {
        return PlanCharts.money(v);
    }

    public int firstYear() { return firstYear; }
    public int lastYear() { return lastYear; }
    public boolean todaysDollars() { return todaysDollars; }
    public double startNetWorth() { return startNetWorth; }
    public double endNetWorth() { return endNetWorth; }
    public double peakNetWorth() { return peakNetWorth; }
    public int peakYear() { return peakYear; }
    public int lastWageYear() { return lastWageYear; }
    public int firstGapYear() { return firstGapYear; }
    public int mortgagePayoffYear() { return mortgagePayoffYear; }
    public double lifetimeTaxes() { return lifetimeTaxes; }
    public double maxTaxes() { return maxTaxes; }
    public int maxTaxYear() { return maxTaxYear; }
    public int conversionYears() { return conversionYears; }
    public int firstConversionYear() { return firstConversionYear; }
    public double rothShareStart() { return rothShareStart; }
    public double rothShareEnd() { return rothShareEnd; }
    public double lowestLiquid() { return lowestLiquid; }
    public int lowestLiquidYear() { return lowestLiquidYear; }
    public List<Integer> shortfallYears() { return shortfallYears; }
    public double totalShortfall() { return totalShortfall; }
    public int firstIrmaaYear() { return firstIrmaaYear; }
}
