package com.g4.msaigrc.api;

import com.g4.msaigrc.api.dto.DeclarationListItemResponse;
import com.g4.msaigrc.api.dto.DeclarationPatchRequest;
import com.g4.msaigrc.api.dto.DeclarationRequest;
import com.g4.msaigrc.api.dto.DeclarationWriteResponse;
import com.g4.msaigrc.api.dto.PageResponse;
import com.g4.msaigrc.api.dto.AgentQueueItemResponse;
import com.g4.msaigrc.api.dto.ClassificationResponse;
import com.g4.msaigrc.api.dto.ClassificationValidationRequest;
import com.g4.msaigrc.api.dto.ImpactAnalysisRequest;
import com.g4.msaigrc.api.dto.CndpOpinionRequest;
import com.g4.msaigrc.api.dto.ImpactAnalysisResponse;
import com.g4.msaigrc.api.dto.RequirementResponse;
import com.g4.msaigrc.api.dto.RequirementUpdateRequest;
import com.g4.msaigrc.api.dto.RejectionRequest;
import com.g4.msaigrc.api.dto.RegistryItemResponse;
import com.g4.msaigrc.api.dto.RegistryStatsResponse;
import com.g4.msaigrc.api.dto.AiSystemLookupResponse;
import com.g4.msaigrc.domain.RequirementCode;
import com.g4.msaigrc.domain.RiskClass;
import com.g4.msaigrc.config.CorrelationIdFilter;
import com.g4.msaigrc.domain.TransitionActor;
import com.g4.msaigrc.security.AuthenticatedActorResolver;
import com.g4.msaigrc.service.DeclarationService;
import com.g4.msaigrc.web.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.data.domain.Page;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

@RestController
@RequestMapping("/api/v1/ai-grc/ai-systems")
@SecurityRequirement(name = "bearerAuth")
public class DeclarationController {
    private final DeclarationService declarationService;

    public DeclarationController(DeclarationService declarationService) {
        this.declarationService = declarationService;
    }

    @PostMapping
    public ResponseEntity<DeclarationWriteResponse> submit(
            @Valid @RequestBody DeclarationRequest request,
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest servletRequest) {
        DeclarationWriteResponse response = declarationService.submit(request, actor(jwt), correlationId(servletRequest));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(response.aiId()).toUri();
        return ResponseEntity.created(location).body(response);
    }

    @PatchMapping("/{id}")
    public DeclarationWriteResponse patch(
            @PathVariable UUID id,
            @Valid @RequestBody DeclarationPatchRequest request,
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest servletRequest) {
        return declarationService.patch(id, request, actor(jwt), correlationId(servletRequest));
    }

    @PostMapping("/{id}/resubmit")
    public DeclarationWriteResponse resubmit(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest servletRequest) {
        return declarationService.resubmit(id, actor(jwt), correlationId(servletRequest));
    }

    @GetMapping
    public PageResponse<DeclarationListItemResponse> listMine(
            @RequestParam(defaultValue = "me") String owner,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal Jwt jwt) {
        if (!"me".equals(owner)) {
            throw new ApiException.BadRequest("VALIDATION_ERROR", "Le filtre owner doit être égal à me.");
        }
        return declarationService.listMine(jwt.getClaimAsString("uid"), page, size);
    }

    @GetMapping("/queue")
    public Page<AgentQueueItemResponse> agentQueue(@RequestParam(defaultValue = "false") boolean mine,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        return declarationService.agentQueue(mine, page, size);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read an AI declaration", description = "Owner or agency agent only. S2 uses this contract to read the validated risk class; the automatic class is never returned. S2 should open a dossier only after status REGISTERED.")
    public AiSystemLookupResponse getAiSystem(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return declarationService.getAiSystemForIntegration(id, jwt.getSubject());
    }

    @GetMapping("/registered")
    @Operation(summary = "List registered AI systems for trusted integrations",
            description = "Returns only aiId, name, version, and validated riskClass for REGISTERED declarations. Requires a configured integration client token.")
    public PageResponse<com.g4.msaigrc.api.dto.RegisteredAiSummaryResponse> registeredAiSystems(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "100") int size) {
        return declarationService.listRegisteredAiSystems(page, size);
    }

    @PostMapping("/{id}/claim")
    public AgentQueueItemResponse claim(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                        HttpServletRequest request) {
        return declarationService.claim(id, actor(jwt), correlationId(request));
    }

    @GetMapping("/{id}/risk-classification")
    public ClassificationResponse classification(@PathVariable UUID id) {
        return declarationService.getClassification(id);
    }

    @PostMapping("/{id}/risk-classification/validate")
    public ClassificationResponse validate(@PathVariable UUID id,
            @Valid @RequestBody ClassificationValidationRequest body, @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest request) {
        return declarationService.validateClassification(id, body, actor(jwt), correlationId(request));
    }

    @GetMapping("/{id}/risk-class")
    public ClassificationResponse riskClass(@PathVariable UUID id) {
        return declarationService.getVisibleRiskClass(id);
    }

    @GetMapping("/{id}/impact-analyses")
    public java.util.List<ImpactAnalysisResponse> impactAnalyses(@PathVariable UUID id) {
        return declarationService.listImpactAnalyses(id);
    }

    @PostMapping("/{id}/impact-analyses")
    public ImpactAnalysisResponse createImpactAnalysis(@PathVariable UUID id,
            @Valid @RequestBody ImpactAnalysisRequest body, @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest request) {
        return declarationService.createImpactAnalysis(id, body, actor(jwt), correlationId(request));
    }

    @PatchMapping("/{id}/impact-analyses/{analysisId}")
    public ImpactAnalysisResponse recordCndpOpinion(@PathVariable UUID id, @PathVariable UUID analysisId,
            @Valid @RequestBody CndpOpinionRequest body, @AuthenticationPrincipal Jwt jwt,
            HttpServletRequest request) {
        return declarationService.recordCndpOpinion(id, analysisId, body, actor(jwt), correlationId(request));
    }

    @GetMapping("/{id}/requirements")
    public java.util.List<RequirementResponse> requirements(@PathVariable UUID id) { return declarationService.getRequirements(id); }

    @PatchMapping("/{id}/requirements/{code}")
    public RequirementResponse updateRequirement(@PathVariable UUID id, @PathVariable RequirementCode code,
            @Valid @RequestBody RequirementUpdateRequest body, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        return declarationService.updateRequirement(id, code, body, actor(jwt), correlationId(request));
    }

    @PostMapping("/{id}/reject")
    public void reject(@PathVariable UUID id, @Valid @RequestBody RejectionRequest body,
            @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        declarationService.reject(id, body, actor(jwt), correlationId(request));
    }

    @PostMapping("/{id}/publish")
    public void publish(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt, HttpServletRequest request) {
        declarationService.publish(id, actor(jwt), correlationId(request));
    }


    private static TransitionActor actor(Jwt jwt) {
        return AuthenticatedActorResolver.from(jwt);
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE_NAME);
        if (value instanceof String correlationId) return correlationId;
        throw new IllegalStateException("Correlation ID filter did not set a request id.");
    }
}
