package ma.smarthealth.g5.discharge.checklist;

import java.time.Instant;
import java.util.*;
import ma.smarthealth.g5.discharge.checklist.ChecklistModels.*;
import ma.smarthealth.g5.discharge.client.G4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.G4ResourceNotFoundException;
import ma.smarthealth.g5.discharge.client.g4.dto.G4EncounterDto;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.dto.response.DischargeContextResponse;
import ma.smarthealth.g5.discharge.exception.*;
import ma.smarthealth.g5.discharge.instructions.DischargeInstructionsService;
import ma.smarthealth.g5.discharge.prescription.DischargePrescriptionService;
import ma.smarthealth.g5.discharge.report.DischargeReportService;
import ma.smarthealth.g5.discharge.report.ReportDraftStore;
import ma.smarthealth.g5.discharge.repository.*;
import ma.smarthealth.g5.discharge.security.CurrentUserContext;
import ma.smarthealth.g5.discharge.security.CurrentUserProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only evaluation. Progress counts statuses; readiness additionally verifies the documents and encounter. */
@Service
public class DischargeChecklistService {
    private static final List<DischargeStepType> ORDER=List.of(DischargeStepType.REPORT,DischargeStepType.PRESCRIPTION,DischargeStepType.INSTRUCTIONS,DischargeStepType.MEDICAL_DECISION);
    private final CurrentUserProvider users;
    private final DischargeWorkflowRepository workflows;
    private final DischargeStepRepository steps;
    private final ObjectProvider<G4DpiClient> clients;
    private final ObjectProvider<ReportDraftStore> stores;
    private final DischargeReportService reports;
    private final DischargePrescriptionService prescriptions;
    private final DischargeInstructionsService instructions;
    public DischargeChecklistService(CurrentUserProvider users,DischargeWorkflowRepository workflows,DischargeStepRepository steps,
            ObjectProvider<G4DpiClient> clients,ObjectProvider<ReportDraftStore> stores,DischargeReportService reports,
            DischargePrescriptionService prescriptions,DischargeInstructionsService instructions) {
        this.users=users;this.workflows=workflows;this.steps=steps;this.clients=clients;this.stores=stores;
        this.reports=reports;this.prescriptions=prescriptions;this.instructions=instructions;
    }
    private static String label(DischargeStepType t) { return switch(t) { case REPORT -> "Compte rendu de sortie"; case PRESCRIPTION -> "Ordonnance de sortie"; case INSTRUCTIONS -> "Consignes de sortie"; case MEDICAL_DECISION -> "Décision médicale"; }; }
    private static boolean statusSatisfied(DischargeStepType t,DischargeStepStatus s) { return s==DischargeStepStatus.COMPLETED || (t==DischargeStepType.PRESCRIPTION && s==DischargeStepStatus.NOT_APPLICABLE); }
    private static boolean editable(DischargeWorkflow w) { return w.getMedicalValidatedAt()==null && (w.getStatus()==DischargeStatus.PREPARING || w.getStatus()==DischargeStatus.WAITING_MEDICAL_VALIDATION); }
    private boolean draftExists(ReportDraftStore store,DischargeStepType type,long id) {
        return switch(type) { case REPORT -> store.find(id).isPresent(); case PRESCRIPTION -> store.findPrescription(id).isPresent(); case INSTRUCTIONS -> store.findInstructions(id).isPresent(); case MEDICAL_DECISION -> false; };
    }
    private static Map<DischargeStepType,List<DischargeStep>> grouped(List<DischargeStep> rows) {
        var m=new EnumMap<DischargeStepType,List<DischargeStep>>(DischargeStepType.class);
        for(var row:rows) if(row.getStepType()!=null) m.computeIfAbsent(row.getStepType(),k->new ArrayList<>()).add(row);
        return m;
    }
    public Summary summarize(List<DischargeStep> rows) {
        var m=grouped(rows);var missing=new ArrayList<String>();int count=0;boolean anomaly=rows.size()!=4;
        for(var type:ORDER) { var matching=m.getOrDefault(type,List.of());
            if(matching.size()!=1 || matching.get(0).getStatus()==null || (matching.get(0).getStatus()==DischargeStepStatus.NOT_APPLICABLE && type!=DischargeStepType.PRESCRIPTION)) { anomaly=true;missing.add(label(type));continue; }
            if(statusSatisfied(type,matching.get(0).getStatus())) count++;else missing.add(label(type));
        }
        return new Summary(anomaly?null:count*25,count,List.copyOf(missing),anomaly?Boolean.TRUE:null,false);
    }
    private DischargeWorkflow authorized(long id,CurrentUserContext user) {
        var w=workflows.findById(id).orElseThrow(DischargeNotFoundException::new);
        if(!user.hospitalId().equals(w.getHospitalId()) || !user.doctorInpe().equals(w.getDoctorInpe())) throw new AccessDeniedException("Access denied.");
        return w;
    }
    @Transactional
    public Checklist evaluate(long id) {
        return evaluateInternal(id, null, false);
    }
    @Transactional
    public Checklist evaluateWithEncounter(long id, G4EncounterDto encounter) {
        return evaluateInternal(id, encounter, true);
    }
    private Checklist evaluateInternal(long id, G4EncounterDto suppliedEncounter, boolean supplied) {
        var user=users.requireDoctor();authorized(id,user);
        var w=workflows.findLockedById(id).orElseThrow(DischargeNotFoundException::new);
        if(!user.hospitalId().equals(w.getHospitalId()) || !user.doctorInpe().equals(w.getDoctorInpe())) throw new AccessDeniedException("Access denied.");
        var all=steps.findAllByDischarge_Id(id);var grouped=grouped(all);var summary=summarize(all);
        var reasons=new ArrayList<Reason>();var prerequisites=new ArrayList<Prerequisite>();
        boolean canEdit=editable(w);G4EncounterDto encounter=null;
        try {
            if (supplied) {
                if (suppliedEncounter == null) throw new DpiServiceUnavailableException();
                encounter=suppliedEncounter;
            } else {
                var client=clients.getIfAvailable();if(client==null) throw new DpiServiceUnavailableException();
                encounter=client.getEncounterById(w.getEncounterId());
            }
            if(encounter==null || !w.getEncounterId().equals(encounter.encounterId()) || !w.getPatientIns().equals(encounter.patientIns())) {
                reasons.add(new Reason("ENCOUNTER_INCONSISTENT","Le séjour ne correspond pas au dossier.",null,true));encounter=null;
            } else {
                if(!user.hospitalId().equals(encounter.hospitalId()) || !user.doctorInpe().equals(encounter.doctorInpe())) throw new AccessDeniedException("Access denied.");
                if(!"IMP".equals(encounter.encounterClass())) reasons.add(new Reason("ENCOUNTER_NOT_ELIGIBLE","Le séjour n'est pas une hospitalisation.",null,true));
                if(canEdit && (!"in-progress".equals(encounter.status()) || encounter.endDate()!=null)) reasons.add(new Reason("ENCOUNTER_NOT_ACTIVE","Le séjour n'est pas actif.",null,true));
            }
        } catch(G4ResourceNotFoundException e) { reasons.add(new Reason("ENCOUNTER_NOT_FOUND","Le séjour est introuvable auprès du DPI.",null,true)); }
          catch(AccessDeniedException e) { throw e; }
          catch(RuntimeException e) { reasons.add(new Reason("G4_UNAVAILABLE","Le DPI est indisponible ; le séjour ne peut pas être vérifié.",null,true)); }
        if(!canEdit) reasons.add(new Reason("WORKFLOW_NOT_EDITABLE","Le dossier ne peut pas être préparé pour une nouvelle décision médicale.",null,false));
        if(w.getMedicalValidatedAt()!=null && (w.getStatus()==DischargeStatus.PREPARING || w.getStatus()==DischargeStatus.WAITING_MEDICAL_VALIDATION))
            reasons.add(new Reason("WORKFLOW_STATUS_INCONSISTENT","La validation médicale est incohérente avec le statut du dossier.",null,true));
        if(summary.progressPercentage()==null) reasons.add(new Reason("STEP_STRUCTURE_INVALID","Les étapes sont absentes, dupliquées ou incohérentes.",null,true));
        var context=encounter==null?null:new DischargeContextResponse(null,encounter);
        var store=stores.getIfAvailable();
        if(store==null) reasons.add(new Reason("DOCUMENT_STORAGE_UNAVAILABLE","Stockage des documents indisponible.",null,true));
        for(var type:ORDER) {
            var matching=grouped.getOrDefault(type,List.of());
            if(matching.size()!=1 || matching.get(0).getStatus()==null) {
                prerequisites.add(new Prerequisite(type,label(type),null,Result.INCONSISTENT,false,"Étape absente ou dupliquée.",false,null));continue;
            }
            var status=matching.get(0).getStatus();
            if(status==DischargeStepStatus.NOT_APPLICABLE && type!=DischargeStepType.PRESCRIPTION) {
                prerequisites.add(new Prerequisite(type,label(type),status,Result.INCONSISTENT,false,"Statut non autorisé pour cette étape.",false,null));continue;
            }
            if(!statusSatisfied(type,status)) {
                Boolean draft=null;Result pendingResult=Result.PENDING;String pendingReason="À préparer.";
                if(type!=DischargeStepType.MEDICAL_DECISION) try { if(store==null) throw new DpiServiceUnavailableException();draft=draftExists(store,type,id); }
                catch(RuntimeException e) { pendingResult=Result.UNAVAILABLE;pendingReason="Stockage du document indisponible.";reasons.add(new Reason("DOCUMENT_STORAGE_UNAVAILABLE",pendingReason,type.name(),true)); }
                prerequisites.add(new Prerequisite(type,label(type),status,pendingResult,false,pendingReason,canEdit && type!=DischargeStepType.MEDICAL_DECISION,draft));
                if(type!=DischargeStepType.MEDICAL_DECISION) reasons.add(new Reason(type+"_INCOMPLETE",label(type)+" à compléter.",type.name(),false));
                continue;
            }
            if(matching.get(0).getCompletedAt()==null || matching.get(0).getCompletedBy()==null || matching.get(0).getCompletedBy().isBlank()) {
                prerequisites.add(new Prerequisite(type,label(type),status,Result.INCONSISTENT,false,"Métadonnées de complétion absentes.",canEdit,null));
                reasons.add(new Reason("STEP_METADATA_INCONSISTENT","Métadonnées de complétion absentes.",type.name(),true));
                continue;
            }
            if(type==DischargeStepType.MEDICAL_DECISION) {
                var savedDecision=store==null?Optional.<ReportDraftStore.MedicalDecision>empty():store.findDecision(id);
                boolean valid=!canEdit && w.getMedicalValidatedAt()!=null && savedDecision.isPresent()
                        && savedDecision.get().validatedAt()!=null
                        && Objects.equals(savedDecision.get().actorId(),matching.get(0).getCompletedBy());
                prerequisites.add(new Prerequisite(type,label(type),status,valid?Result.SATISFIED:Result.INCONSISTENT,valid,valid?null:"Décision présente avant validation du dossier.",false,null));
                if(!valid) reasons.add(new Reason("DECISION_INCONSISTENT","Décision médicale incohérente avec le workflow.",type.name(),true));
                continue;
            }
            Result result=Result.SATISFIED;String text=null;
            if(type==DischargeStepType.REPORT && reports.hasScribeReport(id)) {
                try { reports.verifyScribeReport(w); }
                catch(RuntimeException ex) { result=Result.UNAVAILABLE;text="Rapport Scribe indisponible."; }
            }
            else if(store==null) { result=Result.UNAVAILABLE;text="Stockage du document indisponible."; }
            else try {
                switch(type) {
                    case REPORT -> { var draft=store.find(id); if(draft.isEmpty()) {result=Result.MISSING;text="Document terminé introuvable.";} else reports.validateComplete(draft.get().content()); }
                    case PRESCRIPTION -> { var draft=store.findPrescription(id);if(draft.isEmpty()) {result=Result.MISSING;text="Ordonnance ou décision introuvable.";} else if(status==DischargeStepStatus.NOT_APPLICABLE) prescriptions.validateNotApplicable(draft.get().content()); else prescriptions.validateComplete(draft.get().content()); }
                    case INSTRUCTIONS -> { var draft=store.findInstructions(id);if(draft.isEmpty()) {result=Result.MISSING;text="Consignes terminées introuvables.";} else if(context==null) {result=Result.UNAVAILABLE;text="Contexte du séjour indisponible.";} else instructions.validateCompleteAt(draft.get().content(),context,matching.get(0).getCompletedAt().atZone(java.time.ZoneOffset.UTC).toLocalDate()); }
                    default -> throw new IllegalStateException();
                }
            } catch(ApiException | IllegalArgumentException | NullPointerException ex) {result=Result.INCONSISTENT;text="Document terminé incomplet ou incohérent.";}
              catch(RuntimeException ex) {result=Result.UNAVAILABLE;text="Stockage du document indisponible.";}
            if(result!=Result.SATISFIED) {
                String code=result==Result.MISSING?"REQUIRED_DOCUMENT_MISSING":result==Result.INCONSISTENT?"DOCUMENT_INCONSISTENT":
                        "Contexte du séjour indisponible.".equals(text)?"G4_CONTEXT_UNAVAILABLE":"DOCUMENT_STORAGE_UNAVAILABLE";
                reasons.add(new Reason(code,text,type.name(),true));
            }
            Boolean exists = result==Result.MISSING ? Boolean.FALSE : result==Result.UNAVAILABLE ? null : Boolean.TRUE;
            prerequisites.add(new Prerequisite(type,label(type),status,result,result==Result.SATISFIED,text,canEdit && !(type==DischargeStepType.REPORT && reports.hasScribeReport(id)),exists));
        }
        boolean anomaly=reasons.stream().anyMatch(Reason::anomaly);
        boolean ready=canEdit && !anomaly && prerequisites.stream().filter(p->p.stepType()!=DischargeStepType.MEDICAL_DECISION).allMatch(Prerequisite::satisfied);
        return new Checklist(id,w.getStatus(),summary.progressPercentage(),4,summary.satisfiedSteps(),ready,anomaly,List.copyOf(prerequisites),List.copyOf(reasons),Instant.now());
    }
}
