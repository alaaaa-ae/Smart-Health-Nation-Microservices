package ma.healthnation.pharmacy.controller;

import ma.healthnation.pharmacy.service.DispensationService;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import static ma.healthnation.pharmacy.integration.DispensationClients.FHIR_PATH;

@Profile("dpi-demo")
@RestController
@RequestMapping(FHIR_PATH)
class DpiDemoAdapter {
    private static final String REFERENCE = "ORD-2026-00318";
    private static final String LABEL = "Produit de demonstration";
    private static final String PATIENT = "Patient/demo-patient";
    private final String demoIns;
    private final DispensationService service;
    private final ObjectMapper json;

    DpiDemoAdapter(@Value("${pharmacy.demo.ins}") String demoIns, DispensationService service, ObjectMapper json) {
        this.demoIns = demoIns;
        this.service = service;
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
}
