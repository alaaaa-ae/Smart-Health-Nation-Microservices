package com.g4.msaigrc.service;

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
import com.g4.msaigrc.api.dto.RequirementUpdateRequest;
import com.g4.msaigrc.api.dto.RequirementResponse;
import com.g4.msaigrc.api.dto.RejectionRequest;
import com.g4.msaigrc.api.dto.RegistryItemResponse;
import com.g4.msaigrc.api.dto.RegistryStatsResponse;
import com.g4.msaigrc.api.dto.AiSystemLookupResponse;
import com.g4.msaigrc.api.dto.RegisteredAiSummaryResponse;
import com.g4.msaigrc.config.IntegrationClientProperties;
import com.g4.msaigrc.persistence.entity.NotificationEntity;
import com.g4.msaigrc.domain.NotificationType;
import com.g4.msaigrc.persistence.repository.NotificationRepository;
import com.g4.msaigrc.api.dto.RiskQuestionnaireRequest;
import com.g4.msaigrc.domain.AiSystemStatus;
import com.g4.msaigrc.domain.TransitionActor;
import com.g4.msaigrc.domain.RiskClass;
import com.g4.msaigrc.domain.RequirementCode;
import com.g4.msaigrc.domain.RequirementStatus;
import com.g4.msaigrc.persistence.entity.AiSystemEntity;
import com.g4.msaigrc.persistence.entity.AuditEventEntity;
import com.g4.msaigrc.persistence.entity.RiskQuestionnaireEntity;
import com.g4.msaigrc.persistence.entity.RiskClassificationEntity;
import com.g4.msaigrc.persistence.entity.ImpactAnalysisEntity;
import com.g4.msaigrc.persistence.entity.RequirementEntity;
import com.g4.msaigrc.persistence.repository.AiSystemRepository;
import com.g4.msaigrc.persistence.repository.AuditEventRepository;
import com.g4.msaigrc.persistence.repository.RiskQuestionnaireRepository;
import com.g4.msaigrc.persistence.repository.RiskClassificationRepository;
import com.g4.msaigrc.persistence.repository.ImpactAnalysisRepository;
import com.g4.msaigrc.persistence.repository.RequirementRepository;
import com.g4.msaigrc.security.OwnershipGuard;
import com.g4.msaigrc.web.ApiException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class DeclarationService {
    private static final String AI_SYSTEM_ENTITY_TYPE = "AI_SYSTEM";

    private final AiSystemRepository aiSystemRepository;
    private final RiskQuestionnaireRepository questionnaireRepository;
    private final AuditEventRepository auditEventRepository;
    private final DeclarationStateMachine stateMachine;
    private final OwnershipGuard ownershipGuard;
    private final RiskClassificationRepository classificationRepository;
    private final AutomaticRiskClassifier classifier;
    private final ImpactAnalysisRepository impactRepository;
    private final CndpOpinionPort cndpOpinionPort;
    private final RequirementRepository requirementRepository;
    private final NotificationRepository notificationRepository;
    private final IntegrationClientProperties integrationClientProperties;

    public DeclarationService(AiSystemRepository aiSystemRepository,
                              RiskQuestionnaireRepository questionnaireRepository,
                              AuditEventRepository auditEventRepository,
                              DeclarationStateMachine stateMachine,
                              OwnershipGuard ownershipGuard,
                              RiskClassificationRepository classificationRepository,
                              AutomaticRiskClassifier classifier, ImpactAnalysisRepository impactRepository,
                              CndpOpinionPort cndpOpinionPort, RequirementRepository requirementRepository,
                              NotificationRepository notificationRepository,
                              IntegrationClientProperties integrationClientProperties) {
        this.aiSystemRepository = aiSystemRepository;
        this.questionnaireRepository = questionnaireRepository;
        this.auditEventRepository = auditEventRepository;
        this.stateMachine = stateMachine;
        this.ownershipGuard = ownershipGuard;
        this.classificationRepository = classificationRepository;
        this.classifier = classifier;
        this.impactRepository = impactRepository;
        this.cndpOpinionPort = cndpOpinionPort;
        this.requirementRepository = requirementRepository;
        this.notificationRepository = notificationRepository;
        this.integrationClientProperties = integrationClientProperties;
    }

    @Transactional
    public DeclarationWriteResponse submit(DeclarationRequest request, TransitionActor actor, String correlationId) {
        UUID aiId = UUID.randomUUID();
        RiskQuestionnaireRequest answers = request.questionnaire();
        AiSystemEntity declaration = new AiSystemEntity(aiId, actor.uid(), clean(request.name()), clean(request.version()),
                clean(request.organization()), Boolean.TRUE.equals(request.publicSector()), clean(request.intendedUse()),
                clean(request.trainingDataSource()), AiSystemStatus.SUBMITTED);
        aiSystemRepository.saveAndFlush(declaration);
        questionnaireRepository.saveAndFlush(questionnaire(aiId, answers));
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "DECLARATION_CREATED",
                AI_SYSTEM_ENTITY_TYPE, aiId, Map.of("status", AiSystemStatus.SUBMITTED.name()), correlationId));

        List<String> missingFields = missingFields(declaration, questionnaireRepository.findById(aiId).orElse(null));
        if (!missingFields.isEmpty()) {
            declaration = stateMachine.transition(aiId, AiSystemStatus.INCOMPLETE, actor, correlationId);
            notificationRepository.save(new NotificationEntity(UUID.randomUUID(), declaration.getOwnerUid(),
                    NotificationType.INCOMPLETE_DECLARATION, aiId, "Déclaration incomplète. Champs manquants : " + String.join(", ", missingFields)));
        } else {
            declaration = stateMachine.transition(aiId, AiSystemStatus.PRE_CLASSIFIED, actor, correlationId);
            savePreclassification(aiId);
        }
        return writeResponse(declaration, missingFields);
    }

    @Transactional
    public DeclarationWriteResponse patch(UUID aiId, DeclarationPatchRequest patch,
                                          TransitionActor actor, String correlationId) {
        AiSystemEntity declaration = findForUpdate(aiId);
        ownershipGuard.requireOwner(declaration.getOwnerUid());
        requireEditable(declaration);

        List<String> changedFields = new ArrayList<>();
        String name = patch.name() == null ? declaration.getName() : clean(patch.name());
        String version = patch.version() == null ? declaration.getVersionLabel() : clean(patch.version());
        String organization = patch.organization() == null ? declaration.getOrganization() : clean(patch.organization());
        boolean publicSector = patch.publicSector() == null ? declaration.isPublicSector() : patch.publicSector();
        String intendedUse = patch.intendedUse() == null ? declaration.getIntendedUse() : clean(patch.intendedUse());
        String trainingDataSource = patch.trainingDataSource() == null
                ? declaration.getTrainingDataSource() : clean(patch.trainingDataSource());
        if (patch.name() != null) changedFields.add("name");
        if (patch.version() != null) changedFields.add("version");
        if (patch.organization() != null) changedFields.add("organization");
        if (patch.publicSector() != null) changedFields.add("publicSector");
        if (patch.intendedUse() != null) changedFields.add("intendedUse");
        if (patch.trainingDataSource() != null) changedFields.add("trainingDataSource");
        declaration.updateDeclarationFields(name, version, organization, publicSector, intendedUse, trainingDataSource);

        RiskQuestionnaireEntity questionnaire = questionnaireRepository.findById(aiId).orElse(null);
        questionnaire = patchQuestionnaire(aiId, questionnaire, patch.questionnaire(), changedFields);
        if (questionnaire != null && !questionnaireRepository.existsById(aiId)) {
            questionnaireRepository.save(questionnaire);
        }

        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "DECLARATION_UPDATED",
                AI_SYSTEM_ENTITY_TYPE, aiId, Map.of("changed_fields", List.copyOf(changedFields)), correlationId));

        List<String> missingFields = missingFields(declaration, questionnaire);
        if (declaration.getStatus() == AiSystemStatus.SUBMITTED && !missingFields.isEmpty()) {
            declaration = stateMachine.transition(aiId, AiSystemStatus.INCOMPLETE, actor, correlationId);
        }
        return writeResponse(declaration, missingFields);
    }

    @Transactional
    public DeclarationWriteResponse resubmit(UUID aiId, TransitionActor actor, String correlationId) {
        AiSystemEntity declaration = findForUpdate(aiId);
        ownershipGuard.requireOwner(declaration.getOwnerUid());
        if (declaration.getStatus() != AiSystemStatus.INCOMPLETE) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID",
                    "Seule une déclaration incomplète peut être soumise à nouveau.");
        }

        declaration = stateMachine.transition(aiId, AiSystemStatus.SUBMITTED, actor, correlationId);
        List<String> missingFields = missingFields(declaration, questionnaireRepository.findById(aiId).orElse(null));
        if (!missingFields.isEmpty()) {
            declaration = stateMachine.transition(aiId, AiSystemStatus.INCOMPLETE, actor, correlationId);
            notificationRepository.save(new NotificationEntity(UUID.randomUUID(), declaration.getOwnerUid(),
                    NotificationType.INCOMPLETE_DECLARATION, aiId, "Déclaration toujours incomplète. Champs manquants : " + String.join(", ", missingFields)));
        } else {
            declaration = stateMachine.transition(aiId, AiSystemStatus.PRE_CLASSIFIED, actor, correlationId);
            savePreclassification(aiId);
        }
        return writeResponse(declaration, missingFields);
    }

    @Transactional(readOnly = true)
    public PageResponse<DeclarationListItemResponse> listMine(String ownerUid, int page, int size) {
        ownershipGuard.requireOwner(ownerUid);
        if (page < 0 || size < 1 || size > 100) {
            throw new ApiException.BadRequest("VALIDATION_ERROR", "La pagination demandée est invalide.");
        }
        Page<AiSystemEntity> declarations = aiSystemRepository
                .findAllByOwnerUidOrderByDeclaredAtDesc(ownerUid, PageRequest.of(page, size));
        List<DeclarationListItemResponse> content = declarations.getContent().stream()
                .map(DeclarationService::listItem)
                .toList();
        return new PageResponse<>(content, declarations.getNumber(), declarations.getSize(), declarations.getTotalElements());
    }

    @Transactional(readOnly = true)
    public Page<AgentQueueItemResponse> agentQueue(boolean mine, int page, int size) {
        validatePage(page, size);
        String uid = ownershipGuard.currentUid();
        Page<AiSystemEntity> rows = mine
                ? aiSystemRepository.findAllByStatusAndAssignedAgentUid(AiSystemStatus.ASSIGNED, uid, PageRequest.of(page, size))
                : aiSystemRepository.findAllByStatusIn(List.of(AiSystemStatus.PRE_CLASSIFIED, AiSystemStatus.ASSIGNED),
                        PageRequest.of(page, size, Sort.by("declaredAt").ascending()));
        return rows.map(ai -> queueItem(ai, classificationRepository.findByAiSystemId(ai.getId()).orElse(null)));
    }

    @Transactional
    public AgentQueueItemResponse claim(UUID id, TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id);
        if (ai.getStatus() != AiSystemStatus.PRE_CLASSIFIED) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "Cette déclaration n'est plus disponible.");
        }
        ai = stateMachine.transition(id, AiSystemStatus.ASSIGNED, actor, correlationId);
        ai.claim(actor.uid());
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "DECLARATION_CLAIMED",
                AI_SYSTEM_ENTITY_TYPE, id, Map.of("agent_uid", actor.uid()), correlationId));
        return queueItem(ai, classificationRepository.findByAiSystemId(id).orElse(null));
    }

    @Transactional
    public ClassificationResponse validateClassification(UUID id, ClassificationValidationRequest request,
                                                         TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id);
        if (ai.getStatus() != AiSystemStatus.ASSIGNED || !actor.uid().equals(ai.getAssignedAgentUid())) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "Cette déclaration ne vous est pas attribuée.");
        }
        RiskClassificationEntity classification = classificationRepository.findByAiSystemId(id)
                .orElseThrow(() -> new ApiException.Conflict("RISK_CLASS_NOT_VALIDATED", "La pré-classification est introuvable."));
        String justification = clean(request.justification());
        if (request.riskClass() != classification.getAutoClass() && justification == null) {
            throw new ApiException.BadRequest("VALIDATION_ERROR", "Une justification est obligatoire pour modifier la classe.");
        }
        classification.validate(request.riskClass(), actor.uid(), justification);
        ai = stateMachine.transition(id, AiSystemStatus.CLASSIFIED, actor, correlationId);
        for (RequirementCode code : RequirementCode.values()) requirementRepository.save(new RequirementEntity(UUID.randomUUID(), id, code));
        if (request.riskClass() != RiskClass.HIGH) ai = stateMachine.transition(id, AiSystemStatus.REQUIREMENTS_REVIEW, actor, correlationId);
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "RISK_CLASS_VALIDATED",
                AI_SYSTEM_ENTITY_TYPE, id, Map.of("auto_class", classification.getAutoClass().name(),
                "validated_class", request.riskClass().name(), "overridden", classification.isOverridden(),
                "justification", justification == null ? "" : justification), correlationId));
        return classificationResponse(ai, classification, true);
    }

    @Transactional(readOnly = true)
    public ClassificationResponse getClassification(UUID id) {
        AiSystemEntity ai = aiSystemRepository.findById(id)
                .orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
        ownershipGuard.requireOwnerOrAgencyAgent(ai.getOwnerUid());
        RiskClassificationEntity classification = classificationRepository.findByAiSystemId(id)
                .orElseThrow(() -> new ApiException.Conflict("RISK_CLASS_NOT_VALIDATED", "La classification n'est pas disponible."));
        boolean agent = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication()
                .getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_AGENT_AGENCE"));
        return classificationResponse(ai, classification, agent || classification.getValidatedClass() != null);
    }

    @Transactional(readOnly = true)
    public ClassificationResponse getVisibleRiskClass(UUID id) {
        AiSystemEntity ai = aiSystemRepository.findById(id)
                .orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
        ownershipGuard.requireOwnerOrAgencyAgent(ai.getOwnerUid());
        RiskClassificationEntity classification = classificationRepository.findByAiSystemId(id)
                .orElseThrow(() -> new ApiException.Conflict("RISK_CLASS_NOT_VALIDATED", "La classe de risque n'a pas encore été validée."));
        if (classification.getValidatedClass() == null) throw new ApiException.Conflict("RISK_CLASS_NOT_VALIDATED", "La classe de risque n'a pas encore été validée.");
        return classificationResponse(ai, classification, false);
    }

    @Transactional
    public ImpactAnalysisResponse createImpactAnalysis(UUID id, ImpactAnalysisRequest request,
                                                       TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id);
        RiskClassificationEntity classification = classificationRepository.findByAiSystemId(id)
                .orElseThrow(() -> new ApiException.Conflict("RISK_CLASS_NOT_VALIDATED", "La classe de risque n'est pas validée."));
        if (classification.getValidatedClass() != RiskClass.HIGH) {
            throw new ApiException.BusinessRule(HttpStatus.UNPROCESSABLE_ENTITY, "IMPACT_ANALYSIS_NOT_APPLICABLE", "L'analyse d'impact est réservée aux IA à haut risque.");
        }
        if (!actor.uid().equals(ai.getAssignedAgentUid()) || ai.getStatus() != AiSystemStatus.CLASSIFIED) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "L'analyse doit être créée par l'agent attribué après classification.");
        }
        ImpactAnalysisEntity analysis = impactRepository.save(new ImpactAnalysisEntity(UUID.randomUUID(), id,
                request.content().trim(), actor.uid()));
        ai = stateMachine.transition(id, AiSystemStatus.IMPACT_ANALYSIS, actor, correlationId);
        cndpOpinionPort.requestOpinion(id, analysis.getId());
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "IMPACT_ANALYSIS_CREATED",
                AI_SYSTEM_ENTITY_TYPE, id, Map.of("analysis_id", analysis.getId().toString(), "cndp_opinion_requested", true), correlationId));
        return impactResponse(analysis);
    }

    @Transactional
    public ImpactAnalysisResponse recordCndpOpinion(UUID id, UUID analysisId, CndpOpinionRequest request,
                                                    TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id);
        if (ai.getStatus() != AiSystemStatus.IMPACT_ANALYSIS || !actor.uid().equals(ai.getAssignedAgentUid())) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "Aucune analyse d'impact attribuée ne peut recevoir cet avis.");
        }
        ImpactAnalysisEntity analysis = impactRepository.findById(analysisId)
                .filter(item -> item.getAiSystemId().equals(id))
                .orElseThrow(() -> new ApiException.NotFound("IMPACT_ANALYSIS_NOT_FOUND", "Cette analyse est introuvable."));
        if (analysis.getCndpOpinionAt() != null) throw new ApiException.Conflict("CNDP_OPINION_ALREADY_RECORDED", "L'avis CNDP est déjà enregistré.");
        String opinion = request.opinion().trim();
        cndpOpinionPort.receiveOpinion(id, analysisId, opinion);
        analysis.recordCndpOpinion(opinion);
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "CNDP_OPINION_RECORDED",
                AI_SYSTEM_ENTITY_TYPE, id, Map.of("analysis_id", analysisId.toString(), "opinion_recorded", true), correlationId));
        ai = stateMachine.transition(id, AiSystemStatus.REQUIREMENTS_REVIEW, actor, correlationId);
        return impactResponse(analysis);
    }

    @Transactional(readOnly = true)
    public List<RequirementResponse> getRequirements(UUID id) {
        AiSystemEntity ai = aiSystemRepository.findById(id).orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
        ownershipGuard.requireOwnerOrAgencyAgent(ai.getOwnerUid());
        return requirementRepository.findAllByAiSystemIdOrderByCodeAsc(id).stream().map(DeclarationService::requirementResponse).toList();
    }

    @Transactional
    public RequirementResponse updateRequirement(UUID id, RequirementCode code, RequirementUpdateRequest request, TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id);
        requireAssignedAgent(ai, actor);
        if (ai.getStatus() != AiSystemStatus.REQUIREMENTS_REVIEW) throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "La vérification des exigences n'est pas ouverte.");
        if (code == RequirementCode.PRIOR_CERTIFICATION && classificationRepository.findByAiSystemId(id).map(RiskClassificationEntity::getValidatedClass).orElse(null) != RiskClass.HIGH)
            throw new ApiException.BadRequest("VALIDATION_ERROR", "La certification préalable ne s'applique qu'aux IA à haut risque.");
        RequirementEntity item = requirementRepository.findAllByAiSystemIdOrderByCodeAsc(id).stream().filter(r -> r.getCode() == code).findFirst()
                .orElseThrow(() -> new ApiException.NotFound("REQUIREMENT_NOT_FOUND", "Cette exigence est introuvable."));
        item.record(request.status(), clean(request.comment()), actor.uid());
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "REQUIREMENT_UPDATED", AI_SYSTEM_ENTITY_TYPE, id,
                Map.of("code", code.name(), "status", request.status().name(), "comment", request.comment() == null ? "" : request.comment()), correlationId));
        return requirementResponse(item);
    }

    @Transactional
    public void reject(UUID id, RejectionRequest request, TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id); requireAssignedAgent(ai, actor);
        if (ai.getStatus() != AiSystemStatus.REQUIREMENTS_REVIEW) throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "Le refus n'est possible que pendant la revue des exigences.");
        ai.reject(request.reason().trim());
        stateMachine.transition(id, AiSystemStatus.REJECTED, actor, correlationId);
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "DECLARATION_REJECTED", AI_SYSTEM_ENTITY_TYPE, id,
                Map.of("reason", request.reason().trim()), correlationId));
        notificationRepository.save(new NotificationEntity(UUID.randomUUID(), ai.getOwnerUid(), NotificationType.REFUSAL, id,
                "Votre déclaration a été refusée : " + request.reason().trim()));
    }

    @Transactional
    public void publish(UUID id, TransitionActor actor, String correlationId) {
        AiSystemEntity ai = findForUpdate(id); requireAssignedAgent(ai, actor);
        if (ai.getStatus() != AiSystemStatus.REQUIREMENTS_REVIEW) throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "La publication n'est pas disponible.");
        List<RequirementEntity> requirements = requirementRepository.findAllByAiSystemIdOrderByCodeAsc(id);
        if (requirements.stream().filter(r -> r.getCode() != RequirementCode.PRIOR_CERTIFICATION || isHighRisk(id)).anyMatch(r -> r.getStatus() != RequirementStatus.COMPLIANT))
            throw new ApiException.BusinessRule(HttpStatus.UNPROCESSABLE_ENTITY, "REQUIREMENTS_NOT_COMPLIANT", "Toutes les exigences applicables doivent être conformes.");
        if (isHighRisk(id) && impactRepository.findAllByAiSystemIdOrderByCreatedAtAsc(id).stream().noneMatch(a -> a.getCndpOpinionAt() != null))
            throw new ApiException.BusinessRule(HttpStatus.UNPROCESSABLE_ENTITY, "IMPACT_ANALYSIS_REQUIRED", "Une analyse avec avis CNDP est obligatoire pour une IA à haut risque.");
        stateMachine.transition(id, AiSystemStatus.REGISTERED, actor, correlationId);
        auditEventRepository.save(new AuditEventEntity(actor.uid(), actor.roles(), "DECLARATION_PUBLISHED", AI_SYSTEM_ENTITY_TYPE, id, Map.of(), correlationId));
        notificationRepository.save(new NotificationEntity(UUID.randomUUID(), ai.getOwnerUid(), NotificationType.REGISTERED, id,
                "Votre déclaration a été publiée dans le registre."));
        notificationRepository.save(new NotificationEntity(UUID.randomUUID(), ai.getOwnerUid(), NotificationType.CERTIFICATION_INVITATION, id,
                "Vous pouvez ouvrir un dossier de certification pour cette IA dans le service S2."));
    }

    @Transactional(readOnly = true)
    public Page<RegistryItemResponse> registry(String q, RiskClass riskClass, int page, int size) {
        validatePage(page, size);
        return aiSystemRepository.searchRegistry(AiSystemStatus.REGISTERED, clean(q), riskClass, PageRequest.of(page, size, Sort.by("registeredAt").descending()))
                .map(ai -> new RegistryItemResponse(ai.getId(), ai.getName(), ai.getVersionLabel(), ai.getOrganization(), ai.isPublicSector(),
                        classificationRepository.findByAiSystemId(ai.getId()).map(RiskClassificationEntity::getValidatedClass).orElse(null), ai.getRegisteredAt()));
    }

    @Transactional(readOnly = true)
    public RegistryStatsResponse registryStats() {
        List<AiSystemEntity> all = aiSystemRepository.findAllByStatus(AiSystemStatus.REGISTERED, PageRequest.of(0, Integer.MAX_VALUE)).getContent();
        long low=0, medium=0, high=0, pub=0;
        for (AiSystemEntity ai : all) {
            RiskClass c=classificationRepository.findByAiSystemId(ai.getId()).map(RiskClassificationEntity::getValidatedClass).orElse(null);
            if(c==RiskClass.LOW)low++; else if(c==RiskClass.MEDIUM)medium++; else if(c==RiskClass.HIGH)high++;
            if(ai.isPublicSector())pub++;
        }
        return new RegistryStatsResponse(all.size(),low,medium,high,pub);
    }

    @Transactional(readOnly = true)
    public AiSystemLookupResponse getAiSystemForIntegration(UUID id, String subject) {
        AiSystemEntity ai = aiSystemRepository.findById(id)
                .orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
        if (!integrationClientProperties.trustsSubject(subject)) {
            ownershipGuard.requireOwnerOrAgencyAgent(ai.getOwnerUid());
        }
        RiskClass validatedClass = classificationRepository.findByAiSystemId(id)
                .map(RiskClassificationEntity::getValidatedClass).orElse(null);
        return new AiSystemLookupResponse(ai.getId(), ai.getName(), ai.getVersionLabel(), ai.getOrganization(),
                ai.isPublicSector(), validatedClass, ai.getStatus(), validatedClass == RiskClass.HIGH, ai.getOwnerUid());
    }

    @Transactional(readOnly = true)
    public PageResponse<RegisteredAiSummaryResponse> listRegisteredAiSystems(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ApiException.BadRequest("VALIDATION_ERROR", "page doit être positif et size doit être compris entre 1 et 100.");
        }
        Page<AiSystemEntity> registered = aiSystemRepository.findAllByStatusOrderByRegisteredAtDesc(
                AiSystemStatus.REGISTERED, PageRequest.of(page, size));
        List<RegisteredAiSummaryResponse> content = registered.getContent().stream()
                .map(ai -> new RegisteredAiSummaryResponse(ai.getId(), ai.getName(), ai.getVersionLabel(),
                        classificationRepository.findByAiSystemId(ai.getId())
                                .map(RiskClassificationEntity::getValidatedClass).orElse(null)))
                .toList();
        return new PageResponse<>(content, page, size, registered.getTotalElements());
    }

    private boolean isHighRisk(UUID id) { return classificationRepository.findByAiSystemId(id).map(RiskClassificationEntity::getValidatedClass).orElse(null)==RiskClass.HIGH; }
    private static void requireAssignedAgent(AiSystemEntity ai, TransitionActor actor) { if(!actor.uid().equals(ai.getAssignedAgentUid())) throw new ApiException.Conflict("DECLARATION_STATE_INVALID", "Cette déclaration ne vous est pas attribuée."); }
    private static RequirementResponse requirementResponse(RequirementEntity r) { return new RequirementResponse(r.getAiSystemId(),r.getCode(),r.getStatus(),r.getComment(),r.getCheckedByUid(),r.getCheckedAt()); }

    @Transactional(readOnly = true)
    public List<ImpactAnalysisResponse> listImpactAnalyses(UUID id) {
        AiSystemEntity ai = aiSystemRepository.findById(id)
                .orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
        ownershipGuard.requireOwnerOrAgencyAgent(ai.getOwnerUid());
        return impactRepository.findAllByAiSystemIdOrderByCreatedAtAsc(id).stream().map(DeclarationService::impactResponse).toList();
    }

    private static ImpactAnalysisResponse impactResponse(ImpactAnalysisEntity analysis) {
        return new ImpactAnalysisResponse(analysis.getId(), analysis.getAiSystemId(), analysis.getContent(),
                analysis.getCndpOpinion(), analysis.getCndpOpinionAt(), analysis.getCreatedByUid(), analysis.getCreatedAt());
    }

    private void savePreclassification(UUID id) {
        RiskQuestionnaireEntity answers = questionnaireRepository.findById(id).orElseThrow();
        RiskClass risk = classifier.classify(new AutomaticRiskClassifier.Answers(answers.getInfluencesClinicalDecision(),
                answers.getHumanOversight(), answers.getPatientImpact()));
        classificationRepository.save(new RiskClassificationEntity(UUID.randomUUID(), id, risk));
    }

    private static ClassificationResponse classificationResponse(AiSystemEntity ai, RiskClassificationEntity c, boolean showAuto) {
        return new ClassificationResponse(ai.getId(), ai.getStatus(), c.getValidatedClass(),
                showAuto ? c.getAutoClass() : null, c.getValidatedClass() != null, c.isOverridden(),
                c.getJustification(), c.getValidatedByUid(), c.getValidatedAt());
    }

    private static AgentQueueItemResponse queueItem(AiSystemEntity ai, RiskClassificationEntity c) {
        return new AgentQueueItemResponse(ai.getId(), ai.getName(), ai.getOrganization(), ai.getStatus(),
                c == null ? null : c.getAutoClass(), ai.getAssignedAgentUid(), ai.getSubmittedAt());
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw new ApiException.BadRequest("VALIDATION_ERROR", "La pagination demandée est invalide.");
    }

    private AiSystemEntity findForUpdate(UUID aiId) {
        return aiSystemRepository.findByIdForUpdate(aiId)
                .orElseThrow(() -> new ApiException.NotFound("AI_SYSTEM_NOT_FOUND", "Cette déclaration est introuvable."));
    }

    private static void requireEditable(AiSystemEntity declaration) {
        if (declaration.getStatus() != AiSystemStatus.SUBMITTED && declaration.getStatus() != AiSystemStatus.INCOMPLETE) {
            throw new ApiException.Conflict("DECLARATION_STATE_INVALID",
                    "Cette déclaration ne peut plus être modifiée.");
        }
    }

    private RiskQuestionnaireEntity patchQuestionnaire(UUID aiId, RiskQuestionnaireEntity current,
                                                      RiskQuestionnaireRequest patch, List<String> changedFields) {
        if (patch == null) return current;
        Boolean clinicalDecision = patch.influencesClinicalDecision() != null
                ? patch.influencesClinicalDecision() : current == null ? null : current.getInfluencesClinicalDecision();
        Boolean humanOversight = patch.humanOversight() != null
                ? patch.humanOversight() : current == null ? null : current.getHumanOversight();
        var impact = patch.patientImpact() != null ? patch.patientImpact() : current == null ? null : current.getPatientImpact();
        if (patch.influencesClinicalDecision() != null) changedFields.add("questionnaire.influencesClinicalDecision");
        if (patch.humanOversight() != null) changedFields.add("questionnaire.humanOversight");
        if (patch.patientImpact() != null) changedFields.add("questionnaire.patientImpact");
        if (current == null) return new RiskQuestionnaireEntity(aiId, clinicalDecision, humanOversight, impact);
        current.updateAnswers(clinicalDecision, humanOversight, impact);
        return current;
    }

    private static RiskQuestionnaireEntity questionnaire(UUID aiId, RiskQuestionnaireRequest answers) {
        if (answers == null) return new RiskQuestionnaireEntity(aiId, null, null, null);
        return new RiskQuestionnaireEntity(aiId, answers.influencesClinicalDecision(),
                answers.humanOversight(), answers.patientImpact());
    }

    private static List<String> missingFields(AiSystemEntity declaration, RiskQuestionnaireEntity questionnaire) {
        List<String> missing = new ArrayList<>();
        if (blank(declaration.getName())) missing.add("name");
        if (blank(declaration.getOrganization())) missing.add("organization");
        if (blank(declaration.getIntendedUse())) missing.add("intendedUse");
        if (questionnaire == null || questionnaire.getInfluencesClinicalDecision() == null) {
            missing.add("questionnaire.influencesClinicalDecision");
        }
        if (questionnaire == null || questionnaire.getHumanOversight() == null) {
            missing.add("questionnaire.humanOversight");
        }
        if (questionnaire == null || questionnaire.getPatientImpact() == null) {
            missing.add("questionnaire.patientImpact");
        }
        return List.copyOf(missing);
    }

    private static DeclarationWriteResponse writeResponse(AiSystemEntity declaration, List<String> missingFields) {
        return new DeclarationWriteResponse(declaration.getId(), declaration.getStatus(), missingFields.isEmpty(),
                missingFields, declaration.getIncompleteDeadline());
    }

    private static DeclarationListItemResponse listItem(AiSystemEntity declaration) {
        return new DeclarationListItemResponse(declaration.getId(), declaration.getName(),
                declaration.getVersionLabel(), declaration.getOrganization(), declaration.isPublicSector(),
                declaration.getStatus(), declaration.getDeclaredAt(), declaration.getSubmittedAt(),
                declaration.getIncompleteDeadline());
    }

    private static String clean(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
