package ma.healthnation.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.repository.PharmacyRepository;
import ma.healthnation.pharmacy.repository.SentinelNetworkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class SentinelNetworkServiceTest {
    private final SentinelNetworkRepository network = mock(SentinelNetworkRepository.class);
    private final PharmacyRepository offices = mock(PharmacyRepository.class);
    private final SentinelNetworkService service = new SentinelNetworkService(network, offices);

    @Test
    void enrollsActiveOfficeOnce() {
        when(offices.findByCode("RAB-1")).thenReturn(Optional.of(office(true)));
        when(network.activeSince("RAB-1")).thenReturn(Optional.empty());

        var status = service.enroll(" rab-1 ", "3");

        assertTrue(status.sentinel());
        verify(network).enroll(any(), any(), any());
    }

    @Test
    void enrollingTwiceKeepsTheFirstEnrolment() {
        Instant since = Instant.parse("2026-11-01T00:00:00Z");
        when(offices.findByCode("RAB-1")).thenReturn(Optional.of(office(true)));
        when(network.activeSince("RAB-1")).thenReturn(Optional.of(since));

        assertEquals(since, service.enroll("RAB-1", "3").enrolledAt());
        verify(network, never()).enroll(anyString(), anyString(), any());
    }

    @Test
    void inactiveOrUnknownOfficeCannotJoin() {
        when(offices.findByCode("RAB-1")).thenReturn(Optional.of(office(false)));
        when(offices.findByCode("NOPE")).thenReturn(Optional.empty());

        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY,
                assertThrows(ResponseStatusException.class, () -> service.enroll("RAB-1", "3")).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ResponseStatusException.class, () -> service.enroll("NOPE", "3")).getStatusCode());
    }

    private static PharmacyEntity office(boolean active) {
        return new PharmacyEntity("RAB-1", "Officine", "Adresse", "RABAT-SALE-KENITRA", "RAB",
                null, null, active, BigDecimal.ZERO, BigDecimal.ZERO);
    }
}
