package ma.smarthealth.g5.discharge.service;

import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.domain.DischargeEvent;
import ma.smarthealth.g5.discharge.domain.DischargeInvoice;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStatusTransitionPolicy;
import ma.smarthealth.g5.discharge.domain.DischargeStep;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.domain.InvoiceRecordStatus;
import ma.smarthealth.g5.discharge.domain.InvoiceStatus;
import ma.smarthealth.g5.discharge.dto.DepartureConfirmationResponse;
import ma.smarthealth.g5.discharge.dto.DischargeDetailsDto;
import ma.smarthealth.g5.discharge.dto.DischargeDossierUpdatedEvent;
import ma.smarthealth.g5.discharge.dto.DischargeEventDto;
import ma.smarthealth.g5.discharge.dto.DischargeStepDto;
import ma.smarthealth.g5.discharge.dto.DischargeSummaryDto;
import ma.smarthealth.g5.discharge.dto.EncounterSummaryDto;
import ma.smarthealth.g5.discharge.dto.InvoiceResponseDto;
import ma.smarthealth.g5.discharge.dto.PatientSummaryDto;
import ma.smarthealth.g5.discharge.exception.ApiException;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;
import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import ma.smarthealth.g5.discharge.repository.DischargeInvoiceRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.security.ReceptionistContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.util.List;

@Service
public class DischargeReceptionService {

    private final DischargeWorkflowRepository workflowRepository;
    private final DischargeStepRepository stepRepository;
    private final DischargeEventRepository eventRepository;
    private final DischargeInvoiceRepository invoiceRepository;
    private final InvoiceGenerationService invoiceGenerationService;
    private final KafkaEventPreviewService kafkaEventPreviewService;
    private final G4DpiClient g4DpiClient;
    private final ApplicationEventPublisher events;

    public DischargeReceptionService(
        DischargeWorkflowRepository workflowRepository,
        DischargeStepRepository stepRepository,
        DischargeEventRepository eventRepository,
        DischargeInvoiceRepository invoiceRepository,
        InvoiceGenerationService invoiceGenerationService,
        KafkaEventPreviewService kafkaEventPreviewService,
        G4DpiClient g4DpiClient,
        ApplicationEventPublisher events
    ) {
        this.workflowRepository = workflowRepository;
        this.stepRepository = stepRepository;
        this.eventRepository = eventRepository;
        this.invoiceRepository = invoiceRepository;
        this.invoiceGenerationService = invoiceGenerationService;
        this.kafkaEventPreviewService = kafkaEventPreviewService;
        this.g4DpiClient = g4DpiClient;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<DischargeSummaryDto> listDischarges(ReceptionistContext ctx, DischargeStatus status) {
        List<DischargeWorkflow> workflows = status != null
            ? workflowRepository.findByHospitalIdAndStatusOrderByUpdatedAtDesc(ctx.activeHospitalId(), status)
            : workflowRepository.findByHospitalIdOrderByUpdatedAtDesc(ctx.activeHospitalId());
        return workflows.stream().map(this::toSummaryDto).toList();
    }

    @Transactional(readOnly = true)
    public DischargeDetailsDto getDetails(Long dischargeId, ReceptionistContext ctx) {
        DischargeWorkflow workflow = loadAuthorizedWorkflow(dischargeId, ctx);

        PatientSummaryDto patient = null;
        EncounterSummaryDto encounter = null;
        try {
            patient = g4DpiClient.findPatientByIns(workflow.getPatientIns()).orElse(null);
            encounter = g4DpiClient.findEncounterById(workflow.getEncounterId()).orElse(null);
        } catch (DpiServiceUnavailableException | RestClientException ex) {
            // The administrative workflow remains available while the DPI is unavailable.
        } catch (ApiException ex) {
            if (!ex.getStatus().is5xxServerError()) throw ex;
        }

        List<DischargeStepDto> steps = stepRepository.findByDischargeIdOrderByIdAsc(dischargeId).stream()
            .map(this::toStepDto)
            .toList();

        DischargeInvoice invoice = invoiceRepository.findByDischargeId(dischargeId).orElse(null);
        InvoiceResponseDto invoiceDto = invoice != null ? invoiceGenerationService.toDto(invoice) : null;

        List<DischargeEventDto> events = eventRepository.findByDischargeIdOrderByCreatedAtDesc(dischargeId).stream()
            .map(this::toEventDto)
            .toList();

        DischargeDossierUpdatedEvent kafkaPreview = kafkaEventPreviewService.buildPreview(workflow, invoice);

        return new DischargeDetailsDto(
            toSummaryDto(workflow),
            patient,
            encounter,
            steps,
            invoiceDto,
            events,
            kafkaPreview,
            patient != null && encounter != null
        );
    }

    @Transactional
    public DepartureConfirmationResponse confirmDeparture(Long dischargeId, ReceptionistContext ctx) {
        DischargeWorkflow workflow = workflowRepository.findLockedById(dischargeId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DISCHARGE_NOT_FOUND", "Dossier de sortie introuvable."));
        if (!ctx.canAccessHospital(workflow.getHospitalId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "HOSPITAL_FORBIDDEN", "Accès interdit pour cet établissement.");
        }

        if (DischargeStatusTransitionPolicy.isTerminal(workflow.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_COMPLETED", "Le départ a déjà été confirmé.");
        }

        if (workflow.getStatus() != DischargeStatus.WAITING_DEPARTURE
            && workflow.getStatus() != DischargeStatus.WAITING_PUBLICATION
            && workflow.getStatus() != DischargeStatus.WAITING_G4_SYNC) {
            throw new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "INVALID_STATUS_FOR_DEPARTURE",
                "Le dossier doit être prêt au départ ou en attente de publication Kafka."
            );
        }
        if (workflow.getMedicalValidatedAt() == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "MEDICAL_VALIDATION_MISSING", "La validation médicale est requise avant le départ.");
        }

        DischargeInvoice invoice = invoiceRepository.findByDischargeId(dischargeId)
            .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVOICE_REQUIRED", "Générez la facture de sortie avant de confirmer le départ."));
        if (invoice.getStatus() != InvoiceRecordStatus.GENERATED
            || invoice.getIssuedBy() == null || invoice.getIssuedBy().isBlank()
            || invoice.getLines() == null || invoice.getLines().isEmpty()
            || !workflow.getPatientIns().equals(invoice.getPatientIns())
            || !workflow.getEncounterId().equals(invoice.getEncounterId())
            || !workflow.getHospitalId().equals(invoice.getHospitalId())
            || workflow.getInvoiceStatus() != InvoiceStatus.CREATED
            || workflow.getInvoiceId() == null || !workflow.getInvoiceId().equals(invoice.getInvoiceNumber())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVOICE_INCOMPLETE", "La facture de sortie n'est pas complète dans G5.");
        }

        if (workflow.getDepartureConfirmedAt() == null) {
            workflow.setDepartureConfirmedAt(Instant.now());
            workflow.setConfirmedBy(ctx.uid());
            saveEvent(workflow, "DEPARTURE_CONFIRMED_G5", ctx.uid(), "Départ confirmé dans G5; publication du Bundle en attente");
        }
        if (workflow.getStatus() != DischargeStatus.WAITING_PUBLICATION) {
            DischargeStatusTransitionPolicy.requireAllowed(workflow.getStatus(), DischargeStatus.WAITING_PUBLICATION);
            workflow.setStatus(DischargeStatus.WAITING_PUBLICATION);
        }

        DischargeWorkflow saved = workflowRepository.save(workflow);
        events.publishEvent(new DepartureConfirmedG5Event(saved.getId()));
        DischargeDossierUpdatedEvent kafkaPreview = kafkaEventPreviewService.buildPreview(saved, invoice);

        String message = "Départ confirmé dans G5. Publication du Bundle en attente (WAITING_PUBLICATION); ce statut ne confirme aucun enregistrement dans le DPI G4.";

        return new DepartureConfirmationResponse(
            saved.getId(),
            saved.getStatus(),
            saved.getDepartureConfirmedAt(),
            saved.getConfirmedBy(),
            false,
            message,
            kafkaPreview
        );
    }

    private DischargeWorkflow loadAuthorizedWorkflow(Long dischargeId, ReceptionistContext ctx) {
        DischargeWorkflow workflow = workflowRepository.findById(dischargeId)
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DISCHARGE_NOT_FOUND", "Dossier de sortie introuvable."));
        if (!ctx.canAccessHospital(workflow.getHospitalId())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "HOSPITAL_FORBIDDEN", "Accès interdit pour cet établissement.");
        }
        return workflow;
    }

    private void saveEvent(DischargeWorkflow workflow, String type, String actorId, String details) {
        DischargeEvent event = new DischargeEvent();
        event.setDischarge(workflow);
        event.setEventType(type);
        event.setActorId(actorId);
        event.setDetails(details);
        eventRepository.save(event);
    }

    private DischargeSummaryDto toSummaryDto(DischargeWorkflow w) {
        return new DischargeSummaryDto(
            w.getId(),
            w.getPatientIns(),
            w.getEncounterId(),
            w.getDoctorInpe(),
            w.getHospitalId(),
            w.getStatus(),
            w.getMedicalValidatedAt(),
            w.getInvoiceId(),
            w.getInvoiceStatus() == ma.smarthealth.g5.discharge.domain.InvoiceStatus.CREATED ? "GENERATED" : w.getInvoiceStatus().name(),
            w.getDepartureConfirmedAt(),
            w.getConfirmedBy(),
            w.getUpdatedAt()
        );
    }

    private DischargeStepDto toStepDto(DischargeStep s) {
        return new DischargeStepDto(s.getId(), s.getStepType(), s.getStatus(), s.getCompletedAt(), s.getCompletedBy());
    }

    private DischargeEventDto toEventDto(DischargeEvent e) {
        return new DischargeEventDto(e.getId(), e.getEventType(), e.getActorId(), e.getDetails(), e.getCreatedAt());
    }
}
