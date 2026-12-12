package ma.healthnation.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ma.healthnation.pharmacy.dto.StatsResponse;
import ma.healthnation.pharmacy.repository.StatsRepository;
import org.junit.jupiter.api.Test;

class PharmacyStatsServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-05T15:00:00Z");
    private final StatsRepository repository = mock(StatsRepository.class);
    private final PharmacyStatsService service =
            new PharmacyStatsService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

    PharmacyStatsServiceTest() {
        when(repository.participation(any())).thenReturn(new StatsRepository.Participation(0, 0));
        when(repository.inventoryAvailability(any())).thenReturn(new long[] {0, 0});
    }

    @Test
    void returnsEveryCatalogueCodeInCatalogueOrder() throws Exception {
        var example = new ObjectMapper().readTree(getClass().getResource("/stats/pharmacy-stats-v2.json"));
        var expectedCodes = new ArrayList<String>();
        var expectedDisplays = new ArrayList<String>();
        example.get("elements").forEach(element -> {
            expectedCodes.add(element.get("code").asText());
            expectedDisplays.add(element.get("affichage").asText());
        });

        StatsResponse response = service.generate();

        assertEquals("pharmacie", response.source());
        assertEquals("2026-12-05T15:00:00Z", response.genere_le());
        assertEquals(expectedCodes, response.elements().stream().map(StatsResponse.Element::code).toList());
        assertEquals(expectedDisplays, response.elements().stream().map(StatsResponse.Element::affichage).toList());
    }

    @Test
    void participationUsesYesterdayAndSurvivesAnEmptyNetwork() {
        when(repository.countSentinels()).thenReturn(0L);

        var data = donnees("taux_participation");

        assertEquals(0L, data.get("valeur"));
        assertEquals("2026-12-04", data.get("date"));
    }

    @Test
    void participationIsRoundedPercentage() {
        when(repository.countSentinels()).thenReturn(380L);
        when(repository.participation(LocalDate.parse("2026-12-04"))).thenReturn(new StatsRepository.Participation(380, 323));

        assertEquals(85L, donnees("taux_participation").get("valeur"));
    }

    @Test
    void regionsWithoutDataAreZeroAndLabelled() {
        when(repository.officesByRegion()).thenReturn(Map.of("CASABLANCA-SETTAT", 4L));

        var data = donnees("pharmacies_par_region");
        @SuppressWarnings("unchecked") var categories = (List<String>) data.get("categories");
        @SuppressWarnings("unchecked") var values = (List<Long>) data.get("valeurs");

        assertEquals(12, categories.size());
        assertEquals(4L, values.get(categories.indexOf("Casablanca-Settat")));
        assertEquals(0L, values.get(categories.indexOf("Rabat-Salé-Kénitra")));
    }

    @Test
    void salesUseTheLastCompleteMonth() {
        when(repository.salesByRegion(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30")))
                .thenReturn(Map.of("FES-MEKNES", 120L));

        var data = donnees("ventes_par_region");

        assertEquals("2026-11", data.get("periode"));
        assertEquals("boites", data.get("unite"));
    }

    @Test
    void smallClassesAreGroupedUnderOthers() {
        var classes = new LinkedHashMap<String, Long>();
        for (int i = 1; i <= 7; i++) classes.put("Classe " + i, 100L - i);

        var data = PharmacyStatsService.topClasses(classes);

        assertEquals(List.of("Classe 1", "Classe 2", "Classe 3", "Classe 4", "Autres"), data.get("categories"));
        assertEquals(95L + 94L + 93L, ((List<?>) data.get("valeurs")).get(4));
    }

    private Map<String, ?> donnees(String code) {
        return service.generate().elements().stream().filter(element -> element.code().equals(code))
                .findFirst().orElseThrow().donnees();
    }
}
