package rg.financialplanning.web.db;

import rg.financialplanning.life.LifeForecast;
import rg.financialplanning.life.LifePolicy;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The plan's life policies with their forecasts, stored in three tables and
 * replaced whole on save, in the order the tab shows them. Ids are kept as
 * given so an open editor never loses its row; a missing id is assigned.
 */
public class LifePolicyRepository {

    private final Database db;

    public LifePolicyRepository(Database db) {
        this.db = db;
    }

    public List<LifePolicy> load() {
        return load(PlanRepository.DEFAULT_PLAN);
    }

    public List<LifePolicy> load(String planName) {
        return db.read(c -> {
            List<LifePolicy> out = new ArrayList<>();
            Long planId = PlanRepository.planId(c, planName);
            if (planId == null) return out;

            Map<Long, List<LifeForecast.Year>> years = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT forecast_id, year, cash_value, death_benefit FROM life_forecast_years WHERE plan_id = ? ORDER BY forecast_id, year")) {
                ps.setLong(1, planId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        years.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new LifeForecast.Year(rs.getInt(2), rs.getDouble(3), rs.getDouble(4)));
                    }
                }
            }
            Map<Long, List<LifeForecast>> forecasts = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT policy_id, id, name, note, active FROM life_forecasts WHERE plan_id = ? ORDER BY policy_id, position")) {
                ps.setLong(1, planId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long id = rs.getLong(2);
                        forecasts.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                                .add(new LifeForecast(id, rs.getString(3), rs.getString(4), rs.getInt(5) != 0,
                                        years.getOrDefault(id, List.of())));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, person_name, name, kind, face_amount, start_year, end_year, source FROM life_policies "
                            + "WHERE plan_id = ? ORDER BY position")) {
                ps.setLong(1, planId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long id = rs.getLong(1);
                        out.add(new LifePolicy(id, rs.getString(2), rs.getString(3), LifePolicy.Kind.valueOf(rs.getString(4)),
                                rs.getDouble(5), rs.getInt(6), rs.getInt(7), rs.getString(8),
                                forecasts.getOrDefault(id, List.of())));
                    }
                }
            }
            return out;
        });
    }

    public List<LifePolicy> save(List<LifePolicy> policies) {
        return save(PlanRepository.DEFAULT_PLAN, policies);
    }

    /** Replaces the stored list with this one and returns it with every id filled in. */
    public List<LifePolicy> save(String planName, List<LifePolicy> policies) {
        List<LifePolicy> given = policies == null ? List.of() : policies;
        long maxPolicy = 0, maxForecast = 0;
        for (LifePolicy p : given) {
            maxPolicy = Math.max(maxPolicy, p.id());
            for (LifeForecast f : p.forecasts()) maxForecast = Math.max(maxForecast, f.id());
        }
        List<LifePolicy> out = new ArrayList<>();
        for (LifePolicy p : given) {
            List<LifeForecast> fs = new ArrayList<>();
            for (LifeForecast f : p.forecasts()) {
                fs.add(f.id() > 0 ? f : new LifeForecast(++maxForecast, f.name(), f.note(), f.active(), f.years()));
            }
            long id = p.id() > 0 ? p.id() : ++maxPolicy;
            out.add(new LifePolicy(id, p.personName(), p.name(), p.kind(), p.faceAmount(), p.startYear(), p.endYear(),
                    p.source(), fs));
        }
        db.inTransaction(c -> {
            long planId = PlanRepository.ensurePlan(c, planName);
            for (String table : List.of("life_forecast_years", "life_forecasts", "life_policies")) {
                try (PreparedStatement del = c.prepareStatement("DELETE FROM " + table + " WHERE plan_id = ?")) {
                    del.setLong(1, planId);
                    del.executeUpdate();
                }
            }
            try (PreparedStatement ins = c.prepareStatement(
                    "INSERT INTO life_policies(plan_id, id, position, person_name, name, kind, face_amount, start_year, end_year, source) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)");
                 PreparedStatement insF = c.prepareStatement(
                    "INSERT INTO life_forecasts(plan_id, policy_id, id, position, name, note, active) VALUES (?, ?, ?, ?, ?, ?, ?)");
                 PreparedStatement insY = c.prepareStatement(
                    "INSERT INTO life_forecast_years(plan_id, forecast_id, year, cash_value, death_benefit) VALUES (?, ?, ?, ?, ?)")) {
                int position = 0;
                for (LifePolicy p : out) {
                    ins.setLong(1, planId);
                    ins.setLong(2, p.id());
                    ins.setInt(3, position++);
                    ins.setString(4, p.personName());
                    ins.setString(5, p.name());
                    ins.setString(6, p.kind().name());
                    ins.setDouble(7, p.faceAmount());
                    ins.setInt(8, p.startYear());
                    ins.setInt(9, p.endYear());
                    ins.setString(10, p.source());
                    ins.addBatch();
                    int fpos = 0;
                    for (LifeForecast f : p.forecasts()) {
                        insF.setLong(1, planId);
                        insF.setLong(2, p.id());
                        insF.setLong(3, f.id());
                        insF.setInt(4, fpos++);
                        insF.setString(5, f.name());
                        insF.setString(6, f.note());
                        insF.setInt(7, f.active() ? 1 : 0);
                        insF.addBatch();
                        for (LifeForecast.Year y : f.years()) {
                            insY.setLong(1, planId);
                            insY.setLong(2, f.id());
                            insY.setInt(3, y.year());
                            insY.setDouble(4, y.cashValue());
                            insY.setDouble(5, y.deathBenefit());
                            insY.addBatch();
                        }
                    }
                }
                ins.executeBatch();
                insF.executeBatch();
                insY.executeBatch();
            }
            return null;
        });
        return out;
    }
}
