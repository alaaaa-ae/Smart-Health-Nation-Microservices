package ma.smarthealth.g5.discharge.validation;

import java.time.Instant;
import java.util.Optional;
import ma.smarthealth.g5.discharge.checklist.DischargeChecklistService;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.service.DischargeFinalBundleService;
import ma.smarthealth.g5.discharge.security.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MedicalDischargeValidationService {
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final DischargeChecklistService checklist;
    private final DischargeFinalBundleService finalBundles;
    private final ObjectProvider<ReportDraftStore> stores;
    private final TransactionTemplate transactions;
    public MedicalDischargeValidationService(CurrentUserProvider users,DischargeWorkflowRepository workflows,
            DischargeStepRepository steps,DischargeEventRepository events,DischargeChecklistService checklist,
            DischargeFinalBundleService finalBundles,
            ObjectProvider<ReportDraftStore> stores,PlatformTransactionManager tx) {
        this.users=users;this.workflows=workflows;this.steps=steps;this.events=events;this.checklist=checklist;
        this.finalBundles=finalBundles;
        this.stores=stores;this.transactions=new TransactionTemplate(tx);
    }
    private DischargeWorkflow authorized(DischargeWorkflow w,CurrentUserContext user) {
        if(!user.hospitalId().equals(w.getHospitalId()) || !user.doctorInpe().equals(w.getDoctorInpe())) throw new AccessDeniedException("Access denied.");
        return w;
    }
    private ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT,"MEDICAL_VALIDATION_CONFLICT",message); }
    private ReportDraftStore store() { var s=stores.getIfAvailable();if(s==null) throw new DpiServiceUnavailableException();return s; }

    public MedicalDecisionDraftResponse getDecisionDraft(long id) {
        var user=users.requireDoctor();var w=authorized(workflows.findById(id).orElseThrow(DischargeNotFoundException::new),user);
        var draft=store().findDecisionDraft(id).orElse(null);
        return draft==null ? new MedicalDecisionDraftResponse(id,"",null,null)
                : new MedicalDecisionDraftResponse(id,draft.observations(),draft.actorId(),draft.updatedAt());
    }

    public MedicalDecisionDraftResponse saveDecisionDraft(long id, MedicalValidationRequest request) {
        var user=users.requireDoctor();authorized(workflows.findById(id).orElseThrow(DischargeNotFoundException::new),user);
        if(request==null) throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_DECISION_DRAFT","Le brouillon est invalide.");
        var store=store();final Optional<ReportDraftStore.MedicalDecisionDraft>[] previous=new Optional[]{Optional.empty()};final boolean[] written={false};
        try {
            return transactions.execute(tx -> {
                var w=authorized(workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new),user);
                if(w.getMedicalValidatedAt()!=null || (w.getStatus()!=DischargeStatus.PREPARING && w.getStatus()!=DischargeStatus.WAITING_MEDICAL_VALIDATION))
                    throw conflict("Le dossier ne peut plus être modifié.");
                previous[0]=store.findDecisionDraft(id);var now=Instant.now();written[0]=true;
                var draft=new ReportDraftStore.MedicalDecisionDraft(request.observations(),user.userId(),now);store.putDecisionDraft(id,draft);
                var event=new DischargeEvent();event.setDischarge(w);event.setActorId(user.userId());event.setEventType("MEDICAL_DECISION_DRAFT_SAVED");events.save(event);
                return new MedicalDecisionDraftResponse(id,draft.observations(),draft.actorId(),draft.updatedAt());
            });
        } catch(RuntimeException e) { if(written[0]) store.restoreDecisionDraft(id,previous[0]);throw e; }
    }

    public MedicalValidationResponse validate(long id, MedicalValidationRequest request) {
        var user=users.requireDoctor();
        // Verify authorization before reporting configuration or confirmation errors.
        authorized(workflows.findById(id).orElseThrow(DischargeNotFoundException::new),user);
        if(request==null || !Boolean.TRUE.equals(request.confirmed())) throw new ApiException(HttpStatus.BAD_REQUEST,"CONFIRMATION_REQUIRED","La confirmation médicale explicite est obligatoire.");
        var store=store();
        var initialChecklist=checklist.evaluate(id);
        if(!initialChecklist.readyForMedicalDecision()) {
            boolean unavailable=initialChecklist.blockingReasons().stream().anyMatch(r->r.code().equals("G4_UNAVAILABLE") || r.code().equals("G4_CONTEXT_UNAVAILABLE") || r.code().equals("DOCUMENT_STORAGE_UNAVAILABLE"));
            if(unavailable) throw new DpiServiceUnavailableException();
            throw conflict("Les prÃ©requis mÃ©dicaux ne sont pas tous satisfaits.");
        }
        // G4 and Scribe must be read while this request still carries the doctor's G1 JWT.
        var captured=finalBundles.fetchInputsForValidation(id,user);
        final Optional<ReportDraftStore.MedicalDecision>[] previous=new Optional[]{Optional.empty()};
        final boolean[] written={false};
        try {
            return transactions.execute(tx -> {
                var w=authorized(workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new),user);
                if(w.getStatus()!=DischargeStatus.PREPARING && w.getStatus()!=DischargeStatus.WAITING_MEDICAL_VALIDATION) throw conflict("Le dossier ne peut plus être validé médicalement.");
                if(w.getMedicalValidatedAt()!=null) throw conflict("Le dossier est déjà validé.");
                // The G4 checklist and complete source snapshot were read under this doctor's JWT
                // before opening the write transaction. Recheck the clinical step versions under
                // this lock instead of repeating remote calls while holding the workflow row.
                var decision=steps.findByDischarge_IdAndStepType(id,DischargeStepType.MEDICAL_DECISION).orElseThrow(DischargeStepNotFoundException::new);
                if(decision.getStatus()!=DischargeStepStatus.PENDING) throw conflict("La décision médicale n'est pas en attente.");
                var now=Instant.now(); previous[0]=store.findDecision(id);
                var savedDraft=store.findDecisionDraft(id).orElse(null);
                String observations=request.observations()!=null?request.observations():savedDraft==null?null:savedDraft.observations();
                written[0]=true;store.putDecision(id,new ReportDraftStore.MedicalDecision(observations,user.userId(),now));
                if(w.getStatus()==DischargeStatus.PREPARING) {
                    DischargeStatusTransitionPolicy.requireAllowed(w.getStatus(),DischargeStatus.WAITING_MEDICAL_VALIDATION);
                    w.setStatus(DischargeStatus.WAITING_MEDICAL_VALIDATION);
                }
                DischargeStatusTransitionPolicy.requireAllowed(w.getStatus(),DischargeStatus.WAITING_DEPARTURE);
                decision.setStatus(DischargeStepStatus.COMPLETED);decision.setCompletedAt(now);decision.setCompletedBy(user.userId());steps.save(decision);
                w.setMedicalValidatedAt(now);w.setStatus(DischargeStatus.WAITING_DEPARTURE);workflows.save(w);
                var response=new MedicalValidationResponse(id,w.getStatus(),100,now,decision.getStatus(),user.userId(),true,false,observations);
                finalBundles.captureValidatedInputs(id,user,response,captured);
                var event=new DischargeEvent();event.setDischarge(w);event.setActorId(user.userId());event.setEventType("MEDICAL_VALIDATED");events.save(event);
                return response;
            });
        } catch(PessimisticLockingFailureException e) {
            if(written[0]) store.restoreDecision(id,previous[0]);
            throw conflict("Une autre action modifie ce dossier. Rechargez-le puis réessayez.");
        } catch(RuntimeException e) { if(written[0]) store.restoreDecision(id,previous[0]);throw e; }
    }

    public MedicalValidationResponse getDecision(long id) {
        var user=users.requireDoctor();var w=authorized(workflows.findById(id).orElseThrow(DischargeNotFoundException::new),user);
        var step=steps.findByDischarge_IdAndStepType(id,DischargeStepType.MEDICAL_DECISION).orElseThrow(DischargeStepNotFoundException::new);
        if(w.getMedicalValidatedAt()==null || step.getStatus()!=DischargeStepStatus.COMPLETED) throw new DischargeNotFoundException();
        var decision=store().findDecision(id).orElseThrow(DpiServiceUnavailableException::new);
        return new MedicalValidationResponse(id,w.getStatus(),100,w.getMedicalValidatedAt(),step.getStatus(),step.getCompletedBy(),true,false,decision.observations());
    }
}
