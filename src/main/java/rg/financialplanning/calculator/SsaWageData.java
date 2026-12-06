package rg.financialplanning.calculator;

/**
 * Published Social Security program figures the benefit formula needs: the
 * national average wage index (AWI) series and the PIA bend-point rule. Source:
 * ssa.gov/oact/cola (AWI.html, bendpoints.html, cbb.html), read 2026-12-05.
 * When SSA publishes a new index (each October), append it to {@link #AWI} and
 * move {@link #LATEST_BASE} to the taxable maximum computed from it.
 */
public final class SsaWageData {

    private SsaWageData() {
    }

    public static final int FIRST_AWI_YEAR = 1951;

    /** AWI for 1951 onward, one value per year. */
    private static final double[] AWI = {
            2799.16, 2973.32, 3139.44, 3155.64, 3301.44, 3532.36, 3641.72, 3673.80, 3855.80, 4007.12, // 1951-1960
            4086.76, 4291.40, 4396.64, 4576.32, 4658.72, 4938.36, 5213.44, 5571.76, 5893.76, 6186.24, // 1961-1970
            6497.08, 7133.80, 7580.16, 8030.76, 8630.92, 9226.48, 9779.44, 10556.03, 11479.46, 12513.46, // 1971-1980
            13773.10, 14531.34, 15239.24, 16135.07, 16822.51, 17321.82, 18426.51, 19334.04, 20099.55, 21027.98, // 1981-1990
            21811.60, 22935.42, 23132.67, 23753.53, 24705.66, 25913.90, 27426.00, 28861.44, 30469.84, 32154.82, // 1991-2000
            32921.92, 33252.09, 34064.95, 35648.55, 36952.94, 38651.41, 40405.48, 41334.97, 40711.61, 41673.83, // 2001-2010
            42979.61, 44321.67, 44888.16, 46481.52, 48098.63, 48642.15, 50321.89, 52145.80, 54099.99, 55628.60, // 2011-2020
            60575.07, 63795.13, 66621.80, 69846.57, 72800.33, // 2021-2025
    };

    public static final int LATEST_AWI_YEAR = FIRST_AWI_YEAR + AWI.length - 1;

    /**
     * The taxable maximum set from the latest index: the base for the year two
     * after it (2027's $192,300 comes from the 2025 index). Future earnings are
     * capped at this amount, which is the same wage level as the latest index.
     */
    public static final double LATEST_BASE = 192_300;

    /** The AWI for 1977, the divisor in the bend-point rule. */
    private static final double AWI_1977 = 9779.44;

    public static double awi(int year) {
        if (year < FIRST_AWI_YEAR || year > LATEST_AWI_YEAR) {
            throw new IllegalArgumentException("No average wage index for " + year);
        }
        return AWI[year - FIRST_AWI_YEAR];
    }

    /**
     * The two PIA bend points set from the index for {@code awiYear}: $180 and
     * $1,085 (the 1979 amounts) scaled by AWI(awiYear) / AWI(1977), rounded to
     * the dollar. These are the bend points for eligibility in awiYear + 2.
     */
    public static int[] bendPoints(int awiYear) {
        double ratio = awi(awiYear) / AWI_1977;
        return new int[] {(int) Math.round(180 * ratio), (int) Math.round(1085 * ratio)};
    }
}
