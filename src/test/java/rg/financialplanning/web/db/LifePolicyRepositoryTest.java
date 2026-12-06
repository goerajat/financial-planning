package rg.financialplanning.web.db;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import rg.financialplanning.life.LifeForecast;
import rg.financialplanning.life.LifePolicy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;

public class LifePolicyRepositoryTest {

    private Path dir;
    private Database db;
    private LifePolicyRepository repo;

    @Before
    public void open() throws IOException {
        dir = Files.createTempDirectory("planner-db");
        db = new Database(dir.resolve("planner.db"));
        repo = new LifePolicyRepository(db);
    }

    @After
    public void close() throws IOException {
        db.close();
        try (var files = Files.walk(dir)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
        }
    }

    @Test
    public void roundTripsPoliciesForecastsAndYearsAndAssignsMissingIds() {
        assertTrue(repo.load().isEmpty());
        LifeForecast f1 = new LifeForecast(0, "Current scale", "Apr 2026", true,
                List.of(new LifeForecast.Year(2027, 275_000, 800_000), new LifeForecast.Year(2026, 250_000, 1_500_000)));
        LifeForecast f2 = new LifeForecast(7, "Guaranteed", null, false, List.of(new LifeForecast.Year(2026, 200_000, 700_000)));
        List<LifePolicy> saved = repo.save(List.of(
                new LifePolicy(0, "A", "Whole life", LifePolicy.Kind.WHOLE, 0, 0, 0, "aggregator:64", List.of(f1, f2)),
                new LifePolicy(5, "B", "Term 20", LifePolicy.Kind.TERM, 1_000_000, 0, 2036, null, List.of()),
                new LifePolicy(0, "A", "Employer", LifePolicy.Kind.GROUP, 300_000, 0, 0, null, List.of())));
        assertEquals(List.of(6L, 5L, 7L), saved.stream().map(LifePolicy::id).toList());
        assertEquals("a forecast without an id gets one above the highest", 8L, saved.get(0).forecasts().get(0).id());
        assertEquals(7L, saved.get(0).forecasts().get(1).id());

        List<LifePolicy> back = repo.load();
        assertEquals(3, back.size());
        LifePolicy whole = back.get(0);
        assertEquals("Whole life", whole.name());
        assertEquals(LifePolicy.Kind.WHOLE, whole.kind());
        assertEquals("aggregator:64", whole.source());
        assertEquals(2, whole.forecasts().size());
        assertEquals("Current scale", whole.activeForecast().name());
        assertEquals("Apr 2026", whole.activeForecast().note());
        assertEquals("rows come back sorted", 2026, whole.activeForecast().firstYear());
        assertEquals(800_000, whole.activeForecast().deathBenefit(2027), 0.0);
        assertEquals(LifePolicy.Kind.TERM, back.get(1).kind());
        assertEquals(2036, back.get(1).endYear());
        assertEquals(1_000_000, back.get(1).faceAmount(), 0.0);
        assertNull(back.get(1).source());

        repo.save(List.of(back.get(1)));
        assertEquals(1, repo.load().size());
        repo.save(List.of());
        assertTrue(repo.load().isEmpty());
    }
}
