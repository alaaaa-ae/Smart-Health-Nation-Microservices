package ma.smarthealth.g5.discharge.service;

import ma.smarthealth.g5.discharge.client.g4.dto.G4EncounterDto;
import ma.smarthealth.g5.discharge.domain.DischargeStepType;
import ma.smarthealth.g5.discharge.dto.response.DischargeDetailsResponse;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.mapper.*;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.security.CurrentUserContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Arrays;

@Component
public class DischargeCreationWriter {
    @org.springframework.beans.factory.annotation.Autowired
    private ma.smarthealth.g5.discharge.report.ScribeReportClient scribe;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final DischargeWorkflowMapper workflowMapper;
    private final DischargeStepMapper stepMapper;
    public DischargeCreationWriter(DischargeWorkflowRepository workflows, DischargeStepRepository steps,
            DischargeEventRepository events, DischargeWorkflowMapper workflowMapper, DischargeStepMapper stepMapper) {
        this.workflows = workflows; this.steps = steps; this.events = events;
        this.workflowMapper = workflowMapper; this.stepMapper = stepMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public DischargeDetailsResponse create(G4EncounterDto encounter, CurrentUserContext user) {
        // Resolve before persisting: an unavailable Scribe must not silently become an empty report.
        var report=scribe==null ? java.util.Optional.<ma.smarthealth.g5.discharge.report.ScribeReportClient.Report>empty()
            : scribe.read(null,encounter.patientIns(),encounter.encounterId(),user.doctorInpe(),user.hospitalId());
        DischargeWorkflow workflow = new DischargeWorkflow();
        workflow.setPatientIns(encounter.patientIns()); workflow.setEncounterId(encounter.encounterId());
        workflow.setDoctorInpe(user.doctorInpe()); workflow.setHospitalId(user.hospitalId());
        DischargeWorkflow saved = workflows.saveAndFlush(workflow);
        var newSteps = Arrays.stream(DischargeStepType.values()).map(type -> {
            DischargeStep step = new DischargeStep(); step.setDischarge(saved); step.setStepType(type);
            if(type==DischargeStepType.REPORT && report.isPresent()) {
                step.setStatus(DischargeStepStatus.COMPLETED);step.setCompletedAt(report.get().validatedAt());step.setCompletedBy(report.get().validatedBy());
            }
            return step;
        }).toList();
        var savedSteps = steps.saveAllAndFlush(newSteps);
        DischargeEvent event = new DischargeEvent(); event.setDischarge(saved);
        event.setEventType("WORKFLOW_CREATED"); event.setActorId(user.userId());
        events.saveAndFlush(event);
        report.ifPresent(r->{
            var linked=new DischargeEvent();linked.setDischarge(saved);
            linked.setEventType(ma.smarthealth.g5.discharge.report.ScribeReportLink.EVENT);
            linked.setActorId(r.validatedBy());linked.setDetails(r.jobId());events.saveAndFlush(linked);
        });
        return new DischargeDetailsResponse(workflowMapper.toResponse(saved), stepMapper.toResponseList(savedSteps));
    }
}
