package ma.healthnation.pharmacy.service;

import ma.healthnation.pharmacy.config.DispensationSettings;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.integration.DispensationClients;
import ma.healthnation.pharmacy.repository.DispensationRepository;
import ma.healthnation.pharmacy.repository.DispensationBillingRepository;
import ma.healthnation.pharmacy.entity.DispensationBillingLine;
import ma.healthnation.pharmacy.entity.DispensationTransaction;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static ma.healthnation.pharmacy.dto.DispensationContracts.*;

@Service
public class DispensationService {
    private static final Duration CONTEXT_TTL = Duration.ofMinutes(10);
    private final Map<UUID, Context> contexts = new java.util.concurrent.ConcurrentHashMap<>();
    private final DispensationClients clients;
    private final DispensationSettings settings;
    private final DispensationRepository repository;
    private final DispensationBillingRepository billing;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final PharmacyActorContextResolver actorResolver;

    public DispensationService(DispensationClients clients, DispensationSettings settings, DispensationRepository repository,
                        DispensationBillingRepository billing, TransactionTemplate transaction, ObjectMapper json, PharmacyActorContextResolver actorResolver) {
        this.clients = clients;
        this.settings = settings;
        this.repository = repository;
        this.billing = billing;
        this.transaction = transaction;
        this.json = json;
        this.actorResolver = actorResolver;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 30000)
    void expireContexts() {
        Instant now = Instant.now();
        contexts.values().removeIf(context -> !context.expiresAt().isAfter(now));
    }

    public Eligibility identify(Jwt jwt, String office, Identify request) {
        Actor actor = actor(jwt, office);
        var identity = clients.identify(jwt, Map.of("cnie", request.cnie()));
        UUID id = UUID.randomUUID();
        contexts.put(id, new Context(actor, identity.ins(), Instant.now().plus(CONTEXT_TTL), new java.util.concurrent.ConcurrentHashMap<>()));
        return new Eligibility(id, identity.organisme(), identity.open());
    }

    public Prescription prescription(Jwt jwt, String office, UUID id, String reference) {
        Context context = context(jwt, office, id);
        return clients.read(jwt, context.actor().office(), context.ins(), reference).view();
    }

    public Status confirm(Jwt jwt, String office, Confirm request) {
        Context context = context(jwt, office, request.contextId());
        var identity = clients.identify(jwt, Map.of("ins", context.ins()));
        if (!context.ins().equals(identity.ins())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Identité modifiée");
        }

        UUID id = request.dispensationId();
        DpiPrescription prescription = context.confirmations().get(id);
        if (prescription == null) {
            prescription = clients.read(jwt, context.actor().office(), context.ins(), request.prescriptionRef());
        }
        if (!request.prescriptionRef().equals(prescription.view().prescriptionRef()) || request.lines().size() != 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Une MedicationRequest par confirmation");
        }
        DpiPrescription confirmedPrescription = prescription;
        DispensedLine line = prepareLine(prescription.view(), request.lines().getFirst());
        String hash = clinicalHash(prescription, line);
        Actor actor = context.actor();

        repository.create(id, actor.uid(), actor.office(), hash);

        boolean recorded = Boolean.TRUE.equals(transaction.execute(ignored -> {
            DispensationTransaction row = load(id, actor, true);
            if ("LEGACY_A_VERIFIER".equals(row.dpi())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Ancienne transaction Kafka à vérifier");
            }
            checkRequest(row, hash, confirmedPrescription, line);
            if (!identity.open()) {
                billing.markOutsideAmo(id);
            }
            context.confirmations().putIfAbsent(id, confirmedPrescription);
            if ("ENREGISTREE".equals(row.dpi())) {
                return true;
            }
            if ("REFUSEE".equals(row.dpi())) {
                return false;
            }
            String lineId = id + "-1";
            String state = clients.dispense(jwt, actor.office(), lineId,
                    medicationDispense(lineId, confirmedPrescription, row, actor, line));
            row.updateDpiStatus(state);
            return "ENREGISTREE".equals(state);
        }));

        if (recorded && identity.open()) {
            transaction.executeWithoutResult(ignored -> {
                DispensationTransaction row = load(id, actor, true);
                billLine(jwt, identity, request, row, actor, 1, line);
            });
        }
        return status(jwt, actor.office(), id);
    }

    public Status status(Jwt jwt, String office, UUID id) {
        DispensationTransaction row = load(id, actor(jwt, office), false);
        List<String> billing = this.billing.billingStatuses(id);
        String state = "A_ENVOYER";
        if (billing.contains("HORS_AMO")) {
            state = "HORS_AMO";
        } else if (billing.contains("A_REPRENDRE")) {
            state = "A_REPRENDRE";
        } else if (billing.contains("EN_ATTENTE_G1")) {
            state = "EN_ATTENTE_G1";
        } else if (billing.contains("REFUSEE")) {
            state = "REFUSEE";
        } else if (billing.size() == row.expectedLines() && !billing.isEmpty()) {
            state = "LIQUIDEE";
        } else if (!billing.isEmpty()) {
            state = "PARTIELLE";
        }
        return new Status(id, row.dpi(), state);
    }

    private DispensedLine prepareLine(Prescription prescription, SelectedLine selected) {
        PrescriptionLine line = prescription.lines().stream()
                .filter(item -> selected.lineRef().equals(item.lineRef())).findFirst().orElse(null);
        if (line == null || selected.quantity() <= 0 || (line.prescribedQuantity() != null
                && BigDecimal.valueOf(selected.quantity()).compareTo(line.prescribedQuantity()) > 0)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Ligne ou quantité invalide");
        }
        return new DispensedLine(line.lineRef(), line.medicationCode(), selected.quantity(), line.unit());
    }

    private BigDecimal amount(DispensedLine line) {
        BigDecimal price = line.medicationCode() == null ? null : settings.price(line.medicationCode());
        return price == null || price.signum() < 0 ? null
                : price.stripTrailingZeros().multiply(BigDecimal.valueOf(line.quantityDispensed()));
    }

    private void billLine(Jwt jwt, DispensationClients.Identity identity, Confirm request, DispensationTransaction row,
                          Actor actor, int index, DispensedLine line) {
        UUID id = request.dispensationId();
        var previous = billing.billingStatus(new DispensationBillingLine.Key(id, index));
        if (previous.isPresent() && !"A_REPRENDRE".equals(previous.get())) {
            return;
        }
        String lineId = id + "-" + index;
        BigDecimal amount = amount(line);
        String status = amount == null ? "A_REPRENDRE" : sendBill(jwt, identity, request, row, actor, line, lineId, amount);
        billing.saveBillingStatus(id, index, status);
    }

    private String sendBill(Jwt jwt, DispensationClients.Identity identity, Confirm request, DispensationTransaction row,
                            Actor actor, DispensedLine line, String lineId, BigDecimal amount) {
        Map<String, Object> payload = Map.ofEntries(
                Map.entry("dispensation_id", lineId),
                Map.entry("fse_id", "FSE-" + lineId),
                Map.entry("ins", identity.ins()),
                Map.entry("prescription_reference", request.prescriptionRef()),
                Map.entry("date_dispensation", row.confirmedAt().atZone(ZoneId.of("Africa/Casablanca")).toLocalDate()),
                Map.entry("code_produit", line.medicationCode()),
                Map.entry("quantite", line.quantityDispensed()),
                Map.entry("montant_facture", amount),
                Map.entry("establishment_code", actor.office()),
                Map.entry("organisme_amo", identity.organisme()),
                Map.entry("inpe_pharmacien", actor.inpe()));
        return clients.bill(jwt, lineId, payload);
    }

    private com.fasterxml.jackson.databind.JsonNode medicationDispense(
            String lineId, DpiPrescription prescription, DispensationTransaction row, Actor actor, DispensedLine line) {
        var resource = json.createObjectNode();
        resource.put("resourceType", "MedicationDispense");
        resource.putArray("identifier").addObject()
                .put("system", DispensationClients.IDENTIFIER_SYSTEM).put("value", lineId);
        resource.put("status", "completed");
        resource.set("medicationCodeableConcept", prescription.medication());
        resource.putObject("subject").put("reference", prescription.subject());
        resource.putArray("authorizingPrescription").addObject()
                .put("reference", "MedicationRequest/" + line.prescriptionLineRef());
        var performer = resource.putArray("performer").addObject();
        performer.putObject("actor").put("reference", "Practitioner/" + actor.inpe());
        performer.putObject("onBehalfOf").put("reference", "Organization/" + actor.office());
        resource.put("whenHandedOver", row.confirmedAt().toString());
        var quantity = resource.putObject("quantity").put("value", line.quantityDispensed());
        if (line.unit() != null) {
            quantity.put("unit", line.unit());
        }
        if (prescription.quantityCode() != null) {
            quantity.put("system", "http://unitsofmeasure.org").put("code", prescription.quantityCode());
        }
        return resource;
    }

    private DispensationTransaction load(UUID id, Actor actor, boolean lock) {
        var row = lock ? repository.findForUpdateByIdAndActorUidAndOfficeCode(id, actor.uid(), actor.office())
                : repository.findByIdAndActorUidAndOfficeCode(id, actor.uid(), actor.office());
        return row.orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Délivrance introuvable"));
    }

    private String clinicalHash(DpiPrescription prescription, DispensedLine line) {
        return hash(encode(Arrays.asList(prescription.view().prescriptionRef(), prescription.subject(),
                prescription.medication().path("text").asText(), prescription.quantityCode(),
                line.quantityDispensed(), line.unit())));
    }

    private void checkRequest(DispensationTransaction row, String hash, DpiPrescription prescription, DispensedLine line) {
        if (row.hash().equals(hash)) {
            return;
        }
        // Accept replays of FHIR transactions created before pricing was separated from the clinical request.
        BigDecimal amount = amount(line);
        if (amount != null && row.hash().equals(hash(encode(Arrays.asList(prescription.view().prescriptionRef(),
                prescription.subject(), prescription.medication().path("text").asText(),
                prescription.quantityCode(), new PricedLine(line, amount)))))) {
            return;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Identifiant déjà utilisé pour une autre délivrance");
    }

    private Context context(Jwt jwt, String selectedOffice, UUID id) {
        Context context = contexts.get(id);
        if (context == null || !context.expiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Contexte absent ou expiré");
        }
        String office = selectedOffice == null ? context.actor().office() : selectedOffice;
        if (!context.actor().equals(actor(jwt, office))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Contexte absent ou expiré");
        }
        return context;
    }

    public Actor actor(Jwt jwt, String office) {
        var actor = actorResolver.resolve(jwt, office);
        return new Actor(actor.uid(), actor.officeCode(), actor.inpe());
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Impossible de préparer la demande");
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public record Actor(String uid, String office, String inpe) {}
    private record Context(Actor actor, String ins, Instant expiresAt, Map<UUID, DpiPrescription> confirmations) {}
    private record PricedLine(DispensedLine line, BigDecimal amount) {}
}
