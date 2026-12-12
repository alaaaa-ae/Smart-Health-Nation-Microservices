package ma.healthnation.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver.Actor;
import ma.healthnation.pharmacy.dto.SalesBatchResponse;
import ma.healthnation.pharmacy.dto.SalesImportRequest;
import ma.healthnation.pharmacy.dto.SalesImportRequest.Line;
import ma.healthnation.pharmacy.entity.MedicationEntity;
import ma.healthnation.pharmacy.entity.SalesBatchStatus;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import ma.healthnation.pharmacy.repository.SalesRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class SalesImportServiceTest {
    private static final String ATC = "http://www.whocc.no/atc";
    private static final LocalDate YESTERDAY = LocalDate.of(2026, 12, 5);
    private static final Actor ACTOR = new Actor("2", "PHARMACIE_RABAT_014", "INPE000000002");

    private final SalesRepository sales = mock(SalesRepository.class);
    private final MedicationRepository medications = mock(MedicationRepository.class);
    private final SalesImportService service = new SalesImportService(sales, medications,
            Clock.fixed(Instant.parse("2026-12-06T10:00:00Z"), ZoneOffset.UTC));
    private final MedicationEntity paracetamol = medication("N02BE01", true);
    private final MedicationEntity amoxicillin = medication("J01CA04", true);

    @BeforeEach
    void catalogue() {
        when(medications.findByReference(anyString(), anyString())).thenReturn(Optional.empty());
        when(medications.findByReference(ATC, "N02BE01")).thenReturn(Optional.of(paracetamol));
        when(medications.findByReference(ATC, "J01CA04")).thenReturn(Optional.of(amoxicillin));
        when(medications.findByReference(ATC, "OLD")).thenReturn(Optional.of(medication("OLD", false)));
        when(sales.findAccepted(any(), any())).thenReturn(Optional.empty());
        when(sales.insertBatch(any(), anyString())).thenReturn(true);
    }

    @Test
    void acceptsValidFileAndStoresLinesWithTotal() {
        var request = new SalesImportRequest(YESTERDAY, List.of(
                new Line(ATC, "N02BE01", 42L), new Line(" " + ATC + " ", " J01CA04 ", 7L)));

        var result = service.commit(ACTOR, request, "CSV");

        assertEquals(SalesImportService.Outcome.ACCEPTED, result.outcome());
        assertEquals(SalesBatchStatus.ACCEPTED, result.batch().status());
        assertEquals(2, result.batch().recordCount());
        assertEquals(49, result.batch().totalQuantity());
        assertEquals("PHARMACIE_RABAT_014", result.batch().pharmacyCode());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SalesRepository.Line>> lines = ArgumentCaptor.forClass(List.class);
        verify(sales).insertLines(eq(result.batch().id()), lines.capture());
        assertEquals(List.of(new SalesRepository.Line(paracetamol.id(), 42), new SalesRepository.Line(amoxicillin.id(), 7)),
                lines.getValue());
    }

    @Test
    void previewReportsEachErrorOnItsLine() {
        var request = new SalesImportRequest(YESTERDAY, List.of(
                new Line(ATC, "N02BE01", 10L),
                new Line(ATC, "INCONNU", 3L),
                new Line(ATC, "N02BE01", 5L),
                new Line(ATC, "OLD", 0L),
                new Line("", "J01CA04", 20_000L)));

        var preview = service.preview(request);

        assertFalse(preview.valid());
        assertTrue(preview.rows().get(0).errors().isEmpty());
        assertEquals(List.of("Médicament absent du catalogue."), preview.rows().get(1).errors());
        assertEquals(List.of("Médicament déjà présent à la ligne 1."), preview.rows().get(2).errors());
        assertEquals(List.of("Médicament inactif dans le catalogue.", "quantite : doit être supérieure à 0."),
                preview.rows().get(3).errors());
        assertEquals(2, preview.rows().get(4).errors().size());
        verify(sales, never()).insertBatch(any(), anyString());
    }

    @Test
    void rejectsFutureAndTooOldDates() {
        var future = service.preview(new SalesImportRequest(LocalDate.of(2026, 12, 7), List.of(new Line(ATC, "N02BE01", 1L))));
        var old = service.preview(new SalesImportRequest(LocalDate.of(2026, 10, 1), List.of(new Line(ATC, "N02BE01", 1L))));

        assertFalse(future.valid());
        assertEquals(List.of("La date des ventes ne peut pas être dans le futur."), future.dateErrors());
        assertFalse(old.valid());
    }

    @Test
    void invalidFileIsStoredAsRejectedWithoutLines() {
        var request = new SalesImportRequest(YESTERDAY, List.of(new Line(ATC, "INCONNU", 3L)));

        var result = service.commit(ACTOR, request, "CSV");

        assertEquals(SalesImportService.Outcome.REJECTED, result.outcome());
        assertEquals(SalesBatchStatus.REJECTED, result.batch().status());
        assertEquals("1 ligne(s) invalide(s).", result.batch().rejectionReason());
        verify(sales).insertBatch(eq(result.batch()), anyString());
        verify(sales, never()).insertLines(any(), anyList());
    }

    @Test
    void sameFileTwiceReturnsTheAcceptedBatch() {
        var request = new SalesImportRequest(YESTERDAY, List.of(new Line(ATC, "N02BE01", 42L), new Line(ATC, "J01CA04", 7L)));
        var reordered = new SalesImportRequest(YESTERDAY, List.of(new Line(ATC, "J01CA04", 7L), new Line(ATC, "N02BE01", 42L)));
        var existing = new SalesBatchResponse(UUID.randomUUID(), ACTOR.officeCode(), YESTERDAY, "CSV", 2, 49,
                SalesBatchStatus.ACCEPTED, null, "2", Instant.parse("2026-12-06T08:00:00Z"));
        when(sales.findAccepted(ACTOR.officeCode(), YESTERDAY))
                .thenReturn(Optional.of(new SalesRepository.StoredBatch(existing, SalesImportService.checksum(request))));

        var result = service.commit(ACTOR, reordered, "CSV");

        assertEquals(SalesImportService.Outcome.ALREADY_IMPORTED, result.outcome());
        assertEquals(existing, result.batch());
        verify(sales, never()).insertBatch(any(), anyString());
    }

    @Test
    void differentFileForAnAcceptedDayIsAConflict() {
        var existing = new SalesBatchResponse(UUID.randomUUID(), ACTOR.officeCode(), YESTERDAY, "CSV", 1, 5,
                SalesBatchStatus.ACCEPTED, null, "2", Instant.parse("2026-12-06T08:00:00Z"));
        when(sales.findAccepted(ACTOR.officeCode(), YESTERDAY))
                .thenReturn(Optional.of(new SalesRepository.StoredBatch(existing, "autre-somme")));

        var error = assertThrows(ResponseStatusException.class, () -> service.commit(ACTOR,
                new SalesImportRequest(YESTERDAY, List.of(new Line(ATC, "N02BE01", 42L))), "CSV"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        verify(sales, never()).insertBatch(any(), anyString());
    }

    @Test
    void refusesEmptyOrOversizedFiles() {
        assertThrows(ResponseStatusException.class, () -> service.preview(new SalesImportRequest(YESTERDAY, List.of())));
        var tooMany = java.util.stream.IntStream.range(0, 501).mapToObj(i -> new Line(ATC, "C" + i, 1L)).toList();
        assertThrows(ResponseStatusException.class, () -> service.preview(new SalesImportRequest(YESTERDAY, tooMany)));
    }

    private static MedicationEntity medication(String code, boolean active) {
        return new MedicationEntity(UUID.randomUUID(), ATC, code, "DCI " + code, "Marque " + code, "500 mg",
                "comprimé", code, "boîte", "Analgésiques", false, active);
    }
}
