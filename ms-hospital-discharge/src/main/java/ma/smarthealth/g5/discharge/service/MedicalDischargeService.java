package ma.smarthealth.g5.discharge.service;

import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.G4InvalidResponseException;
import ma.smarthealth.g5.discharge.dto.request.CreateDischargeRequest;
import ma.smarthealth.g5.discharge.dto.response.DischargeDetailsResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeContextResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeAdministrativeResponse;
import ma.smarthealth.g5.discharge.exception.DischargeAlreadyExistsException;
import ma.smarthealth.g5.discharge.exception.DischargeNotFoundException;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.mapper.DischargeStepMapper;
import ma.smarthealth.g5.discharge.mapper.DischargeWorkflowMapper;
import ma.smarthealth.g5.discharge.security.CurrentUserContext;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.regex.Pattern;

@Service
public class MedicalDischargeService {
    private static final Pattern MYSQL_DUPLICATE_KEY = Pattern.compile("(?i).*\\bfor key ['`]((?:[^'`]+\\.)?uq_discharge_encounter)['`].*");
    private final CurrentUserProvider users;
    private final ObjectProvider<G4DpiClient> clients;
    private final EncounterEligibilityPolicy policy;
    private final DischargeWorkflowRepository workflows;
    private final DischargeCreationWriter writer;
    private final DischargeStepRepository steps;
    private final DischargeWorkflowMapper workflowMapper;
    private final DischargeStepMapper stepMapper;

    public MedicalDischargeService(CurrentUserProvider users, ObjectProvider<G4DpiClient> clients,
            EncounterEligibilityPolicy policy, DischargeWorkflowRepository workflows, DischargeCreationWriter writer,
            DischargeStepRepository steps, DischargeWorkflowMapper workflowMapper, DischargeStepMapper stepMapper) {
        this.users = users; this.clients = clients; this.policy = policy; this.workflows = workflows; this.writer = writer;
        this.steps = steps; this.workflowMapper = workflowMapper; this.stepMapper = stepMapper;
    }

    @Transactional(readOnly = true)
    public DischargeDetailsResponse getDischarge(long id) {
        CurrentUserContext user = users.requireDoctor();
        DischargeWorkflow workflow = authorizedWorkflow(id, user);
        return new DischargeDetailsResponse(workflowMapper.toResponse(workflow),
                stepMapper.toResponseList(steps.findAllByDischarge_Id(id)),
                new DischargeAdministrativeResponse(workflow.getDepartureConfirmedAt(), workflow.getInvoiceStatus(), workflow.getInvoiceId()));
    }

    @Transactional(readOnly = true)
    public Page<DischargeResponse> getMyDischarges(int page, int size) {
        CurrentUserContext user = users.requireDoctor();
        if (page < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Invalid pagination");
        return workflows.findByDoctorInpeAndHospitalId(user.doctorInpe(), user.hospitalId(),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .map(workflowMapper::toResponse);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DischargeContextResponse getDischargeContext(long id) {
        CurrentUserContext user = users.requireDoctor();
        DischargeWorkflow workflow = authorizedWorkflow(id, user);
        G4DpiClient client = clients.getIfAvailable();
        if (client == null) throw new DpiServiceUnavailableException();
        var encounter = client.getEncounterById(workflow.getEncounterId());
        if (encounter == null || !workflow.getEncounterId().equals(encounter.encounterId())
                || !workflow.getPatientIns().equals(encounter.patientIns())) throw new G4InvalidResponseException();
        if (!user.hospitalId().equals(encounter.hospitalId()) || !user.doctorInpe().equals(encounter.doctorInpe()))
            throw new AccessDeniedException("Access denied.");
        var patient = client.getPatientByIns(workflow.getPatientIns());
        if (patient == null || !workflow.getPatientIns().equals(patient.patientIns())) throw new G4InvalidResponseException();
        return new DischargeContextResponse(new DischargeContextResponse.Patient(
                patient.patientIns(), patient.firstName(), patient.lastName()), encounter);
    }

    private DischargeWorkflow authorizedWorkflow(long id, CurrentUserContext user) {
        DischargeWorkflow workflow = workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        if (!user.hospitalId().equals(workflow.getHospitalId()) || !user.doctorInpe().equals(workflow.getDoctorInpe()))
            throw new AccessDeniedException("Access denied.");
        return workflow;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DischargeDetailsResponse createDischarge(CreateDischargeRequest request) {
        var user = users.requireDoctor();
        G4DpiClient client = clients.getIfAvailable();
        if (client == null) throw new DpiServiceUnavailableException();
        var encounter = request.patientIns() == null
                ? client.getEncounterById(request.encounterId())
                : client.getEncounterById(request.encounterId(), request.patientIns());
        policy.verify(encounter, request.encounterId(), user);
        if (workflows.existsByEncounterId(encounter.encounterId())) throw new DischargeAlreadyExistsException();
        try {
            return writer.create(encounter, user);
        } catch (RuntimeException exception) {
            // The writer's transaction has already ended; do not use a rollback-only transaction.
            if (isEncounterUniqueViolation(exception)) throw new DischargeAlreadyExistsException();
            throw exception;
        }
    }

    static boolean isEncounterUniqueViolation(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062 && sql.getMessage() != null
                    && MYSQL_DUPLICATE_KEY.matcher(sql.getMessage()).matches()) return true;
        }
        return false;
    }
}
