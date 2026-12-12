package ma.smarthealth.g5.discharge.validation;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/discharge/{id}")
public class MedicalValidationController {
    private final MedicalDischargeValidationService service;
    public MedicalValidationController(MedicalDischargeValidationService service) { this.service=service; }
    @PostMapping("/validate") public MedicalValidationResponse validate(@PathVariable long id,@Valid @RequestBody MedicalValidationRequest request) { return service.validate(id,request); }
    @GetMapping("/decision") public MedicalValidationResponse decision(@PathVariable long id) { return service.getDecision(id); }
    @GetMapping("/decision/draft") public MedicalDecisionDraftResponse decisionDraft(@PathVariable long id) { return service.getDecisionDraft(id); }
    @PutMapping("/decision/draft") public MedicalDecisionDraftResponse saveDecisionDraft(@PathVariable long id,@Valid @RequestBody MedicalValidationRequest request) { return service.saveDecisionDraft(id,request); }
}
