package rg.financialplanning.web.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rg.financialplanning.life.IllustrationParser;
import rg.financialplanning.life.LifeForecast;
import rg.financialplanning.life.LifePolicy;
import rg.financialplanning.web.db.LifePolicyRepository;
import rg.financialplanning.web.dto.FinancialPlanDTO;
import rg.financialplanning.web.dto.LifeSummaryDTO;
import rg.financialplanning.web.service.FinancialPlanService;

import java.util.List;
import java.util.Map;

/** The plan's life policies and their forecasts, and the estate figures they produce. */
@RestController
@RequestMapping("/api/plan/life-insurance")
public class LifeInsuranceController {

    private final LifePolicyRepository repo;
    private final FinancialPlanService planService;

    public LifeInsuranceController(LifePolicyRepository repo, FinancialPlanService planService) {
        this.repo = repo;
        this.planService = planService;
    }

    @GetMapping
    public ResponseEntity<List<LifePolicy>> load() {
        return ResponseEntity.ok(repo.load());
    }

    /** Replaces the list; the stored list, with every id filled in, comes back. */
    @PutMapping
    public ResponseEntity<List<LifePolicy>> save(@RequestBody List<LifePolicy> policies) {
        return ResponseEntity.ok(repo.save(policies));
    }

    /** The yearly rows read out of an illustration's pasted text. */
    @PostMapping("/parse")
    public ResponseEntity<List<LifeForecast.Year>> parse(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(IllustrationParser.parse(body.get("text")));
    }

    @PostMapping("/summary")
    public ResponseEntity<LifeSummaryDTO> summary(@RequestBody FinancialPlanDTO planData) {
        return ResponseEntity.ok(planService.lifeSummary(planData));
    }
}
