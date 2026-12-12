package ma.healthnation.pharmacy.service;

import ma.healthnation.pharmacy.repository.DispensationOutboxRepository;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.integration.DispensationClients;
import ma.healthnation.pharmacy.repository.DispensationRepository;
import ma.healthnation.pharmacy.repository.DispensationBillingRepository;
import ma.healthnation.pharmacy.entity.MedicationEntity;
import ma.healthnation.pharmacy.entity.DispensationTransaction;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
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
    private final DispensationOutboxRepository outbox;
    private final MedicationRepository medications;
    private final InventoryDebitService inventory;
    private final DispensationRepository repository;
    private final DispensationBillingRepository billing;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final PharmacyActorContextResolver actorResolver;

    public DispensationService(DispensationClients clients, DispensationRepository repository,
                               DispensationBillingRepository billing, DispensationOutboxRepository outbox,
                               MedicationRepository medications, InventoryDebitService inventory,
                               TransactionTemplate transaction, ObjectMapper json, PharmacyActorContextResolver actorResolver) {
        this.clients = clients;
        this.outbox = outbox;
        this.medications = medications;
        this.inventory = inventory;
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
        contexts.put(id, new Context(actor, identity.ins(), Instant.now().plus(CONTEXT_TTL)));
        return new Eligibility(id, identity.organisme(), identity.open());
    }

    public Prescription prescription(Jwt jwt, String office, UUID id, String reference) {
        Context context = context(jwt, office, id);
        return clients.read(jwt, context.actor().office(), context.ins(), reference).view();
    }

    public List<Prescription> prescriptions(Jwt jwt, String office, UUID id) {
        Context context = context(jwt, office, id);
        return clients.readActive(jwt, context.actor().office(), context.ins()).stream()
                .map(DpiPrescription::view).toList();
    }

    public Status confirm(Jwt jwt, String office, Confirm request) {
        Actor actor = actor(jwt, office);
        UUID id = request.dispensationId();
        SelectedLine selected = request.lines().getFirst();
        String hash = hash(encode(Arrays.asList(request.prescriptionRef(), selected)));
        var previous = repository.findByIdAndActorUidAndOfficeCode(id, actor.uid(), actor.office());
        if (previous.isPresent()) {
            checkRequest(previous.get(), hash);
            if (outbox.status(id).isPresent()) {
                return status(jwt, office, id);
            }
        }

        Context context = context(jwt, office, request.contextId());
        DpiPrescription prescription = clients.read(jwt, actor.office(), context.ins(), request.prescriptionRef());
        PrescriptionLine line = prescription.view().lines().getFirst();
        if (!line.lineRef().equals(selected.lineRef()) || selected.quantity() <= 0 || selected.daysSupply() <= 0
                || (line.prescribedQuantity() != null
                && BigDecimal.valueOf(selected.quantity()).compareTo(line.prescribedQuantity()) > 0)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Ligne, quantité ou durée invalide");
        }
        MedicationEntity medication = medications.find(selected.medicationId())
                .filter(item -> item.active() && item.atcCode() != null && !item.atcCode().isBlank())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Le produit remis doit être actif et avoir un code ATC"));

        transaction.executeWithoutResult(ignored -> {
            repository.create(id, actor.uid(), actor.office(), hash);
            DispensationTransaction row = load(id, actor, true);
            checkRequest(row, hash);
            if (outbox.status(id).isPresent()) {
                return;
            }
            inventory.debit(id, actor.office(), actor.uid(),
                    List.of(new InventoryDebitService.Line(medication.id(), selected.quantity())));
            String payload = encode(medicationDispense(
                    id + "-1", request.prescriptionRef(), row, actor, selected, medication));
            if (actor.sector() == ma.healthnation.pharmacy.entity.PharmacySector.PRIVATE) {
                outbox.add(id, request.prescriptionRef(), payload);
            } else {
                outbox.add(id, request.prescriptionRef(), actor.sector(), payload);
            }
        });
        return status(jwt, office, id);
    }

    public Status status(Jwt jwt, String office, UUID id) {
        DispensationTransaction row = load(id, actor(jwt, office), false);
        var publication = outbox.status(id);
        if (publication.isPresent()) {
            return new Status(id, "NON_COMMUNIQUE", "NON_COMMUNIQUE", publication.get());
        }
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
        return new Status(id, row.dpi(), state, null);
    }

    private com.fasterxml.jackson.databind.JsonNode medicationDispense(
            String lineId, String prescriptionRef, DispensationTransaction row, Actor actor,
            SelectedLine selected, MedicationEntity medication) {
        var resource = json.createObjectNode();
        resource.put("resourceType", "MedicationDispense");
        resource.putArray("identifier").addObject()
                .put("system", DispensationClients.IDENTIFIER_SYSTEM).put("value", lineId);
        resource.put("status", "completed");
        var concept = resource.putObject("medicationCodeableConcept");
        concept.put("text", String.join(" ", java.util.stream.Stream.of(
                        medication.internationalNonproprietaryName(), medication.strength(), medication.pharmaceuticalForm())
                .filter(value -> value != null && !value.isBlank()).toList()));
        concept.putArray("coding").addObject()
                .put("system", "http://www.whocc.no/atc").put("code", medication.atcCode());
        resource.putArray("authorizingPrescription").addObject()
                .put("reference", "MedicationRequest/" + prescriptionRef);
        var performer = resource.putArray("performer").addObject();
        performer.putObject("actor").put("reference", "Practitioner/" + actor.inpe());
        performer.putObject("onBehalfOf").put("reference", "Organization/" + actor.office());
        resource.put("whenHandedOver", row.confirmedAt().toString());
        resource.putObject("quantity").put("value", selected.quantity());
        resource.putObject("daysSupply").put("value", selected.daysSupply());
        return resource;
    }

    private DispensationTransaction load(UUID id, Actor actor, boolean lock) {
        var row = lock ? repository.findForUpdateByIdAndActorUidAndOfficeCode(id, actor.uid(), actor.office())
                : repository.findByIdAndActorUidAndOfficeCode(id, actor.uid(), actor.office());
        return row.orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Délivrance introuvable"));
    }

    private void checkRequest(DispensationTransaction row, String hash) {
        if (!row.hash().equals(hash)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Identifiant déjà utilisé pour une autre délivrance");
        }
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
        return new Actor(actor.uid(), actor.officeCode(), actor.inpe(), actor.sector());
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

    public record Actor(String uid, String office, String inpe, ma.healthnation.pharmacy.entity.PharmacySector sector) {
        public Actor(String uid, String office, String inpe) {
            this(uid, office, inpe, ma.healthnation.pharmacy.entity.PharmacySector.PRIVATE);
        }
    }
    private record Context(Actor actor, String ins, Instant expiresAt) {}
}
