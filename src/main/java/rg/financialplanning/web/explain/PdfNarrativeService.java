package rg.financialplanning.web.explain;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import rg.financialplanning.export.PdfNarrative;
import rg.financialplanning.export.PlanFacts;
import rg.financialplanning.model.YearlySummary;
import rg.financialplanning.web.claude.ClaudeCliRunner;
import rg.financialplanning.web.db.NarrativeRepository;
import rg.financialplanning.web.dto.FinancialPlanDTO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Writes the PDF's narrative pages through the claude CLI, once per
 * projection. The key is the projection's own yearly figures plus the dollar
 * basis, so a plain plan and a scenario each get their own text and a second
 * download of either costs nothing. A failed run is not stored and not
 * retried on its own: the PDF then carries the planner's fallback text.
 */
@Service
public class PdfNarrativeService {

    private static final Logger log = LoggerFactory.getLogger(PdfNarrativeService.class);
    static final long TIMEOUT_MS = ClaudeCliRunner.DEFAULT_TIMEOUT_MS;
    private static final Gson GSON = new Gson();

    private final NarrativeRepository repo;
    private final ClaudeCliRunner runner;

    @Autowired
    public PdfNarrativeService(NarrativeRepository repo, @Value("${claude.executable:}") String executable) {
        this(repo, new ClaudeCliRunner(executable, TIMEOUT_MS));
    }

    public PdfNarrativeService(NarrativeRepository repo, ClaudeCliRunner runner) {
        this.repo = repo;
        this.runner = runner;
    }

    /**
     * The narrative for this projection: from the store when it has been written before, else from one model run.
     *
     * @param scenario a line describing a scenario PDF (name, overrides), or null for the plain plan
     * @param refresh  ignore a stored narrative and run the model again
     */
    public PdfNarrative narrative(FinancialPlanDTO plan, YearlySummary[] summaries, double deflateRatePct,
                                  String scenario, boolean refresh) {
        PlanFacts facts = PlanFacts.of(summaries, deflateRatePct);
        String key = key(summaries, deflateRatePct, scenario);
        if (!refresh) {
            Optional<NarrativeRepository.Row> row = repo.find(key);
            if (row.isPresent()) {
                PdfNarrative stored = fromJson(row.get().narrativeJson(), facts);
                if (stored != null) return stored;
            }
        }
        ExplainPrompt.Labels labels = ExplainPrompt.Labels.of(plan.getPersons());
        String prompt = NarrativePrompt.build(plan, summaries, facts, labels, scenario);
        log.info("Writing the PDF narrative ({} chars of prompt)", prompt.length());
        ClaudeCliRunner.Result r = runner.runWithoutTools(prompt);
        if (!r.ok()) {
            log.warn("PDF narrative not written: {}", r.error());
            return PdfNarrative.fallback(facts, r.error());
        }
        PdfNarrative n = parse(r.output(), facts, labels);
        if (n == null) {
            log.warn("PDF narrative unreadable: {}", summarize(r.output()));
            return PdfNarrative.fallback(facts, "the model\u2019s reply could not be read");
        }
        try {
            repo.save(key, GSON.toJson(n), prompt, PdfNarrative.SOURCE_MODEL, r.durationMs());
        } catch (RuntimeException e) {
            log.warn("Could not store the PDF narrative: {}", e.toString());
        }
        log.info("PDF narrative written in {} ms", r.durationMs());
        return n;
    }

    /** The model\u2019s JSON, a code fence or stray text around it tolerated, with the labels mapped back to names. */
    static PdfNarrative parse(String output, PlanFacts facts, ExplainPrompt.Labels labels) {
        if (output == null) return null;
        String s = output.trim();
        int open = s.indexOf('{');
        int close = s.lastIndexOf('}');
        if (open < 0 || close <= open) return null;
        JsonObject o;
        try {
            JsonElement e = JsonParser.parseString(s.substring(open, close + 1));
            if (!e.isJsonObject()) return null;
            o = e.getAsJsonObject();
        } catch (RuntimeException e) {
            return null;
        }
        List<String> summary = new ArrayList<>();
        JsonElement sum = o.get("summary");
        if (sum != null && sum.isJsonArray()) {
            for (JsonElement p : sum.getAsJsonArray()) if (p.isJsonPrimitive()) addPara(summary, p.getAsString());
        } else if (sum != null && sum.isJsonPrimitive()) {
            for (String p : sum.getAsString().split("\\n\\s*\\n")) addPara(summary, p);
        }
        if (summary.isEmpty()) return null;
        List<String> display = new ArrayList<>();
        for (String p : summary) display.add(labels.toDisplay(p));
        return new PdfNarrative(labels.toDisplay(text(o, "headline")), display, facts.keyFigures(),
                labels.toDisplay(text(o, "assetsChart")), labels.toDisplay(text(o, "cashFlowChart")),
                labels.toDisplay(text(o, "estateChart")), labels.toDisplay(text(o, "tables")), PdfNarrative.SOURCE_MODEL, null);
    }

    private static void addPara(List<String> out, String p) {
        String t = p == null ? "" : p.trim().replaceAll("\\s+", " ");
        if (!t.isEmpty()) out.add(t);
    }

    private static String text(JsonObject o, String field) {
        JsonElement e = o.get(field);
        if (e == null || e.isJsonNull()) return null;
        if (e.isJsonArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonElement x : (JsonArray) e) if (x.isJsonPrimitive()) sb.append(sb.length() > 0 ? " " : "").append(x.getAsString().trim());
            return sb.length() == 0 ? null : sb.toString();
        }
        String t = e.isJsonPrimitive() ? e.getAsString().trim() : null;
        return t == null || t.isEmpty() ? null : t;
    }

    /** A stored narrative, re-keyed to the freshly computed figures so the strip never shows stale numbers. */
    private static PdfNarrative fromJson(String json, PlanFacts facts) {
        try {
            PdfNarrative n = GSON.fromJson(json, PdfNarrative.class);
            if (n == null || n.summary().isEmpty()) return null;
            return new PdfNarrative(n.headline(), n.summary(), facts.keyFigures(), n.assetsChart(), n.cashFlowChart(),
                    n.estateChart(), n.tables(), PdfNarrative.SOURCE_MODEL, null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The estate figures, part of the key so a changed policy rewrites the narrative; empty without policies. */
    static String estateSeries(YearlySummary[] summaries) {
        StringBuilder sb = new StringBuilder();
        for (YearlySummary y : summaries) {
            if (!y.hasLifeInsurance()) continue;
            sb.append(y.year()).append(':').append(Math.round(y.totalDeathBenefit() / 1000)).append(':')
              .append(Math.round(y.estateNetWorth() / 1000)).append(';');
        }
        return sb.toString();
    }

    /** The projection itself is the key: the same figures in the same dollars read the same narrative. */
    static String key(YearlySummary[] summaries, double deflateRatePct, String scenario) {
        String body = ExplainPrompt.table(summaries) + "|" + (deflateRatePct > 0 ? "today" : "nominal") + "|"
                + (scenario == null ? "" : scenario.trim()) + "|" + estateSeries(summaries);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(body.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String summarize(String s) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        return t.length() > 200 ? t.substring(0, 200) + "\u2026" : t;
    }
}
