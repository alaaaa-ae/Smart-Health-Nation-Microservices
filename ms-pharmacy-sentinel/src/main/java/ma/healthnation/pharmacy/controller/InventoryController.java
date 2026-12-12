package ma.healthnation.pharmacy.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import ma.healthnation.pharmacy.service.InventoryService;
import ma.healthnation.pharmacy.service.InventoryService.Kind;
import ma.healthnation.pharmacy.service.InventoryService.JournalEntry;
import ma.healthnation.pharmacy.service.InventoryService.Movement;
import ma.healthnation.pharmacy.service.InventoryService.Stock;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/sentinel/pharmacist/offices/{office}/stocks")
class InventoryController {
    private final InventoryService inventory;
    private final PharmacyActorContextResolver actors;

    InventoryController(InventoryService inventory, PharmacyActorContextResolver actors) {
        this.inventory = inventory;
        this.actors = actors;
    }

    @GetMapping
    List<Stock> list(@AuthenticationPrincipal Jwt jwt, @PathVariable String office) {
        return inventory.list(actors.resolve(jwt, office).officeCode());
    }

    @GetMapping("/movements")
    List<JournalEntry> journal(@AuthenticationPrincipal Jwt jwt, @PathVariable String office) {
        return inventory.journal(actors.resolve(jwt, office).officeCode());
    }

    @GetMapping("/{medication}/movements")
    List<Movement> history(@AuthenticationPrincipal Jwt jwt, @PathVariable String office, @PathVariable UUID medication) {
        return inventory.history(actors.resolve(jwt, office).officeCode(), medication);
    }

    @PostMapping("/{medication}/movements")
    @ResponseStatus(HttpStatus.CREATED)
    Movement record(@AuthenticationPrincipal Jwt jwt, @PathVariable String office, @PathVariable UUID medication,
                    @Valid @RequestBody Change change) {
        return inventory.record(actors.resolve(jwt, office), medication, change.kind(), change.quantity(), change.reason());
    }

    @PutMapping("/{medication}/threshold")
    Threshold updateThreshold(@AuthenticationPrincipal Jwt jwt, @PathVariable String office,
                              @PathVariable UUID medication, @Valid @RequestBody Threshold threshold) {
        long saved = inventory.updateThreshold(actors.resolve(jwt, office), medication, threshold.reorderThreshold());
        return new Threshold(saved);
    }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail businessError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }

    record Change(@NotNull Kind kind, @NotNull @PositiveOrZero Long quantity, @Size(max = 500) String reason) {}
    record Threshold(@NotNull @PositiveOrZero Long reorderThreshold) {}
}
