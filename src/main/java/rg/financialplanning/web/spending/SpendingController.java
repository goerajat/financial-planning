package rg.financialplanning.web.spending;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import rg.financialplanning.spending.Stored.Account;
import rg.financialplanning.web.spending.SpendingService.ImportResult;
import rg.financialplanning.web.spending.SpendingService.LineUpdate;
import rg.financialplanning.web.spending.SpendingService.LinesResponse;
import rg.financialplanning.web.spending.SpendingService.ReviewResponse;
import rg.financialplanning.web.spending.SpendingService.Upload;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The Spending tab's API: imports, the line list the views slice, the review queue and edits. */
@RestController
@RequestMapping("/api/spending")
public class SpendingController {

    public record AccountUpdate(String label, String holder, String last4) {}

    private final SpendingService service;

    public SpendingController(SpendingService service) {
        this.service = service;
    }

    @PostMapping("/import")
    public ResponseEntity<ImportResult> importFiles(@RequestParam("files") List<MultipartFile> files) throws IOException {
        List<Upload> uploads = new ArrayList<>();
        for (MultipartFile f : files) {
            String name = f.getOriginalFilename() == null ? f.getName() : f.getOriginalFilename();
            uploads.add(new Upload(name, f.getBytes()));
        }
        return ResponseEntity.ok(service.importFiles(uploads));
    }

    @GetMapping("/lines")
    public ResponseEntity<LinesResponse> lines(@RequestParam(value = "from", required = false) String from,
                                               @RequestParam(value = "to", required = false) String to,
                                               @RequestParam(value = "all", defaultValue = "false") boolean all) {
        return ResponseEntity.ok(service.lines(from == null || from.isBlank() ? null : LocalDate.parse(from),
                to == null || to.isBlank() ? null : LocalDate.parse(to), all));
    }

    @GetMapping("/review")
    public ResponseEntity<ReviewResponse> review() {
        return ResponseEntity.ok(service.review());
    }

    @PostMapping("/matches/{id}/confirm")
    public ResponseEntity<ReviewResponse> confirm(@PathVariable("id") long id) {
        service.decide(id, true);
        return ResponseEntity.ok(service.review());
    }

    @PostMapping("/matches/{id}/reject")
    public ResponseEntity<ReviewResponse> reject(@PathVariable("id") long id) {
        service.decide(id, false);
        return ResponseEntity.ok(service.review());
    }

    @DeleteMapping("/matches/{id}")
    public ResponseEntity<ReviewResponse> forget(@PathVariable("id") long id) {
        service.forget(id);
        return ResponseEntity.ok(service.review());
    }

    @PutMapping("/lines/{id}")
    public ResponseEntity<Void> updateLine(@PathVariable("id") String id, @RequestBody LineUpdate update) {
        service.updateLine(id, update);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/rematch")
    public ResponseEntity<Void> rematch() {
        service.rematch();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/imports")
    public ResponseEntity<List<SpendingRepository.ImportRecord>> imports() {
        return ResponseEntity.ok(service.imports());
    }

    @GetMapping("/accounts")
    public ResponseEntity<List<Account>> accounts() {
        return ResponseEntity.ok(service.accounts());
    }

    @PutMapping("/accounts/{id}")
    public ResponseEntity<List<Account>> updateAccount(@PathVariable("id") long id, @RequestBody AccountUpdate u) {
        service.updateAccount(id, u.label(), u.holder(), u.last4());
        return ResponseEntity.ok(service.accounts());
    }

    @DeleteMapping("/rules/{id}")
    public ResponseEntity<ReviewResponse> deleteRule(@PathVariable("id") long id) {
        service.deleteRule(id);
        return ResponseEntity.ok(service.review());
    }

    @DeleteMapping("/all")
    public ResponseEntity<Void> reset() {
        service.reset();
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage() == null ? "Bad request" : e.getMessage()));
    }
}
