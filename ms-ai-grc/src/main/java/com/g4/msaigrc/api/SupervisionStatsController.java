package com.g4.msaigrc.api;

import com.g4.msaigrc.api.dto.SupervisionStatsResponse;
import com.g4.msaigrc.service.SupervisionStatsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ai-grc/stats")
@Tag(name = "Supervision")
@SecurityRequirement(name = "bearerAuth")
public class SupervisionStatsController {
    private final SupervisionStatsService stats;

    public SupervisionStatsController(SupervisionStatsService stats) {
        this.stats = stats;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Statistiques agrégées de gouvernance pour le Health Data Hub",
            description = "Réservé aux clients de service autorisés avec le scope stats.read. Aucun identifiant individuel n’est exposé.")
    public SupervisionStatsResponse stats() {
        return stats.snapshot();
    }
}
