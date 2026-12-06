package rg.financialplanning.web.explain;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import rg.financialplanning.export.PdfNarrative;
import rg.financialplanning.export.PlanFacts;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.web.claude.ClaudeCliRunner;
import rg.financialplanning.web.db.Database;
import rg.financialplanning.web.db.NarrativeRepository;
import rg.financialplanning.web.dto.FinancialPlanDTO;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class PdfNarrativeServiceTest {

    static final String REPLY = "```json\n{\n  \"headline\": \"The older spouse\u2019s wages carry the plan to 2035.\",\n"
            + "  \"summary\": [\"First paragraph about the older spouse.\", \"Second.\", \"Third.\", \"Fourth?\"],\n"
            + "  \"assetsChart\": \"The Roth band widens.\",\n  \"cashFlowChart\": \"Bars pass the line in 2036.\",\n"
            + "  \"tables\": \"Read the net worth row first.\"\n}\n```";

    private static final class FakeRunner extends ClaudeCliRunner {
        final AtomicInteger runs = new AtomicInteger();
        volatile String prompt;
        volatile String reply = REPLY;
        volatile boolean fail;

        FakeRunner() {
            super("fake", 1000);
        }

        @Override
        public Result runWithoutTools(String prompt) {
            runs.incrementAndGet();
            this.prompt = prompt;
            return fail ? new Result(false, null, "claude exited 1: limit reached", 5) : new Result(true, reply, null, 7);
        }
    }

    private Path dir;
    private Database db;

    @Before
    public void open() throws IOException {
        dir = Files.createTempDirectory("narrative-test");
        db = new Database(dir.resolve("planner.db"));
    }

    @After
    public void close() throws IOException {
        db.close();
        try (var files = Files.walk(dir)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(f -> f.toFile().delete());
        }
    }

    @Test
    public void parseReadsAFencedReplyAndMapsLabelsBack() {
        FinancialPlanDTO plan = NarrativePromptTest.plan();
        YearlySummary[] s = NarrativePromptTest.summaries();
        PdfNarrative n = PdfNarrativeService.parse(REPLY, PlanFacts.of(s, 0), ExplainPrompt.Labels.of(plan.getPersons()));
        assertNotNull(n);
        assertTrue(n.fromModel());
        assertEquals("Avery\u2019s wages carry the plan to 2035.", n.headline());
        assertEquals(4, n.summary().size());
        assertEquals("First paragraph about Avery.", n.summary().get(0));
        assertEquals("The Roth band widens.", n.assetsChart());
        assertEquals("Read the net worth row first.", n.tables());
        assertFalse(n.keyFigures().isEmpty());
        assertNull(PdfNarrativeService.parse("Sorry, I cannot.", PlanFacts.of(s, 0), ExplainPrompt.Labels.of(plan.getPersons())));
        assertNull(PdfNarrativeService.parse("{\"headline\": \"x\"}", PlanFacts.of(s, 0), ExplainPrompt.Labels.of(plan.getPersons())));
    }

    @Test
    public void oneRunPerProjectionThenTheStoreAnswers() {
        FakeRunner runner = new FakeRunner();
        PdfNarrativeService svc = new PdfNarrativeService(new NarrativeRepository(db), runner);
        FinancialPlanDTO plan = NarrativePromptTest.plan();
        YearlySummary[] s = NarrativePromptTest.summaries();

        PdfNarrative first = svc.narrative(plan, s, 0, null, false);
        assertTrue(first.fromModel());
        assertEquals(1, runner.runs.get());
        assertFalse(runner.prompt.contains("Avery"));

        PdfNarrative again = svc.narrative(plan, s, 0, null, false);
        assertEquals(1, runner.runs.get());
        assertEquals(first.headline(), again.headline());

        svc.narrative(plan, s, 3, null, false);
        assertEquals("a different dollar basis is a different narrative", 2, runner.runs.get());
        svc.narrative(plan, s, 0, "This report is a scenario named \"x\".", false);
        assertEquals("a scenario is a different narrative", 3, runner.runs.get());
        svc.narrative(plan, s, 0, null, true);
        assertEquals("refresh runs again", 4, runner.runs.get());
    }

    @Test
    public void aFailedRunFallsBackAndIsNotStored() {
        FakeRunner runner = new FakeRunner();
        runner.fail = true;
        PdfNarrativeService svc = new PdfNarrativeService(new NarrativeRepository(db), runner);
        FinancialPlanDTO plan = NarrativePromptTest.plan();
        YearlySummary[] s = NarrativePromptTest.summaries();

        PdfNarrative n = svc.narrative(plan, s, 0, null, false);
        assertFalse(n.fromModel());
        assertEquals("claude exited 1: limit reached", n.note());
        assertFalse(n.summary().isEmpty());

        runner.fail = false;
        assertTrue(svc.narrative(plan, s, 0, null, false).fromModel());
        assertEquals(2, runner.runs.get());
    }
}
