package rg.financialplanning.web.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import rg.financialplanning.web.db.Database;
import rg.financialplanning.web.db.ExplanationRepository;
import rg.financialplanning.web.db.LifePolicyRepository;
import rg.financialplanning.web.db.NarrativeRepository;
import rg.financialplanning.web.db.PlanRepository;
import rg.financialplanning.web.db.PremiumEstimateRepository;
import rg.financialplanning.web.db.StateScenarioRepository;
import rg.financialplanning.web.db.RefreshHistoryRepository;
import rg.financialplanning.web.spending.SpendingRepository;
import rg.financialplanning.web.spending.SpendingService;

import java.nio.file.Path;

@Configuration
public class DatabaseConfig {

    @Bean(destroyMethod = "close")
    public Database database(@Value("${planner.db:}") String dbPath) {
        return dbPath == null || dbPath.isBlank() ? new Database() : new Database(Path.of(dbPath));
    }

    @Bean
    public PlanRepository planRepository(Database db) {
        return new PlanRepository(db);
    }

    @Bean
    public RefreshHistoryRepository refreshHistoryRepository(Database db) {
        return new RefreshHistoryRepository(db);
    }

    @Bean
    public PremiumEstimateRepository premiumEstimateRepository(Database db) {
        return new PremiumEstimateRepository(db);
    }

    @Bean
    public ExplanationRepository explanationRepository(Database db) {
        return new ExplanationRepository(db);
    }

    @Bean
    public NarrativeRepository narrativeRepository(Database db) {
        return new NarrativeRepository(db);
    }

    @Bean
    public StateScenarioRepository stateScenarioRepository(Database db) {
        return new StateScenarioRepository(db);
    }

    @Bean
    public LifePolicyRepository lifePolicyRepository(Database db) {
        return new LifePolicyRepository(db);
    }

    @Bean
    public SpendingRepository spendingRepository(Database db) {
        return new SpendingRepository(db);
    }

    @Bean
    public SpendingService spendingService(SpendingRepository repo) {
        return new SpendingService(repo);
    }
}
