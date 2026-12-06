package ma.healthnation.pharmacy.controller;

import ma.healthnation.pharmacy.service.DispensationService;

import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static ma.healthnation.pharmacy.integration.DispensationClients.FHIR_PATH;
import static ma.healthnation.pharmacy.integration.DispensationClients.IDENTIFIER_SYSTEM;

@Profile("dpi-demo")
@RestController
@RequestMapping(FHIR_PATH)
class DpiDemoAdapter {
    private static final String REFERENCE = "ORD-2026-00318";
    private static final String LABEL = "Produit de demonstration";
    private static final String PATIENT = "Patient/demo-patient";
    private final String demoIns;
    private final DispensationService service;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    DpiDemoAdapter(@Value("${pharmacy.demo.ins}") String demoIns, DispensationService service, JdbcTemplate db, ObjectMapper json) {
        this.demoIns = demoIns;
        this.service = service;
        this.db = db;
        this.json = json;
    }

    @GetMapping(value = "/MedicationRequest", produces = "application/fhir+json")
    JsonNode read(@AuthenticationPrincipal Jwt jwt,
                  @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @RequestParam String patient, @RequestParam String status) {
        service.actor(jwt, office);
        var bundle = json.createObjectNode().put("resourceType", "Bundle").put("type", "searchset");
        var entries = bundle.putArray("entry");
        if (demoIns.equals(patient) && "active".equals(status)) {
            var request = entries.addObject().putObject("resource").put("resourceType", "MedicationRequest")
                    .put("id", REFERENCE).put("status", "active").put("intent", "order");
            request.putObject("subject").put("reference", PATIENT);
            request.putObject("medicationCodeableConcept").put("text", LABEL);
            request.putArray("dosageInstruction").addObject().put("text", "Posologie de demonstration");
            request.putObject("dispenseRequest").putObject("quantity").put("value", 2).put("unit", "boite");
        }
        return bundle;
    }

    @PostMapping(value = "/MedicationDispense", consumes = "application/fhir+json")
    ResponseEntity<Void> dispense(@AuthenticationPrincipal Jwt jwt,
                  @RequestHeader(name = PharmacyActorContextResolver.OFFICE_HEADER, required = false) String office, @RequestHeader("If-None-Exist") String condition,
                                  @RequestBody JsonNode resource) {
        var actor = service.actor(jwt, office);
        JsonNode identifier = resource.path("identifier").path(0);
        String key = identifier.path("value").asText();
        int quantity = resource.path("quantity").path("value").asInt();
        if (!key.matches("[0-9a-f-]{36}-1") || !IDENTIFIER_SYSTEM.equals(identifier.path("system").asText())
                || !(("identifier=" + IDENTIFIER_SYSTEM + "%7C" + key).equals(condition))
                || !"MedicationDispense".equals(resource.path("resourceType").asText())
                || !"completed".equals(resource.path("status").asText())
                || !PATIENT.equals(resource.path("subject").path("reference").asText())
                || !("MedicationRequest/" + REFERENCE).equals(resource.path("authorizingPrescription")
                        .path(0).path("reference").asText())
                || !LABEL.equals(resource.path("medicationCodeableConcept").path("text").asText())
                || !("Practitioner/" + actor.inpe()).equals(resource.path("performer").path(0).path("actor").path("reference").asText())
                || quantity < 1 || quantity > 2) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        final UUID id;
        try {
            id = UUID.fromString(key.substring(0, 36));
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        }
        int inserted = db.update("""
                insert into dpi_demo_receipt (dispensation_id, quantity) values (?, ?)
                on conflict (dispensation_id) do nothing
                """, id, quantity);
        return ResponseEntity.status(inserted == 1 ? HttpStatus.CREATED : HttpStatus.OK).build();
    }
}
