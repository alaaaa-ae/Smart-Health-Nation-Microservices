package ma.healthnation.pharmacy.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import ma.healthnation.pharmacy.controller.PublicPharmacyController;
import ma.healthnation.pharmacy.dto.PharmacyDto;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.repository.PharmacyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class PharmacyServiceTest {
    private final PharmacyRepository repository = mock(PharmacyRepository.class);
    private final PharmacyService service = new PharmacyService(repository);

    @Test
    void rejectsProvinceOutsideSelectedRegion() {
        var office = new PharmacyDto("RAB-1", "Officine", "Adresse", "FES-MEKNES", "RAB",
                null, null, BigDecimal.ZERO, BigDecimal.ZERO);
        var error = assertThrows(ResponseStatusException.class, () -> service.create(office));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, error.getStatusCode());
        verify(repository, never()).insert(any());
    }

    @Test
    void publicDirectoryRequestsActiveOfficesOnly() {
        var office = new PharmacyEntity("RAB-1", "Officine", "Adresse", "RABAT-SALE-KENITRA",
                "RAB", null, null, true, BigDecimal.ZERO, BigDecimal.ZERO);
        when(repository.findAll("", "RAB", null, true)).thenReturn(List.of(office));
        var result = new PublicPharmacyController(service).list(null, " rab ");
        assertEquals(List.of("RAB-1"), result.stream().map(item -> item.pharmacyId()).toList());
        verify(repository).findAll("", "RAB", null, true);
    }

    @Test
    void deactivationKeepsOfficeAccessibleByItsCode() {
        var inactive = new PharmacyEntity("RAB-1", "Officine", "Adresse", "RABAT-SALE-KENITRA",
                "RAB", null, null, false, BigDecimal.ZERO, BigDecimal.ZERO);
        when(repository.setActive("RAB-1", false)).thenReturn(Optional.of(inactive));
        when(repository.findByCode("RAB-1")).thenReturn(Optional.of(inactive));
        assertEquals(inactive, service.deactivate("rab-1"));
        assertEquals(inactive, service.find("rab-1"));
    }
}
