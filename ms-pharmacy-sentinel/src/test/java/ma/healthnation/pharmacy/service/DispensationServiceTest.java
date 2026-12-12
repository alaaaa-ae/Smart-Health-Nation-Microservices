package ma.healthnation.pharmacy.service;

import ma.healthnation.pharmacy.config.DispensationSettings;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository;
import ma.healthnation.pharmacy.integration.DispensationClients;
import ma.healthnation.pharmacy.repository.DispensationRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import ma.healthnation.pharmacy.entity.DispensationTransaction;
import ma.healthnation.pharmacy.repository.DispensationBillingRepository;
import java.util.UUID;
import ma.healthnation.pharmacy.entity.MedicationEntity;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import ma.healthnation.pharmacy.repository.DispensationOutboxRepository;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import java.util.function.Consumer;
import org.springframework.transaction.TransactionStatus;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static ma.healthnation.pharmacy.dto.DispensationContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DispensationServiceTest {
    private final DispensationClients clients = mock(DispensationClients.class);
    private final DispensationRepository repository = mock(DispensationRepository.class);
    private final DispensationBillingRepository billing = mock(DispensationBillingRepository.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final ObjectMapper json = new ObjectMapper();
    private final DispensationSettings settings = new DispensationSettings(null, null, null, Map.of("42", "office-1"), Map.of(), Map.of());
    private final DispensationOutboxRepository outbox = mock(DispensationOutboxRepository.class);
    private final MedicationRepository catalog = mock(MedicationRepository.class);
    private final InventoryDebitService inventory = mock(InventoryDebitService.class);
    private final UUID medicationId = UUID.randomUUID();
    private final DispensationService service = new DispensationService(clients, repository, billing, outbox, catalog, inventory, tx, json,
            new PharmacyActorContextResolver(settings, mock(PharmacyAssignmentRepository.class), true));
    private final Jwt jwt = Jwt.withTokenValue("test")
            .header("alg", "RS256").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
            .claim("uid", "42").claim("roles", List.of("ADMIN_PHARMACIE", "PHARMACIEN"))
            .claim("inpe", "demo-inpe").build();

    @Test
    void closedRightsStillCreateAContext() {
        when(clients.identify(jwt, Map.of("cnie", "DEMO1")))
                .thenReturn(new DispensationClients.Identity("DEMO-INS-1", null, false));

        Eligibility result = service.identify(jwt, null, new Identify("DEMO1"));

        assertFalse(result.droitsOuverts());
        assertNotNull(result.contextId());
        verifyNoInteractions(repository, billing);
    }

    @Test
    void closedRightsStillDebitStockAndQueueTheFhirEvent() throws Exception {
        Confirm request = confirmation(1);
        UUID id = request.dispensationId();
        var row = mock(DispensationTransaction.class);
        when(row.confirmedAt()).thenReturn(Instant.parse("2026-12-06T10:15:00Z"));
        doAnswer(call -> {
            when(row.hash()).thenReturn(call.getArgument(3, String.class));
            return null;
        }).when(repository).create(eq(id), eq("42"), eq("office-1"), anyString());
        when(repository.findForUpdateByIdAndActorUidAndOfficeCode(id, "42", "office-1"))
                .thenReturn(Optional.of(row));
        when(repository.findByIdAndActorUidAndOfficeCode(id, "42", "office-1"))
                .thenReturn(Optional.empty(), Optional.of(row), Optional.of(row), Optional.of(row));
        when(outbox.status(id)).thenReturn(Optional.empty(), Optional.of("EN_ATTENTE"), Optional.of("EN_ATTENTE"));
        when(catalog.find(medicationId)).thenReturn(Optional.of(new MedicationEntity(medicationId,
                "CIP", "demo", "Amlodipine", null, "5 mg", "comprimé", "C08CA01", "comprimé", null, true, true)));
        doAnswer(call -> {
            call.<Consumer<TransactionStatus>>getArgument(0).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());

        Status result = service.confirm(jwt, null, request);
        Status replay = service.confirm(jwt, null, request);

        assertEquals("EN_ATTENTE", result.publication());
        assertEquals(result, replay);
        assertEquals("NON_COMMUNIQUE", result.dpi());
        assertEquals("NON_COMMUNIQUE", result.facturation());
        var payload = ArgumentCaptor.forClass(String.class);
        verify(outbox).add(eq(id), eq("ORD-1"), payload.capture());
        var event = json.readTree(payload.getValue());
        assertEquals(id + "-1", event.at("/identifier/0/value").asText());
        assertEquals("MedicationRequest/ORD-1", event.at("/authorizingPrescription/0/reference").asText());
        assertEquals("Amlodipine 5 mg comprimé", event.at("/medicationCodeableConcept/text").asText());
        assertEquals("C08CA01", event.at("/medicationCodeableConcept/coding/0/code").asText());
        assertEquals(30, event.at("/daysSupply/value").asInt());
        assertFalse(event.has("subject"));
        verify(inventory).debit(id, "office-1", "42", List.of(new InventoryDebitService.Line(medicationId, 1)));
        verify(clients).identify(jwt, Map.of("cnie", "DEMO1"));
        verify(clients).read(jwt, "office-1", "DEMO-INS-1", "ORD-1");
        verifyNoMoreInteractions(clients);
        verifyNoInteractions(billing);
    }

    @Test
    void zeroDispensedQuantityDoesNotSendAnything() {
        Confirm request = confirmation(0);

        assertEquals(422, assertThrows(ResponseStatusException.class, () -> service.confirm(jwt, null, request))
                .getStatusCode().value());
        verify(repository, never()).create(any(), anyString(), anyString(), anyString());
        verifyNoInteractions(outbox, inventory, billing);
    }

    private Confirm confirmation(int quantity) {
        when(clients.identify(jwt, Map.of("cnie", "DEMO1")))
                .thenReturn(new DispensationClients.Identity("DEMO-INS-1", null, false));
        when(clients.read(jwt, "office-1", "DEMO-INS-1", "ORD-1")).thenReturn(new DpiPrescription(
                new Prescription("ORD-1", List.of(new PrescriptionLine("ORD-1", null, "Demo", null, null, null))),
                "Patient/demo", json.createObjectNode().put("text", "Demo"), null));
        return new Confirm(UUID.randomUUID(), service.identify(jwt, null, new Identify("DEMO1")).contextId(),
                "ORD-1", List.of(new SelectedLine("ORD-1", quantity, medicationId, 30)));
    }
}
