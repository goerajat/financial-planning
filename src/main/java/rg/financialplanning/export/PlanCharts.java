package rg.financialplanning.export;

import org.jfree.chart.ChartRenderingInfo;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.annotations.XYLineAnnotation;
import org.jfree.chart.annotations.XYTextAnnotation;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.axis.NumberTickUnit;
import org.jfree.chart.plot.DatasetRenderingOrder;
import org.jfree.chart.plot.IntervalMarker;
import org.jfree.chart.plot.PlotRenderingInfo;
import org.jfree.chart.plot.ValueMarker;
import org.jfree.chart.plot.CombinedDomainXYPlot;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.StackedXYAreaRenderer2;
import org.jfree.chart.renderer.xy.StackedXYBarRenderer;
import org.jfree.chart.renderer.xy.StandardXYBarPainter;
import org.jfree.chart.renderer.xy.XYLineAndShapeRenderer;
import org.jfree.chart.ui.Layer;
import org.jfree.chart.ui.RectangleAnchor;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.chart.ui.RectangleInsets;
import org.jfree.chart.ui.TextAnchor;
import org.jfree.data.xy.DefaultTableXYDataset;
import org.jfree.data.xy.XYSeries;
import org.jfree.data.xy.XYSeriesCollection;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.YearlySummary;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * The charts in the plan report. Assets as a stacked area with the bands
 * named at their right edge, the year's outflows as stacked bars against
 * the wages and Social Security that pay for them, and the estate the heirs
 * would inherit against net worth. The page carries each chart's heading. The events that shape the
 * curve (wages stopping, Social Security, RMDs, Medicare, the mortgage payoff,
 * a shortfall) are drawn as hairlines on both.
 *
 * <p>Colours are the validated categorical set: adjacent bands clear the
 * colour-blind and normal-vision separation floors, and the two low-contrast
 * steps carry direct labels. Text wears ink, never a series colour.
 */
public final class PlanCharts {

    static final Color INK = new Color(0x0b, 0x0b, 0x0b);
    static final Color INK_2 = new Color(0x52, 0x51, 0x4e);
    static final Color INK_3 = new Color(0x8a, 0x89, 0x84);
    static final Color LINE = new Color(0xe4, 0xe7, 0xeb);

    static final Color BLUE = new Color(0x2a, 0x78, 0xd6);
    static final Color ORANGE = new Color(0xeb, 0x68, 0x34);
    static final Color AQUA = new Color(0x1b, 0xaf, 0x7a);
    static final Color YELLOW = new Color(0xed, 0xa1, 0x00);
    static final Color VIOLET = new Color(0x62, 0x50, 0xd6);
    static final Color MAGENTA = new Color(0xe8, 0x7b, 0xa4);
    static final Color GREEN = new Color(0x00, 0x83, 0x00);
    static final Color RED = new Color(0xe3, 0x49, 0x48);
    static final Color SHORTFALL_BAND = new Color(0xe3, 0x49, 0x48, 36);

    /*
     * Sizes are in image pixels. The images are drawn 1400 wide and placed between 620 and 732 points wide, so a
     * pixel is about half a point: ticks and labels land at 10 to 12 points on the page.
     */
    static final Font TICK = new Font("SansSerif", Font.PLAIN, 24);
    static final Font LABEL = new Font("SansSerif", Font.PLAIN, 25);
    static final Font PANEL = new Font("SansSerif", Font.BOLD, 24);
    static final Font MARK = new Font("SansSerif", Font.PLAIN, 23);
    /** Every data line, one weight. */
    static final float LINE_WEIGHT = 3f;
    /** White between stacked segments, bars and bands alike. */
    static final float GAP = 2f;

    public static final int WIDTH = 1400;
    public static final int ASSETS_HEIGHT = 680;
    public static final int CASH_FLOW_HEIGHT = 620;
    public static final int ESTATE_HEIGHT = 680;

    /** Space between stacked event labels and between end labels, in pixels. */
    private static final double ROW = 29;
    private static final double END_LABEL_GAP = 30;
    private static final int MAX_MARKER_ROWS = 4;
    private static final int LOWER_PANEL_GAP = 64;
    private static final int MEDICARE_AGE = 65;

    private PlanCharts() {}

    public record Marker(int year, String label) {}

    record Band(String name, Color color, ToDoubleFunction<YearlySummary> value) {}

    public enum KeyStyle { SWATCH, LINE, DASH }

    /** One entry of the legend printed under a chart. */
    public record Key(String name, Color color, KeyStyle style) {}

    /** The factor that takes a year's figure back to first-year dollars at the given yearly rate. */
    public static double deflator(double ratePct, int firstYear, int year) {
        return Math.pow(1 + ratePct / 100.0, year - firstYear);
    }

    /** The events worth a hairline, one entry per year, labels joined where they coincide. */
    public static List<Marker> markers(YearlySummary[] s) {
        Map<Integer, List<String>> byYear = new LinkedHashMap<>();
        boolean ss = false, rmd = false, medicare = false, shortfall = false;
        for (int i = 0; i < s.length; i++) {
            YearlySummary y = s[i];
            YearlySummary prev = i > 0 ? s[i - 1] : null;
            int year = y.year();
            if (prev != null && prev.totalIncome() > 0 && y.totalIncome() == 0) add(byYear, year, "Wages stop");
            if (!ss && y.totalSocialSecurity() > 0 && (prev == null || prev.totalSocialSecurity() == 0)) {
                ss = true;
                add(byYear, year, "Social Security");
            }
            if (!rmd && y.rmdWithdrawals() > 0) {
                rmd = true;
                add(byYear, year, "RMDs begin");
            }
            if (!medicare) {
                for (IndividualYearlySummary ind : y.individualSummaries().values()) {
                    if (ind.person() != null && ind.person().getAgeInYear(year) == MEDICARE_AGE) {
                        medicare = true;
                        add(byYear, year, "Medicare");
                        break;
                    }
                }
            }
            boolean homeSold = y.notes().stream().anyMatch(n -> n.startsWith("Home sold"));
            if (homeSold) add(byYear, year, "Home sold");
            if (!homeSold && prev != null && prev.mortgageBalance() > 0 && y.mortgageBalance() == 0) {
                add(byYear, year, "Mortgage paid off");
            }
            if (!shortfall && y.deficit() > 0) {
                shortfall = true;
                add(byYear, year, "Shortfall");
            }
        }
        List<Marker> out = new ArrayList<>();
        for (Map.Entry<Integer, List<String>> e : byYear.entrySet()) {
            out.add(new Marker(e.getKey(), String.join(" · ", e.getValue())));
        }
        return out;
    }

    private static void add(Map<Integer, List<String>> m, int year, String label) {
        m.computeIfAbsent(year, k -> new ArrayList<>()).add(label);
    }

    static List<Band> assetBands(YearlySummary[] s) {
        return present(List.of(
                new Band("Qualified", BLUE, YearlySummary::qualifiedAssets),
                new Band("Non-qualified", ORANGE, YearlySummary::nonQualifiedAssets),
                new Band("Roth", AQUA, YearlySummary::rothAssets),
                new Band("Cash", YELLOW, YearlySummary::cash),
                new Band("Other", VIOLET, y -> y.realEstate() + y.lifeInsuranceCash())), s);
    }

    static List<Band> costBands(YearlySummary[] s) {
        return present(List.of(
                new Band("Living", MAGENTA, YearlySummary::totalExpenses),
                new Band("Taxes", GREEN, YearlySummary::totalTaxes),
                new Band("Health", VIOLET, YearlySummary::healthPremiums),
                new Band("Mortgage", RED, y -> y.mortgagePayment() + y.mortgageRepayment())), s);
    }

    private static final Map<String, String> ASSET_KEY_NAMES = Map.of(
            "Qualified", "Retirement (qualified)", "Non-qualified", "Taxable (non-qualified)", "Roth", "Roth",
            "Cash", "Cash", "Other", "Real estate and insurance cash value");

    public static List<Key> assetsKeys(YearlySummary[] s) {
        List<Key> out = new ArrayList<>();
        for (Band b : assetBands(s)) out.add(new Key(ASSET_KEY_NAMES.getOrDefault(b.name(), b.name()), b.color(), KeyStyle.SWATCH));
        return out;
    }

    public static List<Key> cashFlowKeys(YearlySummary[] s) {
        List<Key> out = new ArrayList<>();
        for (Band b : costBands(s)) {
            String name = switch (b.name()) {
                case "Living" -> "Living expenses";
                case "Health" -> "Health premiums";
                case "Mortgage" -> "Mortgage payments";
                default -> b.name();
            };
            out.add(new Key(name, b.color(), KeyStyle.SWATCH));
        }
        out.add(new Key("Wages and Social Security", INK, KeyStyle.LINE));
        for (YearlySummary y : s) {
            if (y.deficit() > 0) {
                out.add(new Key("Year that could not be covered", SHORTFALL_BAND, KeyStyle.SWATCH));
                break;
            }
        }
        return out;
    }

    private static final Color[] ESTATE_PALETTE = { ORANGE, AQUA, VIOLET, YELLOW };

    public static List<Key> estateKeys(YearlySummary[] s) {
        List<Key> out = new ArrayList<>();
        out.add(new Key("Net worth", INK, KeyStyle.LINE));
        out.add(new Key("Estate if both die", BLUE, KeyStyle.LINE));
        List<String> names = insuredNames(estateWindow(s));
        for (int i = 0; i < names.size(); i++) {
            out.add(new Key("Added by the policies on " + names.get(i), ESTATE_PALETTE[i % ESTATE_PALETTE.length],
                    i % 2 == 0 ? KeyStyle.LINE : KeyStyle.DASH));
        }
        return out;
    }

    private static BasicStroke line(boolean dashed) {
        return dashed ? new BasicStroke(LINE_WEIGHT, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, new float[] {14f, 9f}, 0f)
                : new BasicStroke(LINE_WEIGHT, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
    }

    /** @param deflateRatePct 0 for nominal dollars, else the yearly rate figures are deflated by */
    public static BufferedImage assetsChart(YearlySummary[] s, double deflateRatePct) {
        int first = s[0].year();
        int last = s[s.length - 1].year();
        double span = Math.max(1, last - first);
        List<Band> bands = assetBands(s);

        DefaultTableXYDataset ds = new DefaultTableXYDataset();
        double maxStack = 0;
        for (Band b : bands) {
            XYSeries series = new XYSeries(b.name(), false, false);
            for (YearlySummary y : s) series.add(y.year(), b.value().applyAsDouble(y) / deflator(deflateRatePct, first, y.year()));
            ds.addSeries(series);
        }
        for (YearlySummary y : s) {
            double d = deflator(deflateRatePct, first, y.year());
            double stack = 0;
            for (Band b : bands) stack += b.value().applyAsDouble(y) / d;
            maxStack = Math.max(maxStack, stack);
        }

        StackedXYAreaRenderer2 renderer = new StackedXYAreaRenderer2();
        renderer.setOutline(true);
        for (int i = 0; i < bands.size(); i++) {
            renderer.setSeriesPaint(i, bands.get(i).color());
            renderer.setSeriesOutlinePaint(i, Color.WHITE);
            renderer.setSeriesOutlineStroke(i, new BasicStroke(GAP));
        }

        NumberAxis x = yearAxis(first - 0.4, last + span * 0.2, last);
        NumberAxis y = moneyAxis(maxStack);
        XYPlot plot = plot(ds, x, y, renderer);
        List<ValueMarker> vms = addMarkers(plot, markers(s));
        JFreeChart chart = chart(plot);
        Rectangle2D area = dataArea(chart, WIDTH, ASSETS_HEIGHT, 0);
        // Name each band where it ends, with a leader in the band's colour when the labels had to spread.
        double lastD = deflator(deflateRatePct, first, last);
        double[] centers = new double[bands.size()];
        double[] values = new double[bands.size()];
        double cum = 0;
        for (int i = 0; i < bands.size(); i++) {
            values[i] = bands.get(i).value().applyAsDouble(s[s.length - 1]) / lastD;
            centers[i] = cum + values[i] / 2;
            cum += values[i];
        }
        double labelX = last + span * 0.028;
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < bands.size(); i++) texts.add(bands.get(i).name() + "  " + money(values[i]));
        roomFor(x, labelX, texts, area.getWidth());
        int rows = stagger(vms, area, x);
        scale(y, maxStack, rows, area.getHeight(), 9);
        double perPx = y.getUpperBound() / area.getHeight();
        double[] placed = spread(centers, END_LABEL_GAP * perPx, 0, y.getUpperBound());
        for (int i = 0; i < bands.size(); i++) {
            plot.addAnnotation(new XYLineAnnotation(last + span * 0.004, centers[i], labelX - span * 0.006, placed[i],
                    new BasicStroke(2f), bands.get(i).color()));
            XYTextAnnotation label = new XYTextAnnotation(texts.get(i), labelX, placed[i]);
            label.setFont(LABEL);
            label.setPaint(INK);
            label.setTextAnchor(TextAnchor.CENTER_LEFT);
            plot.addAnnotation(label);
        }
        return chart.createBufferedImage(WIDTH, ASSETS_HEIGHT);
    }

    /** @param deflateRatePct 0 for nominal dollars, else the yearly rate figures are deflated by */
    public static BufferedImage cashFlowChart(YearlySummary[] s, double deflateRatePct) {
        int first = s[0].year();
        int last = s[s.length - 1].year();
        List<Band> bands = costBands(s);

        DefaultTableXYDataset bars = new DefaultTableXYDataset();
        double top = 0;
        for (Band b : bands) {
            XYSeries series = new XYSeries(b.name(), false, false);
            for (YearlySummary y : s) series.add(y.year(), b.value().applyAsDouble(y) / deflator(deflateRatePct, first, y.year()));
            bars.addSeries(series);
        }
        XYSeries income = new XYSeries("Wages and Social Security", false, false);
        for (YearlySummary y : s) {
            double d = deflator(deflateRatePct, first, y.year());
            double stack = 0;
            for (Band b : bands) stack += b.value().applyAsDouble(y) / d;
            double in = (y.totalIncome() + y.totalSocialSecurity()) / d;
            income.add(y.year(), in);
            top = Math.max(top, Math.max(stack, in));
        }

        StackedXYBarRenderer barRenderer = new StackedXYBarRenderer(0.4);
        barRenderer.setBarPainter(new StandardXYBarPainter());
        barRenderer.setShadowVisible(false);
        barRenderer.setDrawBarOutline(true);
        for (int i = 0; i < bands.size(); i++) {
            barRenderer.setSeriesPaint(i, bands.get(i).color());
            barRenderer.setSeriesOutlinePaint(i, Color.WHITE);
            barRenderer.setSeriesOutlineStroke(i, new BasicStroke(GAP));
        }

        XYLineAndShapeRenderer lineRenderer = new XYLineAndShapeRenderer(true, false);
        lineRenderer.setSeriesPaint(0, INK);
        lineRenderer.setSeriesStroke(0, line(false));

        NumberAxis x = yearAxis(first - 0.7, last + 0.7, last);
        NumberAxis y = moneyAxis(top);
        XYPlot plot = plot(bars, x, y, barRenderer);
        plot.setDataset(1, new XYSeriesCollection(income));
        plot.setRenderer(1, lineRenderer);
        plot.setDatasetRenderingOrder(DatasetRenderingOrder.FORWARD);

        for (YearlySummary yr : s) {
            if (yr.deficit() > 0) {
                IntervalMarker band = new IntervalMarker(yr.year() - 0.5, yr.year() + 0.5, SHORTFALL_BAND);
                plot.addDomainMarker(band, Layer.BACKGROUND);
            }
        }
        List<ValueMarker> vms = addMarkers(plot, markers(s));
        JFreeChart chart = chart(plot);
        Rectangle2D area = dataArea(chart, WIDTH, CASH_FLOW_HEIGHT, 0);
        scale(y, top, stagger(vms, area, x), area.getHeight(), 7);
        return chart.createBufferedImage(WIDTH, CASH_FLOW_HEIGHT);
    }

    /** The people whose life a policy insures, in a stable order, across every year. */
    public static List<String> insuredNames(YearlySummary[] s) {
        List<String> out = new ArrayList<>();
        for (YearlySummary y : s) for (String n : y.insuredNames()) if (!out.contains(n)) out.add(n);
        return out;
    }

    /** The estate chart covers this many years from the start: by then the policies add little to net worth. */
    public static final int ESTATE_YEARS = 30;

    /** The first {@link #ESTATE_YEARS} of the projection, or all of it when shorter. */
    public static YearlySummary[] estateWindow(YearlySummary[] s) {
        return java.util.Arrays.copyOf(s, Math.min(s.length, ESTATE_YEARS));
    }

    /** The panel title over the lower half of the estate chart. */
    static final String ESTATE_LOWER_TITLE = "Added to the estate by the policies on each life (death benefit less cash value)";

    /**
     * Two panels on one year axis over the first thirty years. Above: household net worth against the estate the heirs
     * would inherit if both insured people died in the year. Below, on its own scale and under its own title: what the
     * policies on each life add to that estate (death benefit less the cash value they replace), where the steps as
     * term and group cover end are legible. Every second person's line is dashed so the two separate in greyscale.
     */
    public static BufferedImage estateChart(YearlySummary[] all, double deflateRatePct) {
        YearlySummary[] s = estateWindow(all);
        int first = s[0].year();
        int last = s[s.length - 1].year();
        double span = Math.max(1, last - first);
        List<String> names = insuredNames(s);

        XYSeriesCollection top = new XYSeriesCollection();
        XYSeries household = new XYSeries("Net worth", false, false);
        XYSeries estate = new XYSeries("Estate if both die", false, false);
        double topMax = 0;
        for (YearlySummary y : s) {
            double d = deflator(deflateRatePct, first, y.year());
            household.add(y.year(), y.netWorth() / d);
            estate.add(y.year(), y.estateNetWorth() / d);
            topMax = Math.max(topMax, Math.max(y.netWorth(), y.estateNetWorth()) / d);
        }
        top.addSeries(household);
        top.addSeries(estate);
        XYSeriesCollection bottom = new XYSeriesCollection();
        double bottomMax = 0;
        for (String n : names) {
            XYSeries added = new XYSeries("Policies on " + n, false, false);
            for (YearlySummary y : s) {
                double gain = (y.deathBenefit(n) - y.insuredCashValue(n)) / deflator(deflateRatePct, first, y.year());
                added.add(y.year(), gain);
                bottomMax = Math.max(bottomMax, gain);
            }
            bottom.addSeries(added);
        }

        XYLineAndShapeRenderer topRenderer = new XYLineAndShapeRenderer(true, false);
        topRenderer.setSeriesPaint(0, INK);
        topRenderer.setSeriesStroke(0, line(false));
        topRenderer.setSeriesPaint(1, BLUE);
        topRenderer.setSeriesStroke(1, line(false));
        XYLineAndShapeRenderer bottomRenderer = new XYLineAndShapeRenderer(true, false);
        for (int i = 0; i < names.size(); i++) {
            bottomRenderer.setSeriesPaint(i, ESTATE_PALETTE[i % ESTATE_PALETTE.length]);
            bottomRenderer.setSeriesStroke(i, line(i % 2 == 1));
        }

        NumberAxis x = yearAxis(first - 0.4, last + span * 0.24, last);
        NumberAxis upperY = moneyAxis(topMax);
        NumberAxis lowerY = moneyAxis(bottomMax);
        XYPlot upper = linePlot(top, upperY, topRenderer);
        XYPlot lower = linePlot(bottom, lowerY, bottomRenderer);
        List<ValueMarker> vms = addMarkers(upper, markers(s));

        CombinedDomainXYPlot plot = new CombinedDomainXYPlot(x);
        plot.setGap(LOWER_PANEL_GAP);
        plot.add(upper, 3);
        plot.add(lower, 2);
        plot.setBackgroundPaint(Color.WHITE);
        plot.setOutlineVisible(false);
        plot.setInsets(new RectangleInsets(8, 8, 8, 16));
        JFreeChart chart = chart(plot);

        Rectangle2D upperArea = dataArea(chart, WIDTH, ESTATE_HEIGHT, 0);
        Rectangle2D lowerArea = dataArea(chart, WIDTH, ESTATE_HEIGHT, 1);
        List<String> endTexts = new ArrayList<>();
        for (XYSeriesCollection c : List.of(top, bottom)) {
            for (int i = 0; i < c.getSeriesCount(); i++) {
                endTexts.add(c.getSeriesKey(i) + "  " + money(c.getSeries(i).getY(c.getSeries(i).getItemCount() - 1).doubleValue()));
            }
        }
        roomFor(x, last + span * 0.028, endTexts, upperArea.getWidth());
        scale(upperY, topMax, stagger(vms, upperArea, x), upperArea.getHeight(), 5);
        scale(lowerY, bottomMax, 0, lowerArea.getHeight(), 4);
        labelEnds(upper, top, upperY.getUpperBound(), upperArea.getHeight(), last, span, i -> i == 0 ? INK : BLUE);
        labelEnds(lower, bottom, lowerY.getUpperBound(), lowerArea.getHeight(), last, span,
                i -> ESTATE_PALETTE[i % ESTATE_PALETTE.length]);

        ChartRenderingInfo info = new ChartRenderingInfo();
        BufferedImage image = chart.createBufferedImage(WIDTH, ESTATE_HEIGHT, info);
        Rectangle2D lowerPlot = info.getPlotInfo().getSubplotInfo(1).getPlotArea();
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(PANEL);
        g.setPaint(INK);
        g.drawString(ESTATE_LOWER_TITLE, (float) lowerPlot.getX() + 4, (float) lowerPlot.getY() - 18);
        g.dispose();
        return image;
    }

    private static XYPlot linePlot(XYSeriesCollection ds, NumberAxis y, XYLineAndShapeRenderer renderer) {
        XYPlot plot = new XYPlot(ds, null, y, renderer);
        plot.setBackgroundPaint(Color.WHITE);
        plot.setDomainGridlinesVisible(false);
        plot.setRangeGridlinePaint(LINE);
        plot.setRangeGridlineStroke(new BasicStroke(1f));
        plot.setOutlineVisible(false);
        return plot;
    }

    /** Names each series where it ends, with a leader in its colour when the labels had to spread. */
    private static void labelEnds(XYPlot plot, XYSeriesCollection ds, double axisTop, double areaHeight, int last, double span,
                                  java.util.function.IntFunction<Color> color) {
        int n = ds.getSeriesCount();
        if (n == 0) return;
        double[] ends = new double[n];
        for (int i = 0; i < n; i++) ends[i] = ds.getSeries(i).getY(ds.getSeries(i).getItemCount() - 1).doubleValue();
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, java.util.Comparator.comparingDouble(i -> ends[i]));
        double[] sorted = new double[n];
        for (int k = 0; k < n; k++) sorted[k] = ends[order[k]];
        double[] placedSorted = spread(sorted, END_LABEL_GAP * axisTop / areaHeight, 0, axisTop);
        double labelX = last + span * 0.028;
        for (int k = 0; k < n; k++) {
            int i = order[k];
            plot.addAnnotation(new XYLineAnnotation(last + span * 0.004, ends[i], labelX - span * 0.006, placedSorted[k],
                    new BasicStroke(2f), color.apply(i)));
            XYTextAnnotation label = new XYTextAnnotation(ds.getSeriesKey(i) + "  " + money(ends[i]), labelX, placedSorted[k]);
            label.setFont(LABEL);
            label.setPaint(INK);
            label.setTextAnchor(TextAnchor.CENTER_LEFT);
            plot.addAnnotation(label);
        }
    }

    /**
     * Widens the year axis to the right so the longest end label, starting at {@code labelX}, ends inside the plot.
     * The axis keeps its lower bound; the drawn width of the data area stays what was measured.
     */
    private static void roomFor(NumberAxis x, double labelX, List<String> labels, double areaWidth) {
        FontMetrics fm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics().getFontMetrics(LABEL);
        int widest = 0;
        for (String l : labels) widest = Math.max(widest, fm.stringWidth(l));
        double f = Math.min(0.5, (widest + 24) / areaWidth);
        double lower = x.getLowerBound();
        double upper = lower + (labelX - lower) / (1 - f);
        x.setRange(lower, Math.max(x.getUpperBound(), upper));
    }

    /** The data area of the plot (or of subplot {@code subplot} of a combined plot) at the given size. */
    private static Rectangle2D dataArea(JFreeChart chart, int width, int height, int subplot) {
        ChartRenderingInfo info = new ChartRenderingInfo();
        chart.createBufferedImage(width, height, info);
        PlotRenderingInfo p = info.getPlotInfo();
        return p.getSubplotCount() > subplot ? p.getSubplotInfo(subplot).getDataArea() : p.getDataArea();
    }

    private static List<Band> present(List<Band> all, YearlySummary[] s) {
        List<Band> out = new ArrayList<>();
        for (Band b : all) {
            boolean any = false;
            for (YearlySummary y : s) if (b.value().applyAsDouble(y) > 0) { any = true; break; }
            if (any) out.add(b);
        }
        return out;
    }

    /** Years every five; the padding to the right of the last year, kept for the labels, gets no tick text. */
    private static NumberAxis yearAxis(double lower, double upper, int lastYear) {
        NumberAxis x = new NumberAxis(null);
        x.setRange(lower, upper);
        x.setTickUnit(new NumberTickUnit(5));
        x.setNumberFormatOverride(new java.text.DecimalFormat("0") {
            @Override
            public StringBuffer format(double n, StringBuffer to, FieldPosition pos) {
                return n > lastYear ? to : super.format(n, to, pos);
            }
        });
        x.setTickLabelFont(TICK);
        x.setTickLabelPaint(INK_2);
        x.setAxisLinePaint(LINE);
        x.setTickMarksVisible(false);
        return x;
    }

    /** A money axis, provisionally scaled for the measuring pass; {@link #scale} sets its final range. */
    private static NumberAxis moneyAxis(double top) {
        NumberAxis y = new NumberAxis(null);
        y.setRange(0, Math.max(1, top) * 1.25);
        y.setNumberFormatOverride(new MoneyFormat());
        y.setTickLabelFont(TICK);
        y.setTickLabelPaint(INK_2);
        y.setAxisLineVisible(false);
        y.setTickMarksVisible(false);
        return y;
    }

    /**
     * Sets the axis to a round tick step, at most {@code maxTicks} of them, with room above the data for
     * {@code rows} rows of event labels and nothing more.
     */
    static void scale(NumberAxis y, double top, int rows, double areaHeight, int maxTicks) {
        double labels = rows == 0 ? 0 : (14 + rows * ROW) / areaHeight;
        double needed = Math.max(1, top) / (1 - Math.min(0.6, labels)) * 1.02;
        double step = niceStep(needed / maxTicks);
        y.setTickUnit(new NumberTickUnit(step));
        y.setRange(0, Math.ceil(needed / step - 1e-9) * step);
    }

    /** The smallest of 1, 2, 2.5 and 5 times a power of ten that is at least {@code raw}. */
    static double niceStep(double raw) {
        double pow = Math.pow(10, Math.floor(Math.log10(raw)));
        for (double m : new double[] {1, 2, 2.5, 5, 10}) if (m * pow >= raw - 1e-9) return m * pow;
        return 10 * pow;
    }

    private static XYPlot plot(DefaultTableXYDataset ds, NumberAxis x, NumberAxis y,
                               org.jfree.chart.renderer.xy.XYItemRenderer renderer) {
        XYPlot plot = new XYPlot(ds, x, y, renderer);
        plot.setBackgroundPaint(Color.WHITE);
        plot.setDomainGridlinesVisible(false);
        plot.setRangeGridlinePaint(LINE);
        plot.setRangeGridlineStroke(new BasicStroke(1f));
        plot.setOutlineVisible(false);
        plot.setInsets(new RectangleInsets(8, 8, 8, 16));
        return plot;
    }

    private static List<ValueMarker> addMarkers(XYPlot plot, List<Marker> markers) {
        List<ValueMarker> out = new ArrayList<>();
        for (Marker m : markers) {
            ValueMarker vm = new ValueMarker(m.year());
            vm.setPaint(INK_3);
            vm.setStroke(new BasicStroke(1f));
            vm.setLabel(m.label());
            vm.setLabelFont(MARK);
            vm.setLabelPaint(INK);
            vm.setLabelBackgroundColor(Color.WHITE);
            vm.setLabelAnchor(RectangleAnchor.TOP_RIGHT);
            vm.setLabelTextAnchor(TextAnchor.TOP_LEFT);
            vm.setLabelOffset(new RectangleInsets(10, 6, 0, 0));
            out.add(vm);
        }
        // Latest first, so each label, which runs to the right, is painted over the hairlines it crosses.
        for (int i = out.size() - 1; i >= 0; i--) plot.addDomainMarker(out.get(i), Layer.FOREGROUND);
        return out;
    }

    /**
     * Gives each event label the highest row where it clears the labels already placed, measured in pixels on
     * the drawn axis; returns how many rows were used.
     */
    private static int stagger(List<ValueMarker> vms, Rectangle2D area, NumberAxis x) {
        if (vms.isEmpty()) return 0;
        FontMetrics fm = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).createGraphics().getFontMetrics(MARK);
        double[] start = new double[vms.size()];
        double[] width = new double[vms.size()];
        for (int i = 0; i < vms.size(); i++) {
            start[i] = x.valueToJava2D(vms.get(i).getValue(), area, RectangleEdge.BOTTOM) + 6;
            width[i] = fm.stringWidth(vms.get(i).getLabel());
        }
        return stagger(start, width, 14, MAX_MARKER_ROWS, (i, row) ->
                vms.get(i).setLabelOffset(new RectangleInsets(10 + ROW * row, 6, 0, 0)));
    }

    /**
     * Row assignment for labels starting at {@code start} with the given widths, in order: the first row whose
     * last label ends {@code pad} before this one starts, else the row that frees up soonest.
     */
    static int stagger(double[] start, double[] width, double pad, int maxRows,
                       java.util.function.BiConsumer<Integer, Integer> place) {
        double[] ends = new double[maxRows];
        java.util.Arrays.fill(ends, Double.NEGATIVE_INFINITY);
        int used = 0;
        for (int i = 0; i < start.length; i++) {
            int row = -1;
            for (int r = 0; r < maxRows; r++) if (ends[r] + pad <= start[i]) { row = r; break; }
            if (row < 0) {
                row = 0;
                for (int r = 1; r < maxRows; r++) if (ends[r] < ends[row]) row = r;
            }
            ends[row] = start[i] + width[i];
            used = Math.max(used, row + 1);
            place.accept(i, row);
        }
        return used;
    }

    private static JFreeChart chart(org.jfree.chart.plot.Plot plot) {
        JFreeChart chart = new JFreeChart(null, null, plot, false);
        chart.setBackgroundPaint(Color.WHITE);
        chart.setAntiAlias(true);
        chart.setTextAntiAlias(true);
        return chart;
    }

    static String dollars(double deflateRatePct, int firstYear) {
        return deflateRatePct > 0 ? "in " + firstYear + " dollars" : "in nominal dollars";
    }

    /**
     * Label positions that keep at least {@code minGap} apart, nudged upward from the
     * bottom and then pulled back down together if the top one runs out of room.
     */
    static double[] spread(double[] centers, double minGap, double floor, double ceiling) {
        double[] out = centers.clone();
        for (int i = 0; i < out.length; i++) {
            double low = i == 0 ? floor + minGap / 2 : out[i - 1] + minGap;
            if (out[i] < low) out[i] = low;
        }
        double over = out.length == 0 ? 0 : out[out.length - 1] + minGap / 2 - ceiling;
        if (over > 0) for (int i = 0; i < out.length; i++) out[i] -= over;
        return out;
    }

    /** "$17.6M", "$320k", "$900". */
    public static String money(double v) {
        double a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 1_000_000) return String.format(Locale.US, "%s$%.1fM", sign, a / 1_000_000);
        if (a >= 1_000) return String.format(Locale.US, "%s$%dk", sign, Math.round(a / 1000));
        return String.format(Locale.US, "%s$%d", sign, Math.round(a));
    }

    /** Axis ticks: whole millions without a decimal, otherwise one decimal. */
    private static final class MoneyFormat extends NumberFormat {
        @Override
        public StringBuffer format(double n, StringBuffer to, FieldPosition pos) {
            double a = Math.abs(n);
            if (a >= 1_000_000) {
                double m = a / 1_000_000;
                return to.append(m == Math.rint(m) ? String.format(Locale.US, "$%dM", Math.round(m))
                        : String.format(Locale.US, "$%.1fM", m));
            }
            if (a >= 1_000) return to.append(String.format(Locale.US, "$%dk", Math.round(a / 1000)));
            return to.append(String.format(Locale.US, "$%d", Math.round(a)));
        }

        @Override
        public StringBuffer format(long n, StringBuffer to, FieldPosition pos) {
            return format((double) n, to, pos);
        }

        @Override
        public Number parse(String source, ParsePosition parsePosition) {
            return null;
        }
    }
}
