package ma.smarthealth.g5.discharge.prescription;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.G4InvalidResponseException;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import ma.smarthealth.g5.discharge.service.MedicalDischargeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DischargePrescriptionService {
    private final MedicalDischargeService medical;
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final ObjectProvider<ReportDraftStore> stores;
    private final ObjectProvider<G4DpiClient> clients;
    private final TransactionTemplate transactions;
    public DischargePrescriptionService(MedicalDischargeService medical, CurrentUserProvider users,
            DischargeWorkflowRepository workflows, DischargeStepRepository steps, DischargeEventRepository events,
            ObjectProvider<ReportDraftStore> stores, ObjectProvider<G4DpiClient> clients, PlatformTransactionManager tx) {
        this.medical=medical; this.users=users; this.workflows=workflows; this.steps=steps; this.events=events;
        this.stores=stores; this.clients=clients; this.transactions=new TransactionTemplate(tx);
    }
    private ReportDraftStore store() { var s=stores.getIfAvailable(); if (s==null) throw new DpiServiceUnavailableException(); return s; }
    private DischargeStep step(long id) { return steps.findByDischarge_IdAndStepType(id,DischargeStepType.PRESCRIPTION).orElseThrow(DischargeStepNotFoundException::new); }
    private boolean editable(DischargeWorkflow w) { return w.getMedicalValidatedAt()==null && (w.getStatus()==DischargeStatus.PREPARING || w.getStatus()==DischargeStatus.WAITING_MEDICAL_VALIDATION); }
    private void event(DischargeWorkflow w,String type,String actor) { var e=new DischargeEvent(); e.setDischarge(w); e.setEventType(type); e.setActorId(actor); events.save(e); }
    private static boolean blank(String v) { return v==null || v.isBlank(); }
    private ApiException invalid(String text) { return new ApiException(HttpStatus.BAD_REQUEST,"PRESCRIPTION_INVALID",text); }
    public void validateComplete(PrescriptionDraftRequest d) {
        if (!Boolean.TRUE.equals(d.prescriptionRequired()) || d.medications()==null || d.medications().isEmpty()) throw invalid("Ajoutez au moins un médicament.");
        var ids = new java.util.HashSet<String>();
        for (var m:d.medications()) {
            if (blank(m.id()) || !ids.add(m.id())) throw invalid("Chaque médicament doit avoir un identifiant unique.");
            if (blank(m.medicationName()) || blank(m.dosage()) || blank(m.dose()) || blank(m.frequency()) || blank(m.route()) || blank(m.duration()))
                throw invalid("Renseignez le médicament, dosage, quantité par prise, fréquence, voie et durée.");
        }
    }
    public void validateNotApplicable(PrescriptionDraftRequest d) {
        if (d == null || !Boolean.FALSE.equals(d.prescriptionRequired()) || blank(d.justification())
                || (d.medications()!=null && !d.medications().isEmpty()))
            throw invalid("Une justification sans médicament actif est requise.");
    }
    private DischargeWorkflow locked(long id, ma.smarthealth.g5.discharge.security.CurrentUserContext user) {
        var w=workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
        if (!user.doctorInpe().equals(w.getDoctorInpe()) || !user.hospitalId().equals(w.getHospitalId())) throw new AccessDeniedException("Access denied");
        if (!editable(w)) throw new ApiException(HttpStatus.CONFLICT,"PRESCRIPTION_LOCKED","Le dossier n'est plus modifiable.");
        return w;
    }
    public synchronized PrescriptionResponse get(long id) {
        var context=medical.getDischargeContext(id);
        var w=workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        var draft=store().findPrescription(id); var s=step(id);
        if (s.getStatus()!=DischargeStepStatus.PENDING && draft.isEmpty()) throw new DpiServiceUnavailableException();
        var g4=clients.getIfAvailable(); if (g4==null) throw new DpiServiceUnavailableException();
        var summary=g4.getClinicalSummary(w.getEncounterId());
        if (summary==null || !w.getEncounterId().equals(summary.encounterId())) throw new G4InvalidResponseException();
        var empty=new PrescriptionDraftRequest(null,List.of(),null,null);
        return new PrescriptionResponse(context,summary.treatments(),draft.map(ReportDraftStore.PrescriptionDraft::content).orElse(empty),
                draft.isPresent(),s.getStatus(),editable(w),draft.map(ReportDraftStore.PrescriptionDraft::updatedAt).orElse(null));
    }
    public synchronized PrescriptionResponse save(long id, PrescriptionDraftRequest input) {
        medical.getDischargeContext(id); var user=users.requireDoctor(); var store=store(); var before=store.findPrescription(id);
        if (Boolean.FALSE.equals(input.prescriptionRequired()) && input.medications()!=null && !input.medications().isEmpty()) throw invalid("Une absence d'ordonnance ne peut contenir de médicaments.");
        if (Boolean.FALSE.equals(input.prescriptionRequired()) && before.isPresent() && before.get().content().medications()!=null && !before.get().content().medications().isEmpty())
            throw new ApiException(HttpStatus.CONFLICT,"PRESCRIPTION_CONFIRM_REPLACEMENT","Confirmez le remplacement de l'ordonnance.");
        try {
            transactions.executeWithoutResult(tx -> {
                var w=locked(id,user); var s=step(id);
                store.putPrescription(id,new ReportDraftStore.PrescriptionDraft(input,Instant.now(),user.userId()));
                if (s.getStatus()!=DischargeStepStatus.PENDING && (before.isEmpty() || !before.get().content().equals(input))) {
                    s.setStatus(DischargeStepStatus.PENDING); s.setCompletedAt(null); s.setCompletedBy(null); steps.save(s); event(w,"PRESCRIPTION_REOPENED",user.userId());
                }
                event(w,"PRESCRIPTION_DRAFT_SAVED",user.userId());
            });
        } catch (RuntimeException ex) { store.restorePrescription(id,before); throw ex; }
        return get(id);
    }
    public synchronized PrescriptionResponse complete(long id) {
        medical.getDischargeContext(id); var user=users.requireDoctor();
        var draft=store().findPrescription(id).orElseThrow(() -> invalid("Enregistrez d'abord le brouillon.")); validateComplete(draft.content());
        transactions.executeWithoutResult(tx -> { var w=locked(id,user); var s=step(id);
            if (s.getStatus()!=DischargeStepStatus.COMPLETED) { s.setStatus(DischargeStepStatus.COMPLETED); s.setCompletedAt(Instant.now()); s.setCompletedBy(user.userId()); steps.save(s); event(w,"PRESCRIPTION_COMPLETED",user.userId()); }
        });
        return get(id);
    }
    public synchronized PrescriptionResponse notApplicable(long id, String justification, boolean confirmReplacement) {
        medical.getDischargeContext(id); var user=users.requireDoctor(); var store=store(); var before=store.findPrescription(id);
        if (blank(justification) || justification.length()>4000) throw invalid("Une justification est requise.");
        if (!confirmReplacement && before.isPresent() && before.get().content().medications()!=null && !before.get().content().medications().isEmpty())
            throw new ApiException(HttpStatus.CONFLICT,"PRESCRIPTION_CONFIRM_REPLACEMENT","Confirmez le remplacement de l'ordonnance.");
        var replacement=new PrescriptionDraftRequest(false,List.of(),null,justification);
        try {
            transactions.executeWithoutResult(tx -> { var w=locked(id,user); var s=step(id);
                if (s.getStatus()==DischargeStepStatus.NOT_APPLICABLE && before.isPresent() && before.get().content().equals(replacement)) return;
                store.putPrescription(id,new ReportDraftStore.PrescriptionDraft(replacement,Instant.now(),user.userId()));
                s.setStatus(DischargeStepStatus.NOT_APPLICABLE); s.setCompletedAt(Instant.now()); s.setCompletedBy(user.userId()); steps.save(s); event(w,"PRESCRIPTION_NOT_APPLICABLE",user.userId());
            });
        } catch (RuntimeException ex) { store.restorePrescription(id,before); throw ex; }
        return get(id);
    }
}
