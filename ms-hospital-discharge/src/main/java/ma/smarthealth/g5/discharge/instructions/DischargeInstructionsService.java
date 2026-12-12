package ma.smarthealth.g5.discharge.instructions;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.dto.response.DischargeContextResponse;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.security.CurrentUserContext;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import ma.smarthealth.g5.discharge.service.MedicalDischargeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DischargeInstructionsService {
    private final MedicalDischargeService medical;
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final ObjectProvider<ReportDraftStore> stores;
    private final TransactionTemplate transactions;

    public DischargeInstructionsService(MedicalDischargeService medical, CurrentUserProvider users,
            DischargeWorkflowRepository workflows, DischargeStepRepository steps, DischargeEventRepository events,
            ObjectProvider<ReportDraftStore> stores, PlatformTransactionManager tx) {
        this.medical=medical; this.users=users; this.workflows=workflows; this.steps=steps;
        this.events=events; this.stores=stores; this.transactions=new TransactionTemplate(tx);
    }
    private ReportDraftStore store() { var s=stores.getIfAvailable(); if(s==null) throw new DpiServiceUnavailableException(); return s; }
    private DischargeStep step(long id) { return steps.findByDischarge_IdAndStepType(id,DischargeStepType.INSTRUCTIONS).orElseThrow(DischargeStepNotFoundException::new); }
    private boolean editable(DischargeWorkflow w) { return w.getMedicalValidatedAt()==null && (w.getStatus()==DischargeStatus.PREPARING || w.getStatus()==DischargeStatus.WAITING_MEDICAL_VALIDATION); }
    private DischargeWorkflow locked(long id,CurrentUserContext user) {
        var w=workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
        if(!user.doctorInpe().equals(w.getDoctorInpe()) || !user.hospitalId().equals(w.getHospitalId())) throw new AccessDeniedException("Access denied");
        if(!editable(w)) throw new ApiException(HttpStatus.CONFLICT,"INSTRUCTIONS_LOCKED","Le dossier n'est plus modifiable.");
        return w;
    }
    private void event(DischargeWorkflow w,String type,String actor) {
        var e=new DischargeEvent(); e.setDischarge(w); e.setEventType(type); e.setActorId(actor); events.save(e);
    }
    private static boolean blank(String s) { return s==null || s.isBlank(); }
    private ApiException invalid(String message) { return new ApiException(HttpStatus.BAD_REQUEST,"INSTRUCTIONS_INVALID",message); }
    private void validateConsistency(InstructionsDraftRequest r, DischargeContextResponse context) {
        validateConsistency(r,context,LocalDate.now(ZoneOffset.UTC));
    }
    private void validateConsistency(InstructionsDraftRequest r, DischargeContextResponse context, LocalDate referenceDate) {
        if(Boolean.FALSE.equals(r.followUpRequired()) && (!blank(r.followUpDepartment()) || !blank(r.followUpProvider())
                || r.followUpDate()!=null || !blank(r.followUpInstructions()) || !blank(r.followUpExaminations()) || !blank(r.additionalInstructions())))
            throw invalid("Les informations de suivi doivent être vides si aucun suivi spécifique n'est nécessaire.");
        if(Boolean.TRUE.equals(r.followUpRequired()) && !blank(r.noFollowUpJustification()))
            throw invalid("La justification d'absence de suivi est incompatible avec un suivi nécessaire.");
        if(r.followUpDate()!=null) {
            var admission=context.encounter().admissionDate();
            if(r.followUpDate().isBefore(referenceDate) || (admission!=null && r.followUpDate().isBefore(admission.atZone(ZoneOffset.UTC).toLocalDate())))
                throw invalid("La date indicative ne peut pas précéder aujourd'hui ou l'admission.");
        }
    }
    public void validateComplete(InstructionsDraftRequest r,DischargeContextResponse context) {
        validateCompleteAt(r,context,LocalDate.now(ZoneOffset.UTC));
    }
    public void validateCompleteAt(InstructionsDraftRequest r,DischargeContextResponse context,LocalDate referenceDate) {
        validateConsistency(r,context,referenceDate);
        if(blank(r.generalRecommendations()) || blank(r.warningSigns()) || blank(r.complicationAction()) || r.followUpRequired()==null)
            throw invalid("Renseignez les consignes générales, signes d'alerte, conduite à tenir et décision de suivi.");
        if(Boolean.TRUE.equals(r.followUpRequired()) && (blank(r.followUpDepartment()) || (r.followUpDate()==null && blank(r.followUpInstructions()))))
            throw invalid("Renseignez le service et une date indicative ou des modalités de suivi.");
        if(Boolean.FALSE.equals(r.followUpRequired()) && blank(r.noFollowUpJustification()))
            throw invalid("Justifiez l'absence de suivi spécifique.");
    }
    public synchronized InstructionsResponse get(long id) {
        var context=medical.getDischargeContext(id);
        var w=workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        var draft=store().findInstructions(id); var s=step(id);
        if(s.getStatus()==DischargeStepStatus.COMPLETED && draft.isEmpty()) throw new DpiServiceUnavailableException();
        return new InstructionsResponse(context,draft.map(ReportDraftStore.InstructionsDraft::content).orElse(null),
                draft.isPresent(),s.getStatus()==DischargeStepStatus.COMPLETED,editable(w),draft.map(ReportDraftStore.InstructionsDraft::updatedAt).orElse(null));
    }
    public synchronized InstructionsResponse save(long id,InstructionsDraftRequest input) {
        var context=medical.getDischargeContext(id); var user=users.requireDoctor(); var store=store();
        validateConsistency(input,context); var before=store.findInstructions(id);
        try {
            transactions.executeWithoutResult(tx -> {
                var w=locked(id,user); var s=step(id);
                store.putInstructions(id,new ReportDraftStore.InstructionsDraft(input,Instant.now(),user.userId()));
                if(s.getStatus()==DischargeStepStatus.COMPLETED && (before.isEmpty() || !before.get().content().equals(input))) {
                    s.setStatus(DischargeStepStatus.PENDING); s.setCompletedAt(null); s.setCompletedBy(null); steps.save(s); event(w,"INSTRUCTIONS_REOPENED",user.userId());
                }
                event(w,"INSTRUCTIONS_DRAFT_SAVED",user.userId());
            });
        } catch(RuntimeException ex) { store.restoreInstructions(id,before); throw ex; }
        return get(id);
    }
    public synchronized InstructionsResponse complete(long id) {
        var context=medical.getDischargeContext(id); var user=users.requireDoctor();
        var draft=store().findInstructions(id).orElseThrow(()->invalid("Enregistrez d'abord le brouillon."));
        validateComplete(draft.content(),context);
        transactions.executeWithoutResult(tx -> {
            var w=locked(id,user); var s=step(id);
            if(s.getStatus()!=DischargeStepStatus.COMPLETED) {
                s.setStatus(DischargeStepStatus.COMPLETED); s.setCompletedAt(Instant.now()); s.setCompletedBy(user.userId());
                steps.save(s); event(w,"INSTRUCTIONS_COMPLETED",user.userId());
            }
        });
        return get(id);
    }
}
