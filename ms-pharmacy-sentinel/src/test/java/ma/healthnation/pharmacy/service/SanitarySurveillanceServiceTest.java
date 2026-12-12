package ma.healthnation.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ma.healthnation.pharmacy.config.SurveillanceSettings;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository.DailySales;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository.RegionParticipation;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class SanitarySurveillanceServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final LocalDate REFERENCE = LocalDate.parse("2026-12-06");
    private final SanitarySignalRepository repository = mock(SanitarySignalRepository.class);
    private final SanitarySurveillanceService service = new SanitarySurveillanceService(repository,
            SurveillanceSettings.defaults(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void tooShortHistoryGivesNoSignal() {
        assertTrue(AnomalyDetector.spike(List.of(100L, 110L, 0L, 0L, 0L, 0L, 0L, 0L), 900, 4, 1.5, 3).isEmpty());
    }

    @Test
    void flatHistoryGivesNoSignal() {
        assertTrue(AnomalyDetector.spike(List.of(100L, 100L, 100L, 100L, 100L), 900, 4, 1.5, 3).isEmpty());
    }

    @Test
    void spikeIsDetectedWithItsScore() {
        var spike = AnomalyDetector.spike(List.of(800L, 650L, 950L, 800L, 700L, 900L, 800L, 800L), 1400, 4, 1.5, 3);

        assertTrue(spike.isPresent());
        assertEquals(800.0, spike.get().expected());
        assertTrue(spike.get().zScore() >= 3);
    }

    @Test
    void weeklySalesSpikeBecomesASignal() {
        var days = new ArrayList<DailySales>();
        long[] weekly = {1400, 800, 650, 950, 800, 700, 900, 800, 800};
        for (int week = 0; week < weekly.length; week++) {
            days.add(new DailySales("CASABLANCA-SETTAT", "Antibiotiques", REFERENCE.minusDays(7L * week), weekly[week]));
        }
        when(repository.dailySalesByRegionAndClass(REFERENCE.minusDays(62), REFERENCE)).thenReturn(days);

        var signals = service.salesSpikes(REFERENCE, NOW);

        assertEquals(1, signals.size());
        assertEquals("SALES_SPIKE", signals.get(0).type());
        assertEquals("Antibiotiques", signals.get(0).subject());
        assertEquals(REFERENCE.minusDays(6), signals.get(0).periodStart());
    }

    @Test
    void lowParticipationTwoDaysInARowIsReported() {
        when(repository.participationByRegion(REFERENCE)).thenReturn(List.of(
                new RegionParticipation("FES-MEKNES", 4, 1), new RegionParticipation("CASABLANCA-SETTAT", 4, 4)));
        when(repository.participationByRegion(REFERENCE.minusDays(1))).thenReturn(List.of(
                new RegionParticipation("FES-MEKNES", 4, 0), new RegionParticipation("CASABLANCA-SETTAT", 4, 1)));

        var signals = service.missingReports(REFERENCE, NOW);

        assertEquals(1, signals.size());
        assertEquals("FES-MEKNES", signals.get(0).regionCode());
    }

    @Test
    void dismissingNeedsAReason() {
        var error = assertThrows(ResponseStatusException.class, () -> service.dismiss(UUID.randomUUID(), "3", " "));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verify(repository, never()).review(any(), any(), any(), any(), any());
    }
}
