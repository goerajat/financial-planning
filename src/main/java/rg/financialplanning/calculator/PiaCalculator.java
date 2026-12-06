package rg.financialplanning.calculator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Primary insurance amount (the monthly benefit at full retirement age) from a
 * worker's earnings record, the way SSA computes it:
 * <ol>
 *   <li>Each year's Social Security earnings (already capped at that year's
 *       taxable maximum) are wage-indexed: multiplied by AWI(index year) /
 *       AWI(that year). Years from the index year on count at face value.</li>
 *   <li>The 35 highest indexed years are summed (fewer years leave zeros) and
 *       divided by 420 months: the average indexed monthly earnings (AIME),
 *       rounded down to the dollar.</li>
 *   <li>PIA = 90% of AIME up to the first bend point, 32% between the bend
 *       points, 15% above, rounded down to the dime.</li>
 * </ol>
 * The index year is the year the worker turns 60, or the latest published
 * index if that is later, with bend points set from the same index. For a
 * worker not yet 60 this is an estimate at today's wage level, as SSA's own
 * statement shows it: future wage growth is left out, and future earnings are
 * capped at the latest taxable maximum. For a worker past 62 the result is in
 * the dollars of their year of eligibility, before later cost-of-living raises.
 */
public final class PiaCalculator {

    public static final int COMPUTATION_YEARS = 35;
    public static final int MONTHS = COMPUTATION_YEARS * 12;

    private PiaCalculator() {
    }

    public enum Source { RECORD, PLAN }

    /** One year of the computation. */
    public record Year(int year, double earnings, Source source, double indexFactor, double indexed, boolean counted) {
    }

    public record Result(int indexYear, List<Year> years, int countedYears, double indexedTotal, int aime,
                         int bendPoint1, int bendPoint2, double tier1, double tier2, double tier3, double pia,
                         boolean todaysWageLevel) {

        /** The PIA had the worker stopped earning after the record: planned years left out. */
        public boolean usesPlan() {
            return years.stream().anyMatch(y -> y.source() == Source.PLAN);
        }
    }

    /**
     * @param record  earnings by year from the SSA record
     * @param planned earnings by year the plan expects (years already in the record are ignored);
     *                capped at {@link SsaWageData#LATEST_BASE}
     */
    public static Result compute(int yearOfBirth, Map<Integer, Double> record, Map<Integer, Double> planned) {
        int indexYear = Math.min(yearOfBirth + 60, SsaWageData.LATEST_AWI_YEAR);
        double indexAwi = SsaWageData.awi(indexYear);

        Map<Integer, Double> earnings = new TreeMap<>();
        Map<Integer, Source> sources = new TreeMap<>();
        record.forEach((y, v) -> {
            if (v != null && v > 0) {
                earnings.put(y, v);
                sources.put(y, Source.RECORD);
            }
        });
        int lastRecord = record.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        if (planned != null) {
            planned.forEach((y, v) -> {
                if (y > lastRecord && v != null && v > 0) {
                    earnings.put(y, Math.min(v, SsaWageData.LATEST_BASE));
                    sources.put(y, Source.PLAN);
                }
            });
        }

        List<Year> rows = new ArrayList<>();
        for (Map.Entry<Integer, Double> e : earnings.entrySet()) {
            int y = e.getKey();
            double factor = y < indexYear && y >= SsaWageData.FIRST_AWI_YEAR ? indexAwi / SsaWageData.awi(y) : 1.0;
            rows.add(new Year(y, e.getValue(), sources.get(y), factor, e.getValue() * factor, false));
        }
        // The 35 highest indexed years; ties go to the earlier year so the choice is stable.
        List<Year> best = rows.stream()
                .sorted(Comparator.comparingDouble(Year::indexed).reversed().thenComparingInt(Year::year))
                .limit(COMPUTATION_YEARS)
                .toList();
        double total = best.stream().mapToDouble(Year::indexed).sum();
        List<Year> marked = rows.stream()
                .map(r -> best.contains(r) ? new Year(r.year(), r.earnings(), r.source(), r.indexFactor(), r.indexed(), true) : r)
                .toList();

        int aime = (int) Math.floor(total / MONTHS);
        int[] bend = SsaWageData.bendPoints(indexYear);
        double tier1 = 0.90 * Math.min(aime, bend[0]);
        double tier2 = 0.32 * Math.max(0, Math.min(aime, bend[1]) - bend[0]);
        double tier3 = 0.15 * Math.max(0, aime - bend[1]);
        double pia = Math.floor((tier1 + tier2 + tier3) * 10 + 1e-9) / 10.0;
        boolean todays = yearOfBirth + 60 >= SsaWageData.LATEST_AWI_YEAR;
        return new Result(indexYear, marked, best.size(), total, aime, bend[0], bend[1], tier1, tier2, tier3, pia, todays);
    }
}
