package ma.smarthealth.g5.discharge.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import ma.smarthealth.g5.discharge.config.DischargeProperties;
import ma.smarthealth.g5.discharge.dto.*;
import ma.smarthealth.g5.discharge.client.g4.dto.*;
import ma.smarthealth.g5.discharge.exception.ApiException;
import ma.smarthealth.g5.discharge.repository.DischargeWorkflowRepository;
import ma.smarthealth.g5.discharge.security.G1Identity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

/** Read-only adapter reusing the Patient search/$everything contract used by G5 Exchange. */
@Component
@ConditionalOnProperty(name="discharge.g4.mode",havingValue="fhir",matchIfMissing=true)
public class FhirG4DpiReadClient implements G4DpiClient {
    private final RestClient http;
    private final DischargeWorkflowRepository workflows;
    public FhirG4DpiReadClient(DischargeProperties properties,DischargeWorkflowRepository workflows,
            @Value("${discharge.auth.mode:g1}") String authMode,RestClient.Builder builder) {
        if(!"g1".equals(authMode))throw new IllegalStateException("FHIR G4 mode requires G1 authentication");
        this.workflows=workflows;
        var factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.getG4().getConnectTimeoutMs());
        factory.setReadTimeout(properties.getG4().getReadTimeoutMs());
        http=builder.baseUrl(properties.getG4().getBaseUrl()).requestFactory(factory)
            .defaultHeader("Accept","application/fhir+json, application/json").build();
    }
    private ApiException error(HttpStatus status,String code,String message) {return new ApiException(status,code,message);}
    private ApiException invalid() {return error(HttpStatus.BAD_GATEWAY,"G4_INVALID_RESPONSE","Reponse FHIR G4 incomplete ou incoherente.");}
    private G1Identity identity() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(!(auth instanceof JwtAuthenticationToken token)||!auth.isAuthenticated())
            throw error(HttpStatus.UNAUTHORIZED,"G1_TOKEN_REQUIRED","Authentification G1 requise.");
        List<String> roles=token.getToken().getClaimAsStringList("roles");
        var attributes=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet
                && servlet.getRequest().getRequestURI().startsWith("/api/reception/")) {
            var receptionist=G1Identity.require("RECEPTIONNISTE");
            return new G1Identity(receptionist.uid(),List.of("RECEPTIONNISTE"),receptionist.activeHospital(),receptionist.hospitals(),receptionist.inpe());
        }
        return G1Identity.require(roles!=null&&roles.contains("MEDECIN")?"MEDECIN":"RECEPTIONNISTE");
    }
    private JsonNode get(String path,Object... values) {
        var user=identity();var token=(JwtAuthenticationToken)SecurityContextHolder.getContext().getAuthentication();
        try {
            var result=http.get().uri(path,values).headers(h->{h.setBearerAuth(token.getToken().getTokenValue());h.set("X-Active-Hospital-Id",user.activeHospital());})
                .retrieve().body(JsonNode.class);
            if(result==null)throw invalid();return result;
        } catch(RestClientResponseException ex) {
            var status=switch(ex.getStatusCode().value()) {
                case 401 -> HttpStatus.UNAUTHORIZED;case 403 -> HttpStatus.FORBIDDEN;
                case 404 -> HttpStatus.NOT_FOUND;case 429 -> HttpStatus.TOO_MANY_REQUESTS;
                case 500,502,503,504 -> HttpStatus.SERVICE_UNAVAILABLE;default -> HttpStatus.BAD_GATEWAY;
            };
            throw error(status,"G4_READ_FAILED","Lecture G4 refusee ou indisponible (HTTP "+ex.getStatusCode().value()+").");
        } catch(RestClientException ex) {throw error(HttpStatus.SERVICE_UNAVAILABLE,"G4_UNAVAILABLE","Service G4 indisponible.");}
    }
    private List<JsonNode> resources(JsonNode root) {
        if(!"Bundle".equals(root.path("resourceType").asText()))throw invalid();
        // Never silently accept a partial dossier, nor send the bearer to arbitrary next URLs.
        for(var link:root.path("link"))if("next".equals(link.path("relation").asText()))
            throw error(HttpStatus.BAD_GATEWAY,"G4_PAGINATION_UNSUPPORTED","Dossier G4 pagine : contrat de pagination a confirmer.");
        if(root.has("entry")&&!root.path("entry").isArray())throw invalid();
        List<JsonNode> result=new ArrayList<>();
        for(var entry:root.path("entry")) {var r=entry.path("resource");if(!r.isObject()||!r.hasNonNull("resourceType"))throw invalid();result.add(r);}
        return result;
    }
    private String id(JsonNode r) {String id=r.path("id").asText();if(!id.matches("[A-Za-z0-9.-]{1,64}"))throw invalid();return id;}
    private boolean ref(JsonNode node,String type,String id) {return (type+"/"+id).equals(node.path("reference").asText());}
    private String referenceId(JsonNode node,String type) {
        String value=node.path("reference").asText();if(!value.matches(type+"/[A-Za-z0-9.-]{1,64}"))throw invalid();return value.substring(type.length()+1);
    }
    private boolean hasIns(JsonNode p,String ins) {for(var i:p.path("identifier"))if(ins.equals(i.path("value").asText()))return true;return false;}
    private JsonNode patient(String ins) {
        if(ins==null||!ins.matches("[A-Za-z0-9-]{3,64}"))throw error(HttpStatus.BAD_REQUEST,"PATIENT_INS_REQUIRED","INS du patient requis pour retrouver le sejour G4.");
        var patients=resources(get("/Patient?identifier={ins}",ins)).stream().filter(r->"Patient".equals(r.path("resourceType").asText())).toList();
        if(patients.isEmpty())throw error(HttpStatus.NOT_FOUND,"G4_PATIENT_NOT_FOUND","Patient introuvable dans G4.");
        if(patients.size()!=1||!hasIns(patients.get(0),ins))throw invalid();id(patients.get(0));return patients.get(0);
    }
    private record Dossier(String ins,JsonNode patient,List<JsonNode> resources) {}
    private Dossier dossier(String ins) {
        var p=patient(ins);String pid=id(p);var all=resources(get("/Patient/{id}/$everything",pid));
        var ps=all.stream().filter(r->"Patient".equals(r.path("resourceType").asText())).toList();
        if(ps.size()!=1||!pid.equals(id(ps.get(0)))||!hasIns(ps.get(0),ins))throw invalid();return new Dossier(ins,ps.get(0),all);
    }
    private String workflowIns(String eid) {
        var user=identity();var w=workflows.findByEncounterId(eid).orElseThrow(()->error(HttpStatus.BAD_REQUEST,"PATIENT_INS_REQUIRED","INS requis lors de la creation de sortie."));
        if(!user.activeHospital().equals(w.getHospitalId())||user.roles().contains("MEDECIN")&&!user.inpe().equals(w.getDoctorInpe()))
            throw error(HttpStatus.FORBIDDEN,"G4_CONTEXT_FORBIDDEN","Sejour non autorise.");
        return w.getPatientIns();
    }
    private String doctor(JsonNode e,List<JsonNode> all) {
        var user=identity();if(!user.roles().contains("MEDECIN"))return null;
        for(var participant:e.path("participant")) {
            var individual=participant.path("individual");
            // G4's Encounter contract identifies the assigned practitioner by the
            // canonical Practitioner/{INPE} reference. Compare it to the signed G1 claim.
            if(("Practitioner/"+user.inpe()).equals(individual.path("reference").asText()))return user.inpe();
        }
        throw error(HttpStatus.FORBIDDEN,"G4_DOCTOR_ASSIGNMENT_UNCONFIRMED","G4 ne confirme pas l'affectation du medecin a ce sejour.");
    }
    private JsonNode encounter(Dossier d,String eid) {
        var matches=d.resources().stream().filter(r->"Encounter".equals(r.path("resourceType").asText())&&eid.equals(r.path("id").asText())).toList();
        if(matches.isEmpty())throw error(HttpStatus.NOT_FOUND,"G4_ENCOUNTER_NOT_FOUND","Sejour introuvable pour ce patient.");
        if(matches.size()!=1)throw invalid();var e=matches.get(0);
        if(!ref(e.path("subject"),"Patient",id(d.patient())))throw invalid();
        if(!identity().activeHospital().equals(referenceId(e.path("serviceProvider"),"Organization")))
            throw error(HttpStatus.FORBIDDEN,"G4_HOSPITAL_FORBIDDEN","Sejour hors de l'etablissement actif.");return e;
    }
    private Instant instant(JsonNode n) {
        if(n.isMissingNode()||n.isNull())return null;
        try{return OffsetDateTime.parse(n.asText()).toInstant();}catch(java.time.format.DateTimeParseException ex){throw invalid();}
    }
    private String display(JsonNode n) {
        if(n.hasNonNull("text"))return n.path("text").asText();for(var c:n.path("coding"))if(c.hasNonNull("display"))return c.path("display").asText();return n.path("display").asText("");
    }
    private List<JsonNode> scoped(Dossier d,String eid,String type) {
        return d.resources().stream().filter(r->type.equals(r.path("resourceType").asText())&&ref(r.path("encounter"),"Encounter",eid))
            .filter(r->!r.has("subject")||ref(r.path("subject"),"Patient",id(d.patient()))).toList();
    }
    private EncounterSummaryDto summary(Dossier d,JsonNode e) {
        String eid=id(e);encounter(d,eid);String hospital=referenceId(e.path("serviceProvider"),"Organization");
        return new EncounterSummaryDto(eid,d.ins(),e.path("class").path("code").asText(),e.path("status").asText(),
            display(e.path("reasonCode").path(0)),instant(e.path("period").path("start")),instant(e.path("period").path("end")),
            doctor(e,d.resources()),null,hospital,e.path("serviceProvider").path("display").asText(hospital),
            scoped(d,eid,"Procedure").stream().map(r->display(r.path("code"))).toList(),"G4_FHIR_API");
    }
    @Override public G4PatientDto getPatientByIns(String ins) {
        var d=dossier(ins);boolean assigned=d.resources().stream().filter(r->"Encounter".equals(r.path("resourceType").asText()))
            .anyMatch(e->ref(e.path("subject"),"Patient",id(d.patient()))&&ref(e.path("serviceProvider"),"Organization",identity().activeHospital()));
        if(!assigned)throw error(HttpStatus.FORBIDDEN,"G4_PATIENT_FORBIDDEN","Aucun sejour du patient dans l'etablissement actif.");
        var p=d.patient();LocalDate birth=null;
        if(p.hasNonNull("birthDate"))try{birth=LocalDate.parse(p.path("birthDate").asText());}catch(java.time.format.DateTimeParseException ex){throw invalid();}
        return new G4PatientDto(ins,id(p),p.path("name").path(0).path("given").path(0).asText(),p.path("name").path(0).path("family").asText(),birth,p.path("gender").asText());
    }
    @Override public JsonNode getEverythingBundle(String ins, String encounterId) {
        var patient = patient(ins);
        var bundle = get("/Patient/{id}/$everything", id(patient));
        // Run the same strict Bundle/resource and pagination checks used by the existing G4 readers.
        var all = resources(bundle);
        var expected = all.stream().filter(r -> "Encounter".equals(r.path("resourceType").asText())
                && encounterId.equals(r.path("id").asText())).toList();
        if (expected.size() != 1 || !ref(expected.get(0).path("subject"), "Patient", id(patient))) throw invalid();
        return bundle.deepCopy();
    }
    @Override public Optional<PatientSummaryDto> findPatientByIns(String ins) {
        if(findEncountersByPatientIns(ins).isEmpty())throw error(HttpStatus.FORBIDDEN,"G4_PATIENT_FORBIDDEN","Aucun sejour dans l'etablissement actif.");
        var p=patient(ins);return Optional.of(new PatientSummaryDto(ins,p.path("name").path(0).path("family").asText(),p.path("name").path(0).path("given").path(0).asText(),p.path("gender").asText(),p.path("birthDate").asText(null),"G4_FHIR_API"));
    }
    @Override public List<EncounterSummaryDto> findEncountersByPatientIns(String ins) {
        var user=identity();
        // Reception uses only identity/stay routes, without requesting the clinical $everything dossier.
        var p=patient(ins);
        var d=user.roles().contains("MEDECIN")?dossier(ins):new Dossier(ins,p,resources(get("/Encounter?patient={id}",id(p))));
        var hospital=user.activeHospital();return d.resources().stream().filter(r->"Encounter".equals(r.path("resourceType").asText()))
            .filter(r->ref(r.path("serviceProvider"),"Organization",hospital)).map(e->summary(d,e)).toList();
    }
    @Override public Optional<EncounterSummaryDto> findEncounterById(String eid) {
        String ins=workflowIns(eid);
        if(!identity().roles().contains("MEDECIN"))return findEncountersByPatientIns(ins).stream().filter(e->eid.equals(e.encounterId())).findFirst();
        var d=dossier(ins);return Optional.of(summary(d,encounter(d,eid)));
    }
    @Override public G4EncounterDto getEncounterById(String eid) {return getEncounterById(eid,workflowIns(eid));}
    @Override public G4EncounterDto getEncounterById(String eid,String ins) {
        if(ins==null||ins.isBlank())ins=workflowIns(eid);var d=dossier(ins);var e=summary(d,encounter(d,eid));
        return new G4EncounterDto(e.encounterId(),e.patientIns(),e.hospitalId(),e.doctorInpe(),null,e.encounterClass(),e.status(),e.startDate(),e.endDate());
    }
    @Override public G4ClinicalSummaryDto getClinicalSummary(String eid) {
        G1Identity.require("MEDECIN");
        var d=dossier(workflowIns(eid));var e=encounter(d,eid);doctor(e,d.resources());
        return new G4ClinicalSummaryDto(eid,display(e.path("reasonCode").path(0)),
            scoped(d,eid,"Condition").stream().map(r->display(r.path("code"))).toList(),
            scoped(d,eid,"Observation").stream().map(r->display(r.path("code"))+" "+r.path("valueQuantity").path("value").asText("")+" "+r.path("valueQuantity").path("unit").asText("")).toList(),
            scoped(d,eid,"DiagnosticReport").stream().map(r->display(r.path("code"))).toList(),
            scoped(d,eid,"MedicationRequest").stream().map(r->display(r.path("medicationCodeableConcept"))+" "+r.path("dosageInstruction").path(0).path("text").asText("")).toList(),
            d.resources().stream().filter(r->"AllergyIntolerance".equals(r.path("resourceType").asText())&&ref(r.path("patient"),"Patient",id(d.patient()))).map(r->display(r.path("code"))).toList(),List.of());
    }
    @Override public List<G4DocumentReferenceDto> getDocuments(String eid) {
        G1Identity.require("MEDECIN");
        var d=dossier(workflowIns(eid));doctor(encounter(d,eid),d.resources());
        return d.resources().stream().filter(r->"DocumentReference".equals(r.path("resourceType").asText()))
            .filter(r->ref(r.path("subject"),"Patient",id(d.patient())))
            .filter(r->{for(var e:r.path("context").path("encounter"))if(ref(e,"Encounter",eid))return true;return false;})
            .map(r->new G4DocumentReferenceDto(id(r),eid,display(r.path("type")),r.path("status").asText(),instant(r.path("date")))).toList();
    }
    @Override public G4DocumentReferenceDto getDocument(String eid,String documentId) {
        return getDocuments(eid).stream().filter(d->documentId.equals(d.documentId())).findFirst()
            .orElseThrow(()->error(HttpStatus.NOT_FOUND,"G4_DOCUMENT_NOT_FOUND","Document introuvable pour ce sejour."));
    }
    @Override public EncounterSummaryDto createEncounter(CreateEncounterRequest request,String hospital) {throw error(HttpStatus.NOT_IMPLEMENTED,"G4_READ_ONLY","Integration G4 en lecture seule.");}
    @Override public boolean closeEncounter(String eid) {return false;}
}
