package ma.smarthealth.g5.discharge.config;

import ma.smarthealth.g5.discharge.domain.DischargeEvent;
import ma.smarthealth.g5.discharge.domain.DischargeStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStep;
import ma.smarthealth.g5.discharge.domain.DischargeStepStatus;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.domain.DischargeWorkflow;
import ma.smarthealth.g5.discharge.domain.InvoiceStatus;
import ma.smarthealth.g5.discharge.repository.DischargeEventRepository;
import ma.smarthealth.g5.discharge.repository.DischargeStepRepository;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Seeds fictional workflows in local H2 mode so P4 can test the Receptionist workflow immediately.
 */
@Component
@Profile("local & !mysql & !prod & !production")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="discharge.g4.mode",havingValue="mock")
public class ReceptionDataSeeder implements CommandLineRunner {

    private final DischargeWorkflowRepository workflowRepository;
    private final DischargeStepRepository stepRepository;
    private final DischargeEventRepository eventRepository;

    public ReceptionDataSeeder(
        DischargeWorkflowRepository workflowRepository,
        DischargeStepRepository stepRepository,
        DischargeEventRepository eventRepository
    ) {
        this.workflowRepository = workflowRepository;
        this.stepRepository = stepRepository;
        this.eventRepository = eventRepository;
    }

    @Override
    public void run(String... args) {
        if (workflowRepository.count() > 0) {
            return;
        }

        // 1. Ready for P4 billing & departure confirmation
        DischargeWorkflow w1 = createWorkflow(
            "TEST-INS-001", "ENC-DEMO-001", "TEST-INPE-001", "CHU-TET-01",
            DischargeStatus.WAITING_DEPARTURE, Instant.now().minus(2, ChronoUnit.HOURS)
        );
        createMedicalSteps(w1, true, false);
        createEvent(w1, "MEDICAL_VALIDATED", "TEST-INPE-001", "Validation médicale complétée par P3");

        // 2. Second case ready for P4 billing & departure confirmation
        DischargeWorkflow w2 = createWorkflow(
            "TEST-INS-002", "ENC-DEMO-002", "TEST-INPE-002", "CHU-TET-01",
            DischargeStatus.WAITING_DEPARTURE, Instant.now().minus(45, ChronoUnit.MINUTES)
        );
        createMedicalSteps(w2, true, true);
        createEvent(w2, "MEDICAL_VALIDATED", "TEST-INPE-002", "Validation médicale complétée par P3 (ordonnance N/A)");

        // 3. Still in medical preparation by P3 (read-only visibility, blocked for P4 billing/departure)
        DischargeWorkflow w3 = createWorkflow(
            "TEST-INS-003", "ENC-DEMO-003", "TEST-INPE-001", "CHU-TET-01",
            DischargeStatus.PREPARING, null
        );
        createMedicalSteps(w3, false, false);
        createEvent(w3, "WORKFLOW_CREATED", "TEST-INPE-001", "Dossier en cours de préparation médicale (P3)");
    }

    private DischargeWorkflow createWorkflow(
        String ins,
        String encounterId,
        String doctorInpe,
        String hospitalId,
        DischargeStatus status,
        Instant medicalValidatedAt
    ) {
        DischargeWorkflow w = new DischargeWorkflow();
        w.setPatientIns(ins);
        w.setEncounterId(encounterId);
        w.setDoctorInpe(doctorInpe);
        w.setHospitalId(hospitalId);
        w.setStatus(status);
        w.setMedicalValidatedAt(medicalValidatedAt);
        w.setInvoiceStatus(InvoiceStatus.NOT_CREATED);
        return workflowRepository.save(w);
    }

    private void createMedicalSteps(DischargeWorkflow w, boolean validated, boolean prescriptionNotApplicable) {
        for (DischargeStepType type : DischargeStepType.values()) {
            DischargeStep step = new DischargeStep();
            step.setDischarge(w);
            step.setStepType(type);
            if (!validated) {
                step.setStatus(type == DischargeStepType.REPORT ? DischargeStepStatus.COMPLETED : DischargeStepStatus.PENDING);
            } else if (type == DischargeStepType.PRESCRIPTION && prescriptionNotApplicable) {
                step.setStatus(DischargeStepStatus.NOT_APPLICABLE);
            } else {
                step.setStatus(DischargeStepStatus.COMPLETED);
                step.setCompletedAt(w.getMedicalValidatedAt());
                step.setCompletedBy(w.getDoctorInpe());
            }
            stepRepository.save(step);
        }
    }

    private void createEvent(DischargeWorkflow w, String type, String actor, String details) {
        DischargeEvent event = new DischargeEvent();
        event.setDischarge(w);
        event.setEventType(type);
        event.setActorId(actor);
        event.setDetails(details);
        eventRepository.save(event);
    }
}
