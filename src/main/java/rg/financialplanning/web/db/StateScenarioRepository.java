package rg.financialplanning.web.db;

import com.google.gson.Gson;
import rg.financialplanning.web.dto.StateScenarioDTO;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

/**
 * The state scenarios the comparison tab holds, kept with the plan so they
 * survive a reload and reach every device. Each scenario is stored whole as
 * JSON, in the order the tab shows them.
 */
public class StateScenarioRepository {

    private static final Gson GSON = new Gson();

    private final Database db;

    public StateScenarioRepository(Database db) {
        this.db = db;
    }

    public List<StateScenarioDTO> load() {
        return load(PlanRepository.DEFAULT_PLAN);
    }

    public List<StateScenarioDTO> load(String planName) {
        return db.read(c -> {
            List<StateScenarioDTO> out = new ArrayList<>();
            Long planId = PlanRepository.planId(c, planName);
            if (planId == null) return out;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT json FROM state_scenarios WHERE plan_id = ? ORDER BY position")) {
                ps.setLong(1, planId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(GSON.fromJson(rs.getString(1), StateScenarioDTO.class));
                }
            }
            return out;
        });
    }

    public void save(List<StateScenarioDTO> scenarios) {
        save(PlanRepository.DEFAULT_PLAN, scenarios);
    }

    /** Replaces the stored list with this one. */
    public void save(String planName, List<StateScenarioDTO> scenarios) {
        db.inTransaction(c -> {
            long planId = PlanRepository.ensurePlan(c, planName);
            try (PreparedStatement del = c.prepareStatement("DELETE FROM state_scenarios WHERE plan_id = ?")) {
                del.setLong(1, planId);
                del.executeUpdate();
            }
            try (PreparedStatement ins = c.prepareStatement(
                    "INSERT INTO state_scenarios(plan_id, position, name, json) VALUES (?, ?, ?, ?)")) {
                int position = 0;
                for (StateScenarioDTO s : scenarios == null ? List.<StateScenarioDTO>of() : scenarios) {
                    ins.setLong(1, planId);
                    ins.setInt(2, position++);
                    ins.setString(3, s.getName());
                    ins.setString(4, GSON.toJson(s));
                    ins.addBatch();
                }
                ins.executeBatch();
            }
            return null;
        });
    }
}
