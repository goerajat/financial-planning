package rg.financialplanning.web.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rg.financialplanning.web.db.StateScenarioRepository;
import rg.financialplanning.web.dto.StateScenarioDTO;

import java.util.List;

/** The stored list of state scenarios; the tab loads it on open and writes it back on every change. */
@RestController
@RequestMapping("/api/plan/state-scenarios")
public class StateScenarioController {

    private final StateScenarioRepository repo;

    public StateScenarioController(StateScenarioRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public ResponseEntity<List<StateScenarioDTO>> load() {
        return ResponseEntity.ok(repo.load());
    }

    @PutMapping
    public ResponseEntity<List<StateScenarioDTO>> save(@RequestBody List<StateScenarioDTO> scenarios) {
        repo.save(scenarios);
        return ResponseEntity.ok(repo.load());
    }
}
