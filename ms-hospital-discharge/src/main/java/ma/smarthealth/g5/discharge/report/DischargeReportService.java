package ma.smarthealth.g5.discharge.report;

import java.time.Instant;
import java.util.Optional;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.G4InvalidResponseException;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.dto.request.DischargeReportRequest;
import ma.smarthealth.g5.discharge.dto.response.DischargeReportResponse;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import ma.smarthealth.g5.discharge.service.MedicalDischargeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DischargeReportService {
    @org.springframework.beans.factory.annotation.Autowired
    private ScribeReportLink scribe;
    private final MedicalDischargeService medical;
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final DischargeEventRepository events;
    private final ObjectProvider<ReportDraftStore> stores;
    private final ObjectProvider<G4DpiClient> clients;
    private final TransactionTemplate transactions;

    public DischargeReportService(MedicalDischargeService medical, CurrentUserProvider users,
            DischargeWorkflowRepository workflows, DischargeStepRepository steps, DischargeEventRepository events,
            ObjectProvider<ReportDraftStore> stores, ObjectProvider<G4DpiClient> clients, PlatformTransactionManager tx) {
        this.medical=medical; this.users=users; this.workflows=workflows; this.steps=steps; this.events=events;
        this.stores=stores; this.clients=clients; this.transactions=new TransactionTemplate(tx);
    }

    private ReportDraftStore store() {
        ReportDraftStore store = stores.getIfAvailable();
        if (store == null) throw new DpiServiceUnavailableException();
        return store;
    }
    private DischargeStep step(long id) {
        return steps.findByDischarge_IdAndStepType(id, DischargeStepType.REPORT).orElseThrow(DischargeStepNotFoundException::new);
    }
    private boolean editable(DischargeWorkflow w) {
        return w.getMedicalValidatedAt() == null && (w.getStatus() == DischargeStatus.PREPARING || w.getStatus() == DischargeStatus.WAITING_MEDICAL_VALIDATION);
    }
    public boolean hasScribeReport(long id) { return scribe!=null && scribe.reference(id).isPresent(); }
    public void verifyScribeReport(DischargeWorkflow w) {
        if(scribe==null || scribe.read(w).isEmpty()) throw new DpiServiceUnavailableException();
    }
    private void ensureEditable(DischargeWorkflow w) {
        if(hasScribeReport(w.getId())) throw new ApiException(HttpStatus.CONFLICT,"SCRIBE_REPORT_IMMUTABLE","Le rapport Scribe valide est conserve sans modification.");
        if (!editable(w)) throw new ApiException(HttpStatus.CONFLICT, "REPORT_LOCKED", "Le dossier n'est plus modifiable.");
    }
    private void event(DischargeWorkflow w, String type, String actor) {
        DischargeEvent event = new DischargeEvent(); event.setDischarge(w); event.setEventType(type); event.setActorId(actor); events.save(event);
    }
    private static boolean missing(String s) { return s == null || s.isBlank(); }
    public void validateComplete(DischargeReportRequest r) {
        if (missing(r.admissionReason()) || missing(r.mainDiagnosis()) || missing(r.clinicalEvolution()) || missing(r.dischargeCondition()) || missing(r.conclusion()))
            throw new ApiException(HttpStatus.BAD_REQUEST, "REPORT_INCOMPLETE", "Renseignez les champs obligatoires avant de terminer le compte rendu.");
    }

    public synchronized DischargeReportResponse get(long id) {
        var context = medical.getDischargeContext(id); // verifies role, ownership, establishment and G4 encounter association
        var w = workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        if(hasScribeReport(id)) {
            var source=scribe.read(w).orElseThrow(DpiServiceUnavailableException::new);
            return new DischargeReportResponse(context,null,true,true,false,source.validatedAt(),source);
        }
        var draft = store().find(id);
        var step = step(id);
        if (step.getStatus() == DischargeStepStatus.COMPLETED && draft.isEmpty()) throw new DpiServiceUnavailableException();
        DischargeReportRequest content;
        if (draft.isPresent()) content = draft.get().content();
        else {
            G4DpiClient client = clients.getIfAvailable();
            if (client == null) throw new DpiServiceUnavailableException();
            var summary = client.getClinicalSummary(w.getEncounterId());
            if (summary == null || !w.getEncounterId().equals(summary.encounterId())) throw new G4InvalidResponseException();
            content = new DischargeReportRequest(summary.admissionReason(), String.join("\n", summary.diagnoses()), null, null,
                    String.join("\n", summary.examinations()), String.join("\n", summary.treatments()), null, null, null);
        }
        return new DischargeReportResponse(context, content, draft.isPresent(), step.getStatus() == DischargeStepStatus.COMPLETED,
                editable(w), draft.map(ReportDraftStore.Draft::updatedAt).orElse(null));
    }

    public synchronized DischargeReportResponse save(long id, DischargeReportRequest request) {
        medical.getDischargeContext(id);
        var user = users.requireDoctor();
        var store = store();
        Optional<ReportDraftStore.Draft> before = store.find(id);
        try {
            transactions.executeWithoutResult(status -> {
                var w = workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
                if (!w.getDoctorInpe().equals(user.doctorInpe()) || !w.getHospitalId().equals(user.hospitalId())) throw new org.springframework.security.access.AccessDeniedException("Access denied");
                ensureEditable(w);
                var report = step(id);
                store.put(id, new ReportDraftStore.Draft(request, Instant.now(), user.userId()));
                if (report.getStatus() == DischargeStepStatus.COMPLETED && (before.isEmpty() || !before.get().content().equals(request))) {
                    report.setStatus(DischargeStepStatus.PENDING); report.setCompletedAt(null); report.setCompletedBy(null);
                    steps.save(report); event(w, "REPORT_REOPENED", user.userId());
                }
                event(w, "REPORT_DRAFT_SAVED", user.userId());
            });
        } catch (RuntimeException e) { store.restore(id, before); throw e; }
        return get(id);
    }

    public synchronized DischargeReportResponse complete(long id) {
        medical.getDischargeContext(id);
        var user = users.requireDoctor();
        var draft = store().find(id).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "REPORT_INCOMPLETE", "Enregistrez d'abord le brouillon."));
        validateComplete(draft.content());
        transactions.executeWithoutResult(status -> {
            var w = workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
            if (!w.getDoctorInpe().equals(user.doctorInpe()) || !w.getHospitalId().equals(user.hospitalId())) throw new org.springframework.security.access.AccessDeniedException("Access denied");
            ensureEditable(w);
            var report = step(id);
            if (report.getStatus() != DischargeStepStatus.COMPLETED) {
                report.setStatus(DischargeStepStatus.COMPLETED); report.setCompletedAt(Instant.now()); report.setCompletedBy(user.userId());
                steps.save(report); event(w, "REPORT_COMPLETED", user.userId());
            }
        });
        return get(id);
    }
}
