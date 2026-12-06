package rg.financialplanning.web.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Optional;

/** The written pages of each PDF the model has produced, keyed on the projection they describe. */
public class NarrativeRepository {

    public record Row(String narrativeJson, String source, String createdAt, long durationMs) {}

    private final Database db;

    public NarrativeRepository(Database db) {
        this.db = db;
    }

    public Optional<Row> find(String key) {
        return db.read(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT narrative, source, created_at, duration_ms FROM pdf_narratives WHERE key = ?")) {
                ps.setString(1, key);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return Optional.empty();
                    return Optional.of(new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)));
                }
            }
        });
    }

    public void save(String key, String narrativeJson, String prompt, String source, long durationMs) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO pdf_narratives(key, narrative, prompt, source, created_at, duration_ms) VALUES (?, ?, ?, ?, ?, ?) "
                            + "ON CONFLICT(key) DO UPDATE SET narrative = excluded.narrative, prompt = excluded.prompt, "
                            + "source = excluded.source, created_at = excluded.created_at, duration_ms = excluded.duration_ms")) {
                ps.setString(1, key);
                ps.setString(2, narrativeJson);
                ps.setString(3, prompt);
                ps.setString(4, source);
                ps.setString(5, Instant.now().toString());
                ps.setLong(6, durationMs);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void delete(String key) {
        db.inTransaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM pdf_narratives WHERE key = ?")) {
                ps.setString(1, key);
                ps.executeUpdate();
            }
            return null;
        });
    }
}
