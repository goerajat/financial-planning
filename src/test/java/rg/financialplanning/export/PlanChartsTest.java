package rg.financialplanning.export;

import org.junit.Test;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class PlanChartsTest {

    private static YearlySummary year(int year, double income, double ss, Person person) {
        IndividualYearlySummary ind = new IndividualYearlySummary(person, year, income, 1_000_000, 2_000_000, 50_000, ss);
        YearlySummary y = new YearlySummary(year, income, 120_000, 1_000_000, 2_000_000, 50_000, 80_000, 600_000, ss, 0,
                Map.of(person.name(), ind));
        y.setFederalIncomeTax(30_000);
        return y;
    }

    private static YearlySummary[] plan() {
        Person p = new Person("Avery", 1973);
        YearlySummary[] s = new YearlySummary[6];
        for (int i = 0; i < s.length; i++) {
            int yr = 2034 + i;
            s[i] = year(yr, yr <= 2035 ? 300_000 : 0, yr >= 2039 ? 60_000 : 0, p);
            s[i].setMortgageBalance(yr <= 2036 ? 100_000 : 0);
            s[i].setMortgagePayment(yr <= 2036 ? 40_000 : 0);
            if (yr >= 2036) s[i].setHealthPremiums(20_000);
        }
        s[1].setRmdWithdrawals(0);
        s[5].setDeficit(10_000);
        return s;
    }

    @Test
    public void markersNameTheEventsAndJoinThoseInOneYear() {
        List<PlanCharts.Marker> m = PlanCharts.markers(plan());
        assertEquals(List.of(2036, 2037, 2038, 2039), m.stream().map(PlanCharts.Marker::year).toList());
        assertEquals("Wages stop", m.get(0).label());
        assertEquals("Mortgage paid off", m.get(1).label());
        assertEquals("Medicare", m.get(2).label());
        assertEquals("Social Security · Shortfall", m.get(3).label());
    }

    @Test
    public void deflatorBringsLaterYearsBackToFirstYearDollars() {
        assertEquals(1.0, PlanCharts.deflator(3, 2026, 2026), 1e-9);
        assertEquals(1.03 * 1.03, PlanCharts.deflator(3, 2026, 2028), 1e-9);
        assertEquals(1.0, PlanCharts.deflator(0, 2026, 2060), 1e-9);
    }

    @Test
    public void spreadKeepsLabelsApartAndInsideThePlot() {
        double[] placed = PlanCharts.spread(new double[] {10, 11, 12, 90}, 5, 0, 100);
        assertArrayEquals(new double[] {10, 15, 20, 90}, placed, 1e-9);
        double[] crowded = PlanCharts.spread(new double[] {96, 97, 98}, 5, 0, 100);
        assertEquals(97.5, crowded[2], 1e-9);
        assertEquals(87.5, crowded[0], 1e-9);
    }

    @Test
    public void moneyReadsLikeTheReport() {
        assertEquals("$17.6M", PlanCharts.money(17_640_000));
        assertEquals("$320k", PlanCharts.money(319_600));
        assertEquals("$900", PlanCharts.money(900));
        assertEquals("in 2026 dollars", PlanCharts.dollars(3, 2026));
        assertEquals("in nominal dollars", PlanCharts.dollars(0, 2026));
    }

    @Test
    public void bothChartsRender() {
        BufferedImage assets = PlanCharts.assetsChart(plan(), 0);
        BufferedImage cash = PlanCharts.cashFlowChart(plan(), 3);
        assertEquals(PlanCharts.WIDTH, assets.getWidth());
        assertEquals(PlanCharts.ASSETS_HEIGHT, assets.getHeight());
        assertEquals(PlanCharts.CASH_FLOW_HEIGHT, cash.getHeight());
        // Something was drawn: not every pixel is white.
        boolean ink = false;
        for (int x = 0; x < assets.getWidth() && !ink; x += 7) {
            for (int y = 0; y < assets.getHeight(); y += 7) {
                if ((assets.getRGB(x, y) & 0xffffff) != 0xffffff) { ink = true; break; }
            }
        }
        assertTrue(ink);
    }

    @Test
    public void axisStepsAreRoundAndTheTopFitsTheLabelsOnly() {
        assertEquals(25_000_000, PlanCharts.niceStep(23_000_000), 1e-6);
        assertEquals(20_000_000, PlanCharts.niceStep(14_000_000), 1e-6);
        assertEquals(500_000, PlanCharts.niceStep(410_000), 1e-6);
        org.jfree.chart.axis.NumberAxis y = new org.jfree.chart.axis.NumberAxis();
        PlanCharts.scale(y, 159_300_000, 0, 600, 8);
        assertEquals(175_000_000, y.getUpperBound(), 1);
        assertEquals(25_000_000, y.getTickUnit().getSize(), 1);
    }

    @Test
    public void eventLabelsTakeTheFirstRowWhereTheyFit() {
        int[] rows = new int[4];
        int used = PlanCharts.stagger(new double[] {0, 50, 70, 400}, new double[] {100, 100, 100, 100}, 10, 4,
                (i, r) -> rows[i] = r);
        assertArrayEquals(new int[] {0, 1, 2, 0}, rows);
        assertEquals(3, used);
    }

    @Test
    public void legendsNameEveryMark() {
        List<PlanCharts.Key> cash = PlanCharts.cashFlowKeys(plan());
        List<String> names = cash.stream().map(PlanCharts.Key::name).toList();
        assertTrue(names.toString(), names.containsAll(List.of("Living expenses", "Taxes", "Health premiums",
                "Mortgage payments", "Wages and Social Security", "Year that could not be covered")));
        assertEquals("Retirement (qualified)", PlanCharts.assetsKeys(plan()).get(0).name());
    }
}
