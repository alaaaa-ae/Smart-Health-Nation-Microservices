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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionCallback;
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
    private final DispensationService service = new DispensationService(clients, settings, repository, billing, tx, json,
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

    void closedRightsAllowDpiWriteWithoutPricesOrAmoBilling() throws Exception {
        Confirm request = confirmation(1);
        var pending = mock(DispensationTransaction.class);
        var recorded = mock(DispensationTransaction.class);
        when(pending.confirmedAt()).thenReturn(Instant.now());
        when(pending.dpi()).thenReturn("EN_ATTENTE");
        when(recorded.dpi()).thenReturn("ENREGISTREE");
        doAnswer(call -> {
            when(pending.hash()).thenReturn(call.getArgument(3, String.class));
            return null;
        }).when(repository).create(eq(request.dispensationId()), eq("42"), eq("office-1"), anyString());
        when(repository.findForUpdateByIdAndActorUidAndOfficeCode(request.dispensationId(), "42", "office-1"))
                .thenReturn(Optional.of(pending));
        when(repository.findByIdAndActorUidAndOfficeCode(request.dispensationId(), "42", "office-1"))
                .thenReturn(Optional.of(recorded));
        when(tx.execute(any())).thenAnswer(call -> call.<TransactionCallback<?>>getArgument(0).doInTransaction(null));
        when(clients.dispense(eq(jwt), eq("office-1"), eq(request.dispensationId() + "-1"), any())).thenReturn("ENREGISTREE");
        when(billing.billingStatuses(request.dispensationId())).thenReturn(List.of("HORS_AMO"));

        Status result = service.confirm(jwt, null, request);

        assertEquals("ENREGISTREE", result.dpi());
        assertEquals("HORS_AMO", result.facturation());
        verify(clients).dispense(eq(jwt), eq("office-1"), eq(request.dispensationId() + "-1"),
                argThat(resource -> resource.path("quantity").path("value").asInt() == 1));
        verify(clients, never()).bill(any(), anyString(), anyMap());
        verify(billing).markOutsideAmo(request.dispensationId());
        verify(pending).updateDpiStatus("ENREGISTREE");
    }

    @Test
    void zeroDispensedQuantityDoesNotSendAnything() {
        Confirm request = confirmation(0);

        assertEquals(422, assertThrows(ResponseStatusException.class, () -> service.confirm(jwt, null, request))
                .getStatusCode().value());
        verify(clients, never()).dispense(any(), anyString(), anyString(), any());
        verify(clients, never()).bill(any(), anyString(), anyMap());
        verifyNoInteractions(repository, billing);
    }

    private Confirm confirmation(int quantity) {
        when(clients.identify(jwt, Map.of("cnie", "DEMO1")))
                .thenReturn(new DispensationClients.Identity("DEMO-INS-1", "CNOPS", true));
        when(clients.identify(jwt, Map.of("ins", "DEMO-INS-1")))
                .thenReturn(new DispensationClients.Identity("DEMO-INS-1", null, false));
        when(clients.read(jwt, "office-1", "DEMO-INS-1", "ORD-1")).thenReturn(new DpiPrescription(
                new Prescription("ORD-1", List.of(new PrescriptionLine("ORD-1", null, "Demo", null, null, null))),
                "Patient/demo", json.createObjectNode().put("text", "Demo"), null));
        return new Confirm(UUID.randomUUID(), service.identify(jwt, null, new Identify("DEMO1")).contextId(),
                "ORD-1", List.of(new SelectedLine("ORD-1", quantity)));
    }
}
