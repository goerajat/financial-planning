package rg.financialplanning.export;

import com.itextpdf.io.image.ImageDataFactory;
import com.itextpdf.kernel.colors.ColorConstants;
import com.itextpdf.kernel.colors.DeviceRgb;
import com.itextpdf.kernel.events.Event;
import com.itextpdf.kernel.events.IEventHandler;
import com.itextpdf.kernel.events.PdfDocumentEvent;
import com.itextpdf.kernel.font.PdfFont;
import com.itextpdf.kernel.font.PdfFontFactory;
import com.itextpdf.kernel.geom.PageSize;
import com.itextpdf.kernel.geom.Rectangle;
import com.itextpdf.kernel.pdf.PdfDocument;
import com.itextpdf.kernel.pdf.PdfOutline;
import com.itextpdf.kernel.pdf.PdfPage;
import com.itextpdf.kernel.pdf.PdfString;
import com.itextpdf.kernel.pdf.PdfWriter;
import com.itextpdf.kernel.pdf.action.PdfAction;
import com.itextpdf.kernel.pdf.canvas.PdfCanvas;
import com.itextpdf.kernel.pdf.navigation.PdfDestination;
import com.itextpdf.kernel.pdf.navigation.PdfExplicitDestination;
import com.itextpdf.layout.Canvas;
import com.itextpdf.layout.Document;
import com.itextpdf.layout.borders.Border;
import com.itextpdf.layout.borders.SolidBorder;
import com.itextpdf.layout.element.AreaBreak;
import com.itextpdf.layout.element.Cell;
import com.itextpdf.layout.element.Image;
import com.itextpdf.layout.element.Link;
import com.itextpdf.layout.element.Paragraph;
import com.itextpdf.layout.element.Table;
import com.itextpdf.layout.element.Text;
import com.itextpdf.layout.properties.AreaBreakType;
import com.itextpdf.layout.properties.HorizontalAlignment;
import com.itextpdf.layout.properties.TextAlignment;
import com.itextpdf.layout.properties.UnitValue;
import com.itextpdf.layout.properties.VerticalAlignment;
import rg.financialplanning.life.LifeAssumptions;
import rg.financialplanning.model.FinancialEntry;
import rg.financialplanning.model.IndividualYearlySummary;
import rg.financialplanning.model.ItemType;
import rg.financialplanning.model.Person;
import rg.financialplanning.model.YearlySummary;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * The plan report: an executive summary with key figures and contents, the
 * inputs and rate assumptions, the three charts (assets, cash flow, estate)
 * each on its own titled page, a summary table at five-year intervals, and
 * the yearly cash flows and balance sheet ten years to a page.
 *
 * <p>One table style throughout: a filled header row, hairlines between rows,
 * numbers right-aligned, totals in bold on a tint. Titles sit left over a rule
 * in the report's blue; the running header names the section.
 */
public class PdfExporter {

    private static final int MAX_YEARS_PER_PAGE = 10;
    private static final int MAX_KEY_FIGURES = 6;
    /** Letter landscape less the side margins. */
    private static final float CONTENT_WIDTH = PageSize.LETTER.rotate().getWidth() - 60;

    static final DeviceRgb PRIMARY_COLOR = new DeviceRgb(31, 112, 168);
    static final DeviceRgb INK = new DeviceRgb(24, 24, 24);
    static final DeviceRgb INK_2 = new DeviceRgb(90, 90, 90);
    static final DeviceRgb INK_3 = new DeviceRgb(135, 135, 135);
    static final DeviceRgb ROW_ALTERNATE_COLOR = new DeviceRgb(246, 247, 249);
    static final DeviceRgb TOTAL_ROW_COLOR = new DeviceRgb(224, 233, 242);
    static final DeviceRgb SUBSECTION_COLOR = new DeviceRgb(52, 73, 94);
    static final DeviceRgb GROUP_ROW_COLOR = new DeviceRgb(236, 239, 243);
    static final DeviceRgb NET_WORTH_COLOR = new DeviceRgb(196, 214, 231);
    static final DeviceRgb BORDER_COLOR = new DeviceRgb(218, 221, 226);

    private static final DateTimeFormatter AS_OF = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

    private boolean todaysDollars;

    private PdfFont regular;
    private PdfFont bold;
    private PdfFont italic;
    private HeaderFooterEventHandler header;
    /** The planner's own figures, for the one-line readings over the charts. */
    private PlanFacts facts;
    /** Alternating tint of the table being built; reset per table so a skipped row never leaves two tints together. */
    private int zebra;

    /** Draw the charts in first-year dollars, deflated at the plan's expense inflation rate. */
    public PdfExporter todaysDollars(boolean todaysDollars) {
        this.todaysDollars = todaysDollars;
        return this;
    }

    public void exportYearlySummariesToPdf(YearlySummary[] summaries, String filePath) throws IOException {
        exportYearlySummariesToPdf(summaries, null, Path.of(filePath));
    }

    public void exportYearlySummariesToPdf(YearlySummary[] summaries, Path filePath) throws IOException {
        exportYearlySummariesToPdf(summaries, null, filePath);
    }

    public void exportYearlySummariesToPdf(YearlySummary[] summaries, FinancialPlanInputs inputs, String filePath) throws IOException {
        exportYearlySummariesToPdf(summaries, inputs, Path.of(filePath));
    }

    public void exportYearlySummariesToPdf(YearlySummary[] summaries, FinancialPlanInputs inputs, Path filePath) throws IOException {
        exportYearlySummariesToPdf(summaries, inputs, filePath, null);
    }

    /**
     * Writes the report. The narrative pages come from {@code narrative} when one was written, else from the
     * planner's own figures. The document is laid out twice: the first pass learns where each section lands so
     * the contents on page 1 and the "Page x of y" footer can carry real numbers in the second.
     */
    public void exportYearlySummariesToPdf(YearlySummary[] summaries, FinancialPlanInputs inputs, Path filePath,
                                           PdfNarrative narrative) throws IOException {
        if (summaries == null || summaries.length == 0) {
            throw new IllegalArgumentException("Summaries array cannot be null or empty");
        }
        double deflateRate = deflateRate(inputs);
        facts = PlanFacts.of(summaries, deflateRate);
        PdfNarrative text = narrative != null ? narrative : PdfNarrative.fallback(facts, null);
        BufferedImage assets = PlanCharts.assetsChart(summaries, deflateRate);
        BufferedImage cashFlow = PlanCharts.cashFlowChart(summaries, deflateRate);
        BufferedImage estate = PlanCharts.insuredNames(summaries).isEmpty() ? null : PlanCharts.estateChart(summaries, deflateRate);
        Layout first = render(OutputStream.nullOutputStream(), summaries, inputs, text, assets, cashFlow, estate, null);
        try (OutputStream out = Files.newOutputStream(filePath)) {
            render(out, summaries, inputs, text, assets, cashFlow, estate, first);
        }
    }

    /** Where each section starts, by key, and how many pages the document has. */
    record Layout(Map<String, Integer> pages, int totalPages) {}

    /** One line of the contents: a key the page map and the named destination share, a title, and its depth. */
    record Entry(String key, String title, int level) {}

    static final String SEC_SUMMARY = "summary";
    static final String SEC_INPUTS = "inputs";
    static final String SEC_PROJECTIONS = "projections";
    static final String SEC_CASH_FLOW = "cashflow";
    static final String SEC_ESTATE = "estate";
    static final String SEC_ESTATE_ASSUMPTIONS = "estateassumptions";
    static final String SEC_SUMMARY_TABLE = "summarytable";
    static final String SEC_TABLES = "tables";

    private double deflateRate(FinancialPlanInputs inputs) {
        double expenseRate = inputs != null && inputs.percentageRates() != null
                ? inputs.percentageRates().getOrDefault(ItemType.EXPENSE, 0.0) : 0.0;
        return todaysDollars ? expenseRate : 0.0;
    }

    static List<Entry> contents(YearlySummary[] summaries, boolean withInputs, boolean withPolicies) {
        List<Entry> out = new ArrayList<>();
        out.add(new Entry(SEC_SUMMARY, "Executive summary", 0));
        if (withInputs) out.add(new Entry(SEC_INPUTS, "Inputs and assumptions", 0));
        out.add(new Entry(SEC_PROJECTIONS, "Projections", 0));
        out.add(new Entry(SEC_PROJECTIONS, "Assets over time", 1));
        out.add(new Entry(SEC_CASH_FLOW, "Cash flow", 1));
        if (!PlanCharts.insuredNames(summaries).isEmpty()) {
            out.add(new Entry(SEC_ESTATE, "Estate for heirs", 1));
            if (withPolicies) out.add(new Entry(SEC_ESTATE_ASSUMPTIONS, "Estate assumptions", 1));
        }
        out.add(new Entry(SEC_SUMMARY_TABLE, "Summary table", 1));
        out.add(new Entry(SEC_TABLES + 0, "Cash flows and balance sheet", 0));
        int totalPages = (summaries.length + MAX_YEARS_PER_PAGE - 1) / MAX_YEARS_PER_PAGE;
        if (totalPages > 1) {
            for (int i = 0; i < totalPages; i++) {
                int from = summaries[i * MAX_YEARS_PER_PAGE].year();
                int to = summaries[Math.min((i + 1) * MAX_YEARS_PER_PAGE, summaries.length) - 1].year();
                out.add(new Entry(SEC_TABLES + i, "Years " + from + " to " + to, 1));
            }
        }
        return out;
    }

    private Layout render(OutputStream out, YearlySummary[] summaries, FinancialPlanInputs inputs, PdfNarrative text,
                          BufferedImage assetsImage, BufferedImage cashFlowImage, BufferedImage estateImage,
                          Layout known) throws IOException {
        Set<String> allNames = new LinkedHashSet<>();
        for (YearlySummary summary : summaries) {
            if (summary != null && summary.individualSummaries() != null) {
                allNames.addAll(summary.individualSummaries().keySet());
            }
        }
        String prepared = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US));
        Map<String, Integer> pages = new LinkedHashMap<>();
        List<Entry> entries = contents(summaries, inputs != null, inputs != null && !inputs.lifePolicies().isEmpty());

        try (PdfWriter writer = new PdfWriter(out);
             PdfDocument pdf = new PdfDocument(writer);
             Document document = new Document(pdf, PageSize.LETTER.rotate())) {
            regular = PdfFontFactory.createFont("Helvetica");
            bold = PdfFontFactory.createFont("Helvetica-Bold");
            italic = PdfFontFactory.createFont("Helvetica-Oblique");
            header = new HeaderFooterEventHandler(prepared, known == null ? 0 : known.totalPages(), regular, bold, italic);
            pdf.addEventHandler(PdfDocumentEvent.END_PAGE, header);
            document.setMargins(48, 30, 42, 30);
            document.setFont(regular).setFontColor(INK);

            addExecutiveSummary(document, summaries, text, entries, known, pages);

            if (inputs != null) {
                document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
                addInputsAndAssumptionsSection(document, inputs, summaries[0].year(), pages);
            }

            document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
            addProjectionsSection(document, summaries, inputs, text, assetsImage, cashFlowImage, estateImage, pages);
            document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));

            int totalYears = summaries.length;
            int totalPages = (totalYears + MAX_YEARS_PER_PAGE - 1) / MAX_YEARS_PER_PAGE;
            for (int pageIndex = 0; pageIndex < totalPages; pageIndex++) {
                if (pageIndex > 0) document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
                int startIndex = pageIndex * MAX_YEARS_PER_PAGE;
                int endIndex = Math.min(startIndex + MAX_YEARS_PER_PAGE, totalYears);
                YearlySummary[] pageSummaries = Arrays.copyOfRange(summaries, startIndex, endIndex);
                int startYear = pageSummaries[0].year();
                int endYear = pageSummaries[pageSummaries.length - 1].year();
                String titleText = "Cash Flows and Balance Sheet";
                if (totalPages > 1) titleText += ", " + startYear + " to " + endYear;
                document.add(title(titleText));
                mark(document, pages, SEC_TABLES + pageIndex, pageIndex == 0 ? "Cash flows and balance sheet"
                        : "Years " + startYear + " to " + endYear);
                document.add(buildTableForYears(pageSummaries, allNames));
            }
            return new Layout(pages, pdf.getNumberOfPages());
        }
    }

    /**
     * Records the page the last-added element landed on as the start of a section, names it as a destination the
     * contents can link to, adds it to the viewer's bookmarks and to the running header. Call right after the title.
     */
    private void mark(Document document, Map<String, Integer> pages, String key, String title) {
        mark(document, pages, key, title, title);
    }

    /** As {@link #mark(Document, Map, String, String)}, with the running header reading {@code headerLabel}. */
    private void mark(Document document, Map<String, Integer> pages, String key, String title, String headerLabel) {
        PdfDocument pdf = document.getPdfDocument();
        int page = pdf.getNumberOfPages();
        pages.put(key, page);
        pdf.addNamedDestination(key, PdfExplicitDestination.createFit(pdf.getPage(page)).getPdfObject());
        PdfOutline outline = pdf.getOutlines(false).addOutline(title);
        outline.addDestination(PdfDestination.makeDestination(new PdfString(key)));
        header.sections.put(page, headerLabel);
    }

    // ===== Typography =====

    private Paragraph title(String text) {
        return new Paragraph(text).setFont(bold).setFontSize(19).setFontColor(INK)
                .setBorderBottom(new SolidBorder(PRIMARY_COLOR, 1.2f)).setPaddingBottom(5)
                .setMarginTop(0).setMarginBottom(10);
    }

    private Paragraph subtitle(String text) {
        return new Paragraph(text).setFont(regular).setFontSize(10).setFontColor(INK_2).setMultipliedLeading(1.3f)
                .setMarginTop(0).setMarginBottom(10);
    }

    /** The chart page's reading, one line in ink under the noun title. */
    private Paragraph insight(String text) {
        return new Paragraph(text).setFont(bold).setFontSize(12.5f).setFontColor(INK).setMultipliedLeading(1.2f)
                .setMarginTop(0).setMarginBottom(4);
    }

    /** A key to the chart's marks, set in type under the image so it prints at its real size. */
    private Paragraph legend(List<PlanCharts.Key> keys) {
        Paragraph p = new Paragraph().setFontSize(9).setFontColor(INK_2).setMarginTop(2).setMarginBottom(0)
                .setTextAlignment(TextAlignment.CENTER);
        boolean firstKey = true;
        for (PlanCharts.Key k : keys) {
            if (!firstKey) p.add(new Text("\u00a0\u00a0\u00a0\u00a0\u00a0"));
            firstKey = false;
            DeviceRgb c = rgb(k.color());
            switch (k.style()) {
                case SWATCH -> p.add(new Text("\u00a0\u00a0\u00a0\u00a0").setBackgroundColor(c));
                case LINE -> p.add(new Text("\u2014\u2014").setFont(bold).setFontColor(c));
                case DASH -> p.add(new Text("\u2013 \u2013 \u2013").setFont(bold).setFontColor(c));
            }
            p.add(new Text("\u00a0" + k.name()));
        }
        return p;
    }

    /** The colour as printed on white, its transparency blended in. */
    static DeviceRgb rgb(java.awt.Color c) {
        double a = c.getAlpha() / 255.0;
        return new DeviceRgb((int) Math.round(255 + (c.getRed() - 255) * a), (int) Math.round(255 + (c.getGreen() - 255) * a),
                (int) Math.round(255 + (c.getBlue() - 255) * a));
    }

    private Paragraph subsection(String text) {
        return new Paragraph(text).setFont(bold).setFontSize(11.5f).setFontColor(SUBSECTION_COLOR)
                .setMarginTop(14).setMarginBottom(5);
    }

    private Paragraph note(String text) {
        return new Paragraph(text).setFont(regular).setFontSize(8.5f).setFontColor(INK_2).setMultipliedLeading(1.25f)
                .setMarginTop(4).setMarginBottom(0);
    }

    // ===== The one table style =====

    private Table table(float[] widths, float widthPercent, float fontSize) {
        Table t = new Table(UnitValue.createPercentArray(widths));
        t.setWidth(UnitValue.createPercentValue(widthPercent));
        t.setFontSize(fontSize);
        t.setBorder(Border.NO_BORDER);
        zebra = 0;
        return t;
    }

    private Cell th(String text, TextAlignment align) {
        return new Cell().add(new Paragraph(text).setFont(bold).setMultipliedLeading(1.1f))
                .setBackgroundColor(PRIMARY_COLOR).setFontColor(ColorConstants.WHITE)
                .setTextAlignment(align).setBorder(Border.NO_BORDER)
                .setPaddingTop(5).setPaddingBottom(5).setPaddingLeft(6).setPaddingRight(6);
    }

    private void headers(Table t, String[] labels, TextAlignment[] aligns) {
        for (int i = 0; i < labels.length; i++) t.addHeaderCell(th(labels[i], aligns[i]));
    }

    /** A body cell: hairline below, the row's tint, bold on a total row. */
    private Cell td(String text, TextAlignment align, boolean tinted, boolean total) {
        Paragraph p = new Paragraph(text == null ? "" : text).setMultipliedLeading(1.15f);
        if (total) p.setFont(bold);
        Cell c = new Cell().add(p).setTextAlignment(align).setBorder(Border.NO_BORDER)
                .setBorderBottom(new SolidBorder(BORDER_COLOR, 0.4f))
                .setPaddingTop(4).setPaddingBottom(4).setPaddingLeft(6).setPaddingRight(6);
        if (total) {
            c.setBackgroundColor(TOTAL_ROW_COLOR).setBorderTop(new SolidBorder(SUBSECTION_COLOR, 0.6f));
        } else if (tinted) {
            c.setBackgroundColor(ROW_ALTERNATE_COLOR);
        }
        return c;
    }

    /** One body row in the running zebra, right-aligning the columns {@code aligns} says. */
    private void row(Table t, TextAlignment[] aligns, String... values) {
        boolean tinted = zebra++ % 2 == 1;
        for (int i = 0; i < values.length; i++) t.addCell(td(values[i], aligns[i], tinted, false));
    }

    private void totalRow(Table t, TextAlignment[] aligns, String... values) {
        for (int i = 0; i < values.length; i++) t.addCell(td(values[i], aligns[i], false, true));
        zebra = 0;
    }

    /** A row naming a group of the rows under it, across every column. */
    private void groupRow(Table t, int columns, String label) {
        t.addCell(new Cell(1, columns).add(new Paragraph(label).setFont(bold).setFontColor(SUBSECTION_COLOR))
                .setBackgroundColor(GROUP_ROW_COLOR).setBorder(Border.NO_BORDER)
                .setBorderBottom(new SolidBorder(BORDER_COLOR, 0.4f))
                .setPaddingTop(4).setPaddingBottom(4).setPaddingLeft(6));
        zebra = 0;
    }

    private static TextAlignment[] aligns(String spec) {
        TextAlignment[] out = new TextAlignment[spec.length()];
        for (int i = 0; i < spec.length(); i++) out[i] = spec.charAt(i) == 'r' ? TextAlignment.RIGHT : TextAlignment.LEFT;
        return out;
    }

    // ===== Executive summary =====

    private void addExecutiveSummary(Document document, YearlySummary[] summaries, PdfNarrative text,
                                     List<Entry> entries, Layout known, Map<String, Integer> pages) {
        int firstYear = summaries[0].year();
        int lastYear = summaries[summaries.length - 1].year();

        document.add(title("Executive Summary"));
        mark(document, pages, SEC_SUMMARY, "Executive summary");
        String basis = todaysDollars ? firstYear + " dollars" : "nominal dollars";
        document.add(subtitle(String.format("Projection %d to %d, in %s.", firstYear, lastYear, basis)));

        Table columns = new Table(UnitValue.createPercentArray(new float[] {62, 38})).useAllAvailableWidth();
        columns.setBorder(Border.NO_BORDER);

        Cell left = new Cell().setBorder(Border.NO_BORDER).setPaddingRight(24).setPaddingLeft(0);
        if (text.headline() != null && !text.headline().isBlank()) {
            left.add(new Paragraph(text.headline()).setFont(bold).setFontSize(14).setFontColor(PRIMARY_COLOR)
                    .setMultipliedLeading(1.2f).setMarginBottom(12));
        }
        for (String para : text.summary()) {
            left.add(new Paragraph(para).setFontSize(10).setMultipliedLeading(1.35f).setMarginBottom(7)
                    .setTextAlignment(TextAlignment.JUSTIFIED));
        }
        if (!text.fromModel()) {
            String why = text.note() == null || text.note().isBlank() ? "" : " (" + text.note() + ")";
            left.add(new Paragraph("The written summary was not generated" + why
                    + ". This page is the planner's own description of its figures.")
                    .setFont(italic).setFontSize(8.5f).setFontColor(INK_2).setMarginTop(10));
        }
        columns.addCell(left);

        Cell right = new Cell().setBorder(Border.NO_BORDER).setPaddingLeft(4);
        right.add(sideHeading("Key figures"));
        Table figures = new Table(UnitValue.createPercentArray(new float[] {60, 40})).useAllAvailableWidth()
                .setMarginBottom(12);
        int row = 0;
        List<PdfNarrative.KeyFigure> shown = text.keyFigures().size() > MAX_KEY_FIGURES
                ? text.keyFigures().subList(0, MAX_KEY_FIGURES) : text.keyFigures();
        for (PdfNarrative.KeyFigure f : shown) {
            DeviceRgb bg = row++ % 2 == 0 ? ROW_ALTERNATE_COLOR : new DeviceRgb(255, 255, 255);
            Cell label = new Cell().setBorder(Border.NO_BORDER).setBackgroundColor(bg).setPaddingTop(3).setPaddingBottom(3)
                    .setPaddingLeft(7).setPaddingRight(4);
            label.add(new Paragraph(f.label()).setFontSize(9).setMultipliedLeading(1.1f));
            if (f.note() != null && !f.note().isBlank()) {
                label.add(new Paragraph(f.note()).setFontSize(7.5f).setFontColor(INK_2).setMultipliedLeading(1.1f).setMarginTop(0));
            }
            figures.addCell(label);
            figures.addCell(new Cell().setBorder(Border.NO_BORDER).setBackgroundColor(bg).setPaddingTop(3).setPaddingBottom(3)
                    .setPaddingRight(7).setVerticalAlignment(VerticalAlignment.MIDDLE)
                    .add(new Paragraph(f.value()).setFont(bold).setFontSize(11).setTextAlignment(TextAlignment.RIGHT)));
        }
        right.add(figures);

        right.add(sideHeading("Contents"));
        Table toc = new Table(UnitValue.createPercentArray(new float[] {86, 14})).useAllAvailableWidth();
        for (Entry e : entries) {
            Integer page = known == null ? null : known.pages().get(e.key());
            String num = page == null ? "-" : Integer.toString(page);
            Link link = new Link(e.title(), PdfAction.createGoTo(e.key()));
            float size = e.level() == 0 ? 9.5f : 8.5f;
            Paragraph t = new Paragraph().add(link).setFontSize(size)
                    .setFontColor(e.level() == 0 ? INK : INK_2)
                    .setPaddingLeft(e.level() * 12).setMultipliedLeading(1.05f);
            if (e.level() == 0) t.setFont(bold);
            float top = e.level() == 0 ? 3 : 1.5f;
            toc.addCell(new Cell().setBorder(Border.NO_BORDER).setBorderBottom(new SolidBorder(BORDER_COLOR, 0.4f))
                    .setPaddingTop(top).setPaddingBottom(1.5f).add(t));
            toc.addCell(new Cell().setBorder(Border.NO_BORDER).setBorderBottom(new SolidBorder(BORDER_COLOR, 0.4f))
                    .setPaddingTop(top).setPaddingBottom(1.5f)
                    .add(new Paragraph().add(new Link(num, PdfAction.createGoTo(e.key()))).setFontSize(size)
                            .setTextAlignment(TextAlignment.RIGHT).setFontColor(INK_2).setMultipliedLeading(1.05f)));
        }
        right.add(toc);
        columns.addCell(right);
        document.add(columns);
    }

    private Paragraph sideHeading(String text) {
        return new Paragraph(text).setFont(bold).setFontSize(10.5f).setFontColor(SUBSECTION_COLOR)
                .setBorderBottom(new SolidBorder(SUBSECTION_COLOR, 1)).setPaddingBottom(2).setMarginBottom(4).setMarginTop(0);
    }

    // ===== Inputs and assumptions =====

    /** A rate row of the assumptions table: the plan's rate for one item type, in plain words. */
    private record RateRow(ItemType type, String group, String label, String note) {}

    private static final List<RateRow> RATE_ROWS = List.of(
            new RateRow(ItemType.NON_QUALIFIED, "Growth of assets", "Taxable accounts", "Brokerage and other non-qualified investments"),
            new RateRow(ItemType.QUALIFIED, "Growth of assets", "Retirement accounts", "401(k), IRA and other pre-tax accounts"),
            new RateRow(ItemType.ROTH, "Growth of assets", "Roth accounts", "Roth IRA and Roth 401(k)"),
            new RateRow(ItemType.CASH, "Growth of assets", "Cash", "Checking, savings and money market"),
            new RateRow(ItemType.REAL_ESTATE, "Growth of assets", "Real estate", "Property value"),
            new RateRow(ItemType.LIFE_INSURANCE_CASH, "Growth of assets", "Life insurance cash value", "Policies without an illustration loaded"),
            new RateRow(ItemType.INCOME, "Yearly increases", "Wages", "Each income entry, year on year"),
            new RateRow(ItemType.EXPENSE, "Yearly increases", "Living expenses", "Each expense entry; also the inflation behind charts in today's dollars"),
            new RateRow(ItemType.HEALTH_PREMIUM, "Yearly increases", "Health premiums", "Pre-Medicare cover and Medicare plan premiums"),
            new RateRow(ItemType.SOCIAL_SECURITY_BENEFITS, "Yearly increases", "Social Security", "Cost-of-living adjustment on benefits"),
            new RateRow(ItemType.QUALIFIED_CONTRIBUTION, "Yearly increases", "Pre-tax contributions", "401(k) and IRA contribution entries"),
            new RateRow(ItemType.ROTH_CONTRIBUTION, "Yearly increases", "Roth contributions", "Roth contribution entries"),
            new RateRow(ItemType.ONE_OFF_PROCEEDS, "Yearly increases", "One-off proceeds", "Lump sums set as entries"),
            new RateRow(ItemType.MORTGAGE, "Borrowing", "Mortgage interest", "On the outstanding balance"),
            new RateRow(ItemType.MORTGAGE_REPAYMENT, "Borrowing", "Extra mortgage payments", "Extra principal entries, year on year"));

    private void addInputsAndAssumptionsSection(Document document, FinancialPlanInputs inputs, int firstYear,
                                                Map<String, Integer> pages) {
        document.add(title("Inputs and Assumptions"));
        mark(document, pages, SEC_INPUTS, "Inputs and assumptions");
        document.add(subtitle("The people, entries and yearly rates the projection is built from. Amounts are in dollars "
                + "of the year they apply to."));

        if (!inputs.persons().isEmpty()) {
            document.add(subsection("People"));
            Table t = table(new float[] {2f, 1f, 1f}, 40, 9);
            TextAlignment[] a = aligns("lrr");
            headers(t, new String[] {"Name", "Born", "Age in " + firstYear}, a);
            for (Person person : inputs.persons()) {
                row(t, a, person.name(), String.valueOf(person.yearOfBirth()), String.valueOf(person.getAgeInYear(firstYear)));
            }
            document.add(t);
        }

        List<FinancialEntry> income = filterEntriesByTypes(inputs.entries(), ItemType.INCOME, ItemType.ONE_OFF_PROCEEDS);
        if (!income.isEmpty()) {
            document.add(subsection("Income"));
            document.add(entriesTable(income, "Source", true));
        }

        List<FinancialEntry> expenses = filterEntriesByTypes(inputs.entries(), ItemType.EXPENSE);
        if (!expenses.isEmpty()) {
            document.add(subsection("Expenses"));
            document.add(entriesTable(expenses, "Description", false));
        }

        List<FinancialEntry> assets = filterEntriesByTypes(inputs.entries(),
                ItemType.QUALIFIED, ItemType.NON_QUALIFIED, ItemType.ROTH, ItemType.CASH, ItemType.REAL_ESTATE,
                ItemType.LIFE_INSURANCE_CASH);
        if (!assets.isEmpty()) {
            document.add(subsection("Assets"));
            document.add(assetsTable(assets, firstYear));
            document.add(note("Balances from the finance aggregator are its latest reads, each dated in the As of column and "
                    + "grown at its rate to 31 December " + firstYear + ", which is the figure the projection starts from. "
                    + "A dash is a hand-entered figure."));
        }

        List<FinancialEntry> mortgage = filterEntriesByTypes(inputs.entries(), ItemType.MORTGAGE, ItemType.MORTGAGE_REPAYMENT);
        if (!mortgage.isEmpty()) {
            document.add(subsection("Mortgage"));
            Table t = table(new float[] {1.2f, 2.6f, 1.3f, 1.3f, 0.8f, 0.8f}, 75, 9);
            TextAlignment[] a = aligns("llrrrr");
            headers(t, new String[] {"Person", "Loan", "Balance", "Annual payment", "From", "To"}, a);
            for (FinancialEntry e : mortgage) {
                boolean isMortgage = e.item() == ItemType.MORTGAGE;
                row(t, a, dash(e.name()), (isMortgage ? "" : "Extra principal, ") + dash(e.description()),
                        formatCurrency(e.value()), isMortgage ? formatCurrency(e.annualPayment()) : "-",
                        String.valueOf(e.startYear()), String.valueOf(e.endYear()));
            }
            document.add(t);
        }

        List<FinancialEntry> ss = filterEntriesByTypes(inputs.entries(), ItemType.SOCIAL_SECURITY_BENEFITS);
        if (!ss.isEmpty()) {
            document.add(subsection("Social Security Benefits"));
            document.add(entriesTable(ss, "Description", false));
        }

        List<FinancialEntry> contributions = filterEntriesByTypes(inputs.entries(),
                ItemType.ROTH_CONTRIBUTION, ItemType.QUALIFIED_CONTRIBUTION);
        if (!contributions.isEmpty()) {
            document.add(subsection("Contributions"));
            document.add(entriesTable(contributions, "Description", true));
        }

        if (!inputs.percentageRates().isEmpty()) {
            document.add(subsection("Rate Assumptions"));
            document.add(ratesTable(inputs.percentageRates()));
        }

        document.add(subsection("How Taxes Are Figured"));
        String[] lines = {
                "Federal and state income tax on each year's taxable income, at the brackets and standard deduction of the "
                        + "filing status and state of residence.",
                "Social Security and Medicare payroll taxes on wages.",
                "Capital gains tax on the gain in withdrawals from taxable accounts.",
                "Required minimum distributions from retirement accounts from age 73, taxed as income."
        };
        for (String line : lines) {
            document.add(new Paragraph("•  " + line).setFontSize(9).setMultipliedLeading(1.3f).setMarginBottom(2));
        }
    }

    /** Person, description, annual amount and years, with the item type shown where the rows mix types. */
    private Table entriesTable(List<FinancialEntry> entries, String descriptionHeader, boolean withType) {
        Table t = withType ? table(new float[] {1.2f, 1.6f, 2.6f, 1.3f, 0.8f, 0.8f}, 80, 9)
                : table(new float[] {1.2f, 3.4f, 1.4f, 0.8f, 0.8f}, 70, 9);
        TextAlignment[] a = aligns(withType ? "lllrrr" : "llrrr");
        headers(t, withType ? new String[] {"Person", "Type", descriptionHeader, "Annual amount", "From", "To"}
                : new String[] {"Person", descriptionHeader, "Annual amount", "From", "To"}, a);
        for (FinancialEntry e : entries) {
            if (withType) {
                row(t, a, dash(e.name()), formatItemType(e.item()), dash(e.description()), formatCurrency(e.value()),
                        String.valueOf(e.startYear()), String.valueOf(e.endYear()));
            } else {
                row(t, a, dash(e.name()), dash(e.description()), formatCurrency(e.value()),
                        String.valueOf(e.startYear()), String.valueOf(e.endYear()));
            }
        }
        return t;
    }

    private static final List<ItemType> ASSET_ORDER = List.of(ItemType.CASH, ItemType.NON_QUALIFIED, ItemType.QUALIFIED,
            ItemType.ROTH, ItemType.LIFE_INSURANCE_CASH, ItemType.REAL_ESTATE);

    /** Balances by person, then kind, largest first; the capture date in its own column; a total at the foot. */
    private Table assetsTable(List<FinancialEntry> assets, int firstYear) {
        List<FinancialEntry> sorted = new ArrayList<>(assets);
        sorted.sort(Comparator.comparing((FinancialEntry e) -> e.name() == null ? "" : e.name())
                .thenComparingInt(e -> ASSET_ORDER.indexOf(e.item()))
                .thenComparing(Comparator.comparingInt(FinancialEntry::value).reversed()));
        int lastEnd = 0;
        for (FinancialEntry e : assets) lastEnd = Math.max(lastEnd, e.endYear());

        Table t = table(new float[] {1.1f, 3.4f, 1.6f, 1.3f, 1.2f}, 100, 9);
        TextAlignment[] a = aligns("lllrr");
        headers(t, new String[] {"Person", "Account", "Type", "Balance", "As of"}, a);
        Map<String, Integer> smallCount = new LinkedHashMap<>();
        for (FinancialEntry e : sorted) if (isSmall(e)) smallCount.merge(dash(e.name()), 1, Integer::sum);
        double total = 0;
        Map<String, Double> folded = new LinkedHashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            FinancialEntry e = sorted.get(i);
            String person = dash(e.name());
            total += e.value();
            if (isSmall(e) && smallCount.get(person) >= 2) {
                folded.merge(person, (double) e.value(), Double::sum);
            } else {
                String account = dash(e.description());
                if (e.startYear() > firstYear) account += " (from " + e.startYear() + ")";
                if (e.endYear() < lastEnd) account += " (to " + e.endYear() + ")";
                row(t, a, person, account, formatItemType(e.item()), formatCurrency(e.value()), asOf(e.asOf()));
            }
            boolean personEnds = i == sorted.size() - 1 || !dash(sorted.get(i + 1).name()).equals(person);
            if (personEnds && folded.containsKey(person)) {
                row(t, a, person, "Other small accounts (" + smallCount.get(person) + ")", "Under " + formatCurrency(SMALL_BALANCE) + " each",
                        formatCurrency(folded.get(person)), "-");
            }
        }
        totalRow(t, a, "Total", "", "", formatCurrency(total), "");
        return t;
    }

    /** Balances under this fold into one line per person on the inputs page. */
    static final int SMALL_BALANCE = 1_000;

    private static boolean isSmall(FinancialEntry e) {
        return Math.abs(e.value()) < SMALL_BALANCE;
    }

    private static String asOf(String iso) {
        if (iso == null || iso.isBlank()) return "-";
        try {
            return LocalDate.parse(iso).format(AS_OF);
        } catch (RuntimeException e) {
            return iso;
        }
    }

    private Table ratesTable(Map<ItemType, Double> rates) {
        Table t = table(new float[] {2.2f, 0.9f, 4.4f}, 85, 9);
        TextAlignment[] a = aligns("lrl");
        headers(t, new String[] {"Assumption", "Per year", "Applies to"}, a);
        Set<ItemType> shown = new LinkedHashSet<>();
        String group = null;
        for (RateRow r : RATE_ROWS) {
            Double v = rates.get(r.type());
            if (v == null) continue;
            if (r.type() == ItemType.MORTGAGE_REPAYMENT && v == 0) { shown.add(r.type()); continue; }
            if (!r.group().equals(group)) {
                group = r.group();
                groupRow(t, 3, group);
            }
            row(t, a, r.label(), pct(v), r.note());
            shown.add(r.type());
        }
        boolean other = false;
        for (Map.Entry<ItemType, Double> e : rates.entrySet()) {
            if (shown.contains(e.getKey()) || e.getValue() == null) continue;
            if (!other) { groupRow(t, 3, "Other"); other = true; }
            row(t, a, humanize(e.getKey().name()), pct(e.getValue()), "");
        }
        return t;
    }

    static String pct(double v) {
        String s = String.format(Locale.US, "%.2f", v);
        s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + "%";
    }

    private static String humanize(String enumName) {
        String s = enumName.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String dash(String s) {
        return s == null || s.isBlank() ? "-" : s;
    }

    // ===== Projections: the chart pages and the summary table =====

    private void addProjectionsSection(Document document, YearlySummary[] summaries, FinancialPlanInputs inputs,
                                       PdfNarrative text, BufferedImage assetsImage, BufferedImage cashFlowImage,
                                       BufferedImage estateImage, Map<String, Integer> pages) throws IOException {
        YearlySummary first = summaries[0];
        YearlySummary last = summaries[summaries.length - 1];
        double deflateRate = deflateRate(inputs);
        double lastDeflator = PlanCharts.deflator(deflateRate, first.year(), last.year());
        String dollars = PlanCharts.dollars(deflateRate, first.year());
        String dollarsNote = deflateRate > 0
                ? String.format("Charts are in %d dollars: later years are brought back at the %s a year the plan uses "
                        + "for living expenses. The tables that follow stay in nominal dollars.", first.year(), pct(deflateRate))
                : "Charts and tables are in nominal dollars, the amounts of each year as the plan's rates compound "
                        + "them, not adjusted for inflation.";

        document.add(title("Assets Over Time"));
        mark(document, pages, SEC_PROJECTIONS, "Projections", "Assets over time");
        document.add(insight(facts.assetsInsight()));
        document.add(subtitle(String.format("Net worth %s in %d and %s in %d. ", PlanCharts.money(first.netWorth()), first.year(),
                PlanCharts.money(last.netWorth() / lastDeflator), last.year()) + dollarsNote));
        document.add(fit(toImage(assetsImage), text.assetsChart() != null ? 300 : 360));
        document.add(legend(PlanCharts.assetsKeys(summaries)));
        chartNote(document, text.assetsChart(), "Assets by type at year end, " + dollars + ". Each band is one kind of "
                + "account; the top of the stack is total assets. Hairlines mark the events that shape the curve.");
        document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));

        document.add(title("Cash Flow"));
        mark(document, pages, SEC_CASH_FLOW, "Cash flow");
        document.add(insight(facts.cashFlowInsight()));
        document.add(subtitle("What each year costs, and the wages and Social Security that pay for it, " + dollars + "."));
        document.add(fit(toImage(cashFlowImage), text.cashFlowChart() != null ? 310 : 360));
        document.add(legend(PlanCharts.cashFlowKeys(summaries)));
        chartNote(document, text.cashFlowChart(), "Bars are what the year costs; the line is what wages and Social Security bring in. "
                + "Where the bars rise above the line, withdrawals from the accounts cover the difference; "
                + "a shaded year could not be covered at all.");
        document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));

        if (estateImage != null) {
            YearlySummary[] window = PlanCharts.estateWindow(summaries);
            int windowEnd = window[window.length - 1].year();
            boolean withPolicies = inputs != null && !inputs.lifePolicies().isEmpty();
            document.add(title("Estate for Heirs"));
            mark(document, pages, SEC_ESTATE, "Estate for heirs");
            if (facts.estateInsight() != null) document.add(insight(facts.estateInsight()));
            document.add(subtitle(String.format("Net worth, and what the heirs would inherit if both insured people died that "
                    + "year, %d to %d, %s. The chart stops at %d years: by then the policies add little to net worth.",
                    first.year(), windowEnd, dollars, PlanCharts.ESTATE_YEARS)));
            document.add(fit(toImage(estateImage), text.estateChart() != null ? 308 : 360));
            document.add(legend(PlanCharts.estateKeys(summaries)));
            chartNote(document, text.estateChart(), "Above, the dark line is the household's net worth and the blue line the "
                    + "estate: net worth less the cash value of the policies on both lives, plus every death benefit. Below, "
                    + "what the policies on each life add. " + (withPolicies ? "The next page states the assumptions." : ""));
            document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
            if (withPolicies) {
                addEstateAssumptions(document, inputs, summaries, pages);
                document.add(new AreaBreak(AreaBreakType.NEXT_PAGE));
            }
        }

        document.add(title("Summary Table"));
        mark(document, pages, SEC_SUMMARY_TABLE, "Summary table");
        if (text.tables() != null) {
            document.add(subtitle(text.tables()));
        } else {
            document.add(subtitle("Net worth, each kind of asset and the mortgage at five-year intervals, in nominal dollars. "
                    + "The pages that follow show every year."));
        }
        document.add(summaryTable(summaries));
    }

    /** The rule and the tax treatment as prose, the policies as a table, then what the figure leaves out. */
    private void addEstateAssumptions(Document document, FinancialPlanInputs inputs, YearlySummary[] summaries,
                                      Map<String, Integer> pages) {
        document.add(title("Estate for Heirs: Assumptions"));
        mark(document, pages, SEC_ESTATE_ASSUMPTIONS, "Estate assumptions");
        List<String> rules = LifeAssumptions.rules();
        for (String line : rules.subList(0, 2)) document.add(prose(line));
        document.add(subsection("Policies"));
        Table t = table(new float[] {1.6f, 1f, 0.9f, 1.3f, 1.1f, 4.2f}, 100, 9);
        TextAlignment[] a = aligns("lllrrl");
        headers(t, new String[] {"Policy", "Insured", "Kind", "Death benefit", "Years", "Basis"}, a);
        for (LifeAssumptions.Row r : LifeAssumptions.rows(inputs.lifePolicies(), summaries)) {
            row(t, a, r.policy(), r.insured(), r.kind(), r.cover(), r.years(), r.basis());
        }
        document.add(t.setMarginBottom(12));
        document.add(prose(rules.get(2)));
    }

    private Paragraph prose(String text) {
        return new Paragraph(text).setFontSize(10).setMultipliedLeading(1.35f).setMarginBottom(8)
                .setMaxWidth(700).setTextAlignment(TextAlignment.JUSTIFIED);
    }

    private Table summaryTable(YearlySummary[] summaries) {
        List<YearlySummary> years = new ArrayList<>();
        int startYear = summaries[0].year();
        for (YearlySummary s : summaries) if ((s.year() - startYear) % 5 == 0) years.add(s);
        YearlySummary lastSummary = summaries[summaries.length - 1];
        if (!years.contains(lastSummary)) years.add(lastSummary);

        int columnCount = 1 + years.size();
        float[] widths = new float[columnCount];
        widths[0] = 3f;
        for (int i = 1; i < columnCount; i++) widths[i] = 1f;
        Table table = table(widths, 100, 7.5f);
        table.addHeaderCell(th("Nominal dollars", TextAlignment.LEFT));
        for (YearlySummary s : years) {
            table.addHeaderCell(th(s.year() + "\n+" + (s.year() - startYear) + " yrs", TextAlignment.RIGHT));
        }
        Set<String> names = new LinkedHashSet<>();
        for (YearlySummary s : summaries) if (s != null && s.individualSummaries() != null) names.addAll(s.individualSummaries().keySet());
        YearlySummary[] shown = years.toArray(new YearlySummary[0]);
        for (String name : names) addAgeRow(table, name, shown);

        addSummaryRow(table, "NET WORTH", years, YearlySummary::netWorth);
        addSectionHeader(table, "ASSETS", columnCount);
        addDataRow(table, "Retirement accounts (qualified)", years, YearlySummary::qualifiedAssets);
        addDataRow(table, "Taxable accounts (non-qualified)", years, YearlySummary::nonQualifiedAssets);
        addDataRow(table, "Roth accounts", years, YearlySummary::rothAssets);
        addDataRow(table, "Cash", years, YearlySummary::cash);
        addDataRow(table, "Real estate", years, YearlySummary::realEstate);
        addDataRow(table, "Life insurance cash value", years, YearlySummary::lifeInsuranceCash);
        addSummaryRow(table, "TOTAL ASSETS", years, YearlySummary::totalAssets);
        addSectionHeader(table, "LIABILITIES", columnCount);
        addDataRow(table, "Mortgage balance", years, YearlySummary::mortgageBalance);
        addSummaryRow(table, "TOTAL LIABILITIES", years, YearlySummary::mortgageBalance);
        List<String> insured = PlanCharts.insuredNames(summaries);
        if (!insured.isEmpty()) {
            addSectionHeader(table, "ESTATE IF BOTH DIE THAT YEAR", columnCount);
            for (String name : insured) addDataRow(table, "Death benefit in force, " + name, years, y -> y.deathBenefit(name));
            addDataRow(table, "Less insured cash value", years, YearlySummary::totalInsuredCashValue);
            addSummaryRow(table, "ESTATE FOR HEIRS", years, YearlySummary::estateNetWorth);
        }
        return table;
    }

    /** The model's reading of the chart above a one-line key to its marks; the key alone when there is no reading. */
    private void chartNote(Document document, String reading, String key) {
        if (reading != null && !reading.isBlank()) {
            document.add(new Paragraph(reading).setFontSize(10).setMultipliedLeading(1.35f).setMarginTop(8)
                    .setTextAlignment(TextAlignment.JUSTIFIED));
            document.add(note(key));
        } else {
            document.add(new Paragraph(key).setFontSize(9).setFontColor(INK_2).setMultipliedLeading(1.3f).setMarginTop(8));
        }
    }

    /** Caps the chart's height so its note fits on the same page; width stays within the margins. */
    private static Image fit(Image image, float maxHeight) {
        image.setAutoScale(false);
        image.scaleToFit(CONTENT_WIDTH, maxHeight);
        return image;
    }

    private Image toImage(BufferedImage image) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, "png", baos);
        Image out = new Image(ImageDataFactory.create(baos.toByteArray()));
        out.setHorizontalAlignment(HorizontalAlignment.CENTER);
        out.setAutoScale(true);
        return out;
    }

    // ===== Yearly tables =====

    private Table buildTableForYears(YearlySummary[] summaries, Set<String> allNames) {
        int columnCount = 1 + summaries.length;
        float[] widths = new float[columnCount];
        widths[0] = 3f;
        for (int i = 1; i < columnCount; i++) widths[i] = 1f;
        Table table = table(widths, 100, 7.5f);
        table.addHeaderCell(th("Nominal dollars", TextAlignment.LEFT));
        for (YearlySummary s : summaries) table.addHeaderCell(th(String.valueOf(s.year()), TextAlignment.RIGHT));
        List<YearlySummary> years = Arrays.asList(summaries);

        for (String name : allNames) addAgeRow(table, name, summaries);

        addSectionHeader(table, "CASH INFLOWS", columnCount);
        addTotalRow(table, "Total income", years, YearlySummary::totalIncome);
        for (String name : allNames) addIndividualRow(table, name + " income", summaries, name, IndividualYearlySummary::income);
        addTotalRow(table, "Total RMD withdrawals", years, YearlySummary::rmdWithdrawals);
        for (String name : allNames) addIndividualRow(table, name + " RMD withdrawals", summaries, name, IndividualYearlySummary::rmdWithdrawals);
        addTotalRow(table, "Total qualified withdrawals", years, YearlySummary::qualifiedWithdrawals);
        for (String name : allNames) addIndividualRow(table, name + " qualified withdrawals", summaries, name, IndividualYearlySummary::qualifiedWithdrawals);
        addTotalRow(table, "Total non-qualified withdrawals", years, YearlySummary::nonQualifiedWithdrawals);
        for (String name : allNames) addIndividualRow(table, name + " non-qualified withdrawals", summaries, name, IndividualYearlySummary::nonQualifiedWithdrawals);
        addTotalRow(table, "Total Roth withdrawals", years, YearlySummary::rothWithdrawals);
        for (String name : allNames) addIndividualRow(table, name + " Roth withdrawals", summaries, name, IndividualYearlySummary::rothWithdrawals);
        addTotalRow(table, "Total cash withdrawals", years, YearlySummary::cashWithdrawals);
        for (String name : allNames) addIndividualRow(table, name + " cash withdrawals", summaries, name, IndividualYearlySummary::cashWithdrawals);
        addTotalRow(table, "Total Social Security benefits", years, YearlySummary::totalSocialSecurity);
        for (String name : allNames) addIndividualRow(table, name + " Social Security benefits", summaries, name, IndividualYearlySummary::socialSecurityBenefits);
        addTotalRow(table, "Total one-off proceeds", years, YearlySummary::oneOffProceeds);
        for (String name : allNames) addIndividualRow(table, name + " one-off proceeds", summaries, name, IndividualYearlySummary::oneOffProceeds);
        addSummaryRow(table, "TOTAL CASH INFLOWS", years, YearlySummary::totalCashInflows);

        addSectionHeader(table, "CASH OUTFLOWS", columnCount);
        addTotalRow(table, "Total expenses", years, YearlySummary::totalExpenses);
        addTotalRow(table, "Total Roth contributions", years, YearlySummary::rothContributions);
        for (String name : allNames) addIndividualRow(table, name + " Roth contributions", summaries, name, IndividualYearlySummary::rothContributions);
        addTotalRow(table, "Total qualified contributions", years, YearlySummary::qualifiedContributions);
        for (String name : allNames) addIndividualRow(table, name + " qualified contributions", summaries, name, IndividualYearlySummary::qualifiedContributions);
        addTotalRow(table, "Total non-qualified contributions", years, YearlySummary::nonQualifiedContributions);
        for (String name : allNames) addIndividualRow(table, name + " non-qualified contributions", summaries, name, IndividualYearlySummary::nonQualifiedContributions);
        addTotalRow(table, "Total taxes", years, YearlySummary::totalTaxes);
        addDataRow(table, "Federal income tax", years, YearlySummary::federalIncomeTax);
        addDataRow(table, "State income tax", years, YearlySummary::stateIncomeTax);
        addDataRow(table, "Capital gains tax", years, YearlySummary::capitalGainsTax);
        addDataRow(table, "Social Security tax", years, YearlySummary::socialSecurityTax);
        addDataRow(table, "Medicare tax", years, YearlySummary::medicareTax);
        addTotalRow(table, "Total mortgage payments", years, s -> s.mortgagePayment() + s.mortgageRepayment());
        addDataRow(table, "Mortgage payment", years, YearlySummary::mortgagePayment);
        addDataRow(table, "  of which interest", years, YearlySummary::mortgageInterest);
        addDataRow(table, "  of which principal", years, YearlySummary::mortgagePrincipal);
        addDataRow(table, "Extra principal", years, YearlySummary::mortgageRepayment);
        addDataRow(table, "Health premiums", years, YearlySummary::healthPremiums);
        addDataRow(table, "  of which IRMAA", years, YearlySummary::irmaaSurcharge);
        addSummaryRow(table, "TOTAL CASH OUTFLOWS", years, YearlySummary::totalCashOutflows);
        addDataRow(table, "Shortfall", years, YearlySummary::deficit);

        addSectionHeader(table, "ASSETS", columnCount);
        addTotalRow(table, "Total retirement accounts (qualified)", years, YearlySummary::qualifiedAssets);
        for (String name : allNames) addIndividualRow(table, name + " retirement accounts", summaries, name, IndividualYearlySummary::qualifiedAssets);
        addTotalRow(table, "Total taxable accounts (non-qualified)", years, YearlySummary::nonQualifiedAssets);
        for (String name : allNames) addIndividualRow(table, name + " taxable accounts", summaries, name, IndividualYearlySummary::nonQualifiedAssets);
        addTotalRow(table, "Total Roth accounts", years, YearlySummary::rothAssets);
        for (String name : allNames) addIndividualRow(table, name + " Roth accounts", summaries, name, IndividualYearlySummary::rothAssets);
        addTotalRow(table, "Total cash", years, YearlySummary::cash);
        addTotalRow(table, "Total real estate", years, YearlySummary::realEstate);
        addTotalRow(table, "Total life insurance cash value", years, YearlySummary::lifeInsuranceCash);
        addSummaryRow(table, "TOTAL ASSETS", years, YearlySummary::totalAssets);

        addSectionHeader(table, "LIABILITIES", columnCount);
        addTotalRow(table, "Total liabilities", years, YearlySummary::mortgageBalance);
        addDataRow(table, "Mortgage balance", years, YearlySummary::mortgageBalance);

        addSectionHeader(table, "NET WORTH", columnCount);
        addSummaryRow(table, "NET WORTH", years, YearlySummary::netWorth);

        List<String> insured = PlanCharts.insuredNames(summaries);
        if (!insured.isEmpty()) {
            addSectionHeader(table, "ESTATE IF BOTH DIE THAT YEAR", columnCount);
            for (String name : insured) addDataRow(table, "Death benefit in force, " + name, years, y -> y.deathBenefit(name));
            addDataRow(table, "Less insured cash value", years, YearlySummary::totalInsuredCashValue);
            addSummaryRow(table, "ESTATE FOR HEIRS", years, YearlySummary::estateNetWorth);
        }
        return table;
    }

    private void addSectionHeader(Table table, String sectionName, int columnCount) {
        table.addCell(new Cell(1, columnCount).add(new Paragraph(sectionName).setFont(bold))
                .setBackgroundColor(SUBSECTION_COLOR).setFontColor(ColorConstants.WHITE)
                .setTextAlignment(TextAlignment.LEFT).setBorder(Border.NO_BORDER)
                .setPaddingTop(5).setPaddingBottom(5).setPaddingLeft(8));
        zebra = 0;
    }

    /** A total with its person rows under it; left out when it is zero in every year on the page. */
    private void addTotalRow(Table table, String label, List<YearlySummary> years, ToDoubleFunction<YearlySummary> value) {
        boolean any = false;
        for (YearlySummary s : years) if (Math.abs(value.applyAsDouble(s)) >= 0.5) any = true;
        if (!any) return;
        Border top = new SolidBorder(BORDER_COLOR, 0.8f);
        table.addCell(new Cell().add(new Paragraph(label).setFont(bold)).setBackgroundColor(TOTAL_ROW_COLOR)
                .setTextAlignment(TextAlignment.LEFT).setBorder(Border.NO_BORDER).setBorderTop(top)
                .setPaddingTop(4).setPaddingBottom(4).setPaddingLeft(12).setPaddingRight(6));
        for (YearlySummary s : years) {
            table.addCell(new Cell().add(new Paragraph(formatValue(value.applyAsDouble(s))).setFont(bold))
                    .setBackgroundColor(TOTAL_ROW_COLOR).setTextAlignment(TextAlignment.RIGHT)
                    .setBorder(Border.NO_BORDER).setBorderTop(top)
                    .setPaddingTop(4).setPaddingBottom(4).setPaddingLeft(6).setPaddingRight(6));
        }
        zebra = 0;
    }

    private void addDataRow(Table table, String label, List<YearlySummary> years, ToDoubleFunction<YearlySummary> value) {
        String[] cells = new String[years.size()];
        for (int i = 0; i < cells.length; i++) cells[i] = formatValue(value.applyAsDouble(years.get(i)));
        plainRow(table, label, 12, cells);
    }

    /** A person's share of a total; left out when it is zero in every year on the page. */
    private void addIndividualRow(Table table, String label, YearlySummary[] summaries, String individualName,
                                  ToDoubleFunction<IndividualYearlySummary> value) {
        String[] cells = new String[summaries.length];
        boolean any = false;
        for (int i = 0; i < summaries.length; i++) {
            IndividualYearlySummary ind = summaries[i] == null ? null : summaries[i].getIndividualSummary(individualName);
            double v = ind == null ? 0 : value.applyAsDouble(ind);
            if (v != 0) any = true;
            cells[i] = formatValue(v);
        }
        if (any) plainRow(table, label, 20, cells);
    }

    private void addAgeRow(Table table, String name, YearlySummary[] summaries) {
        String[] cells = new String[summaries.length];
        for (int i = 0; i < summaries.length; i++) {
            IndividualYearlySummary ind = summaries[i] == null ? null : summaries[i].getIndividualSummary(name);
            cells[i] = ind != null && ind.person() != null ? String.valueOf(ind.person().getAgeInYear(summaries[i].year())) : "";
        }
        plainRow(table, name + " age", 10, cells);
    }

    private void plainRow(Table table, String label, float indent, String[] cells) {
        boolean tinted = zebra++ % 2 == 1;
        Cell labelCell = new Cell().add(new Paragraph(label)).setTextAlignment(TextAlignment.LEFT).setBorder(Border.NO_BORDER)
                .setPaddingTop(3.5f).setPaddingBottom(3.5f).setPaddingLeft(indent).setPaddingRight(6);
        if (tinted) labelCell.setBackgroundColor(ROW_ALTERNATE_COLOR);
        table.addCell(labelCell);
        for (String c : cells) {
            Cell cell = new Cell().add(new Paragraph(c)).setTextAlignment(TextAlignment.RIGHT).setBorder(Border.NO_BORDER)
                    .setPaddingTop(3.5f).setPaddingBottom(3.5f).setPaddingLeft(6).setPaddingRight(6);
            if (tinted) cell.setBackgroundColor(ROW_ALTERNATE_COLOR);
            table.addCell(cell);
        }
    }

    private void addSummaryRow(Table table, String label, List<YearlySummary> years, ToDoubleFunction<YearlySummary> value) {
        DeviceRgb bg = label.contains("NET WORTH") || label.startsWith("ESTATE") ? NET_WORTH_COLOR : TOTAL_ROW_COLOR;
        table.addCell(new Cell().add(new Paragraph(label).setFont(bold)).setBackgroundColor(bg)
                .setTextAlignment(TextAlignment.LEFT).setBorder(Border.NO_BORDER)
                .setPaddingTop(5).setPaddingBottom(5).setPaddingLeft(8).setPaddingRight(6));
        for (YearlySummary s : years) {
            table.addCell(new Cell().add(new Paragraph(formatValue(value.applyAsDouble(s))).setFont(bold))
                    .setBackgroundColor(bg).setTextAlignment(TextAlignment.RIGHT).setBorder(Border.NO_BORDER)
                    .setPaddingTop(5).setPaddingBottom(5).setPaddingLeft(6).setPaddingRight(6));
        }
        zebra = 0;
    }

    // ===== Formatting =====

    private static List<FinancialEntry> filterEntriesByTypes(List<FinancialEntry> entries, ItemType... types) {
        List<FinancialEntry> result = new ArrayList<>();
        Set<ItemType> typeSet = Set.of(types);
        for (FinancialEntry entry : entries) if (typeSet.contains(entry.item())) result.add(entry);
        return result;
    }

    private static String formatItemType(ItemType type) {
        return switch (type) {
            case QUALIFIED -> "Retirement (pre-tax)";
            case NON_QUALIFIED -> "Taxable";
            case ROTH -> "Roth";
            case CASH -> "Cash";
            case REAL_ESTATE -> "Real estate";
            case LIFE_INSURANCE_CASH -> "Life insurance cash value";
            case ROTH_CONTRIBUTION -> "Roth contribution";
            case QUALIFIED_CONTRIBUTION -> "Pre-tax contribution";
            case INCOME -> "Wages";
            case ONE_OFF_PROCEEDS -> "One-off proceeds";
            default -> humanize(type.name());
        };
    }

    private static String formatCurrency(double value) {
        return String.format(Locale.US, "$%,.0f", value);
    }

    private static String formatValue(double value) {
        if (Math.abs(value) < 0.5) return "-";
        return String.format(Locale.US, "%,.0f", value);
    }

    /** The running header (report name and current section) and footer (confidentiality, page, date). */
    private static class HeaderFooterEventHandler implements IEventHandler {
        private final String prepared;
        private final int totalPages;
        private final PdfFont font;
        private final PdfFont boldFont;
        private final PdfFont italicFont;
        /** The section starting on each page; a page without one continues the last. The page ends after the next begins. */
        final java.util.TreeMap<Integer, String> sections = new java.util.TreeMap<>();

        HeaderFooterEventHandler(String prepared, int totalPages, PdfFont font, PdfFont boldFont, PdfFont italicFont) {
            this.prepared = prepared;
            this.totalPages = totalPages;
            this.font = font;
            this.boldFont = boldFont;
            this.italicFont = italicFont;
        }

        @Override
        public void handleEvent(Event event) {
            PdfDocumentEvent docEvent = (PdfDocumentEvent) event;
            PdfDocument pdfDoc = docEvent.getDocument();
            PdfPage page = docEvent.getPage();
            int pageNumber = pdfDoc.getPageNumber(page);
            Rectangle pageSize = page.getPageSize();
            PdfCanvas pdfCanvas = new PdfCanvas(page.newContentStreamBefore(), page.getResources(), pdfDoc);
            float left = pageSize.getLeft() + 30;
            float right = pageSize.getRight() - 30;

            Map.Entry<Integer, String> current = sections.floorEntry(pageNumber);
            String section = current == null ? "" : current.getValue();
            float headerY = pageSize.getTop() - 26;
            try (Canvas canvas = new Canvas(pdfCanvas, pageSize)) {
                canvas.showTextAligned(new Paragraph("Financial Plan Report").setFont(boldFont).setFontSize(9.5f)
                        .setFontColor(PRIMARY_COLOR), left, headerY, TextAlignment.LEFT);
                canvas.showTextAligned(new Paragraph(section).setFont(font).setFontSize(9).setFontColor(INK_2),
                        right, headerY, TextAlignment.RIGHT);
                pdfCanvas.setStrokeColor(BORDER_COLOR).setLineWidth(0.5f)
                        .moveTo(left, headerY - 8).lineTo(right, headerY - 8).stroke();
            }

            float footerY = pageSize.getBottom() + 25;
            try (Canvas canvas = new Canvas(pdfCanvas, pageSize)) {
                pdfCanvas.setStrokeColor(BORDER_COLOR).setLineWidth(0.5f)
                        .moveTo(left, footerY + 9).lineTo(right, footerY + 9).stroke();
                canvas.showTextAligned(new Paragraph("Confidential").setFont(italicFont).setFontSize(8).setFontColor(INK_3),
                        left, footerY, TextAlignment.LEFT);
                canvas.showTextAligned(new Paragraph("Page " + pageNumber + (totalPages > 0 ? " of " + totalPages : ""))
                        .setFont(font).setFontSize(8.5f).setFontColor(INK_2),
                        (left + right) / 2, footerY, TextAlignment.CENTER);
                canvas.showTextAligned(new Paragraph("Prepared " + prepared).setFont(font).setFontSize(8).setFontColor(INK_3),
                        right, footerY, TextAlignment.RIGHT);
            }
        }
    }
}
