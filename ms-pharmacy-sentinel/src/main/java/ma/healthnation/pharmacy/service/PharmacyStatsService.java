package ma.healthnation.pharmacy.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ma.healthnation.pharmacy.dto.StatsResponse;
import ma.healthnation.pharmacy.dto.StatsResponse.Element;
import ma.healthnation.pharmacy.repository.StatsRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the 21 indicators of the pharmacy-stats-v2 catalogue, always all of them and in catalogue order.
 *
 * <p>Periods follow Moroccan civil time: "current month" starts on the 1st of the month, the "reference
 * day" is yesterday and the "last complete month" is the previous calendar month.
 * The four alertes_* indicators belong to the alerting module, which has no table yet: they are
 * returned with zero values so the contract stays complete.
 */
@Service
public class PharmacyStatsService {
    static final ZoneId ZONE = ZoneId.of("Africa/Casablanca");
    static final int HISTORY_MONTHS = 6;
    static final Duration INVENTORY_FRESHNESS = Duration.ofDays(7);
    private static final int TOP_CLASSES = 4;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final StatsRepository stats;
    private final Clock clock;

    @Autowired
    public PharmacyStatsService(StatsRepository stats) {
        this(stats, Clock.systemUTC());
    }

    PharmacyStatsService(StatsRepository stats, Clock clock) {
        this.stats = stats;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public StatsResponse generate() {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, ZONE);
        LocalDate referenceDay = today.minusDays(1);
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth lastMonth = currentMonth.minusMonths(1);
        Instant monthStart = currentMonth.atDay(1).atStartOfDay(ZONE).toInstant();
        YearMonth firstHistoryMonth = currentMonth.minusMonths(HISTORY_MONTHS);
        String period = currentMonth.format(MONTH);
        String lastPeriod = lastMonth.format(MONTH);

        var elements = new ArrayList<Element>();
        long sentinels = stats.countSentinels();

        elements.add(kpi("pharmacies_enregistrees", "Pharmacies enregistrées", stats.countOffices(), "nombre"));
        elements.add(kpi("pharmacies_sentinelles", "Officines sentinelles actives", sentinels, "nombre"));
        elements.add(kpi("pharmaciens_actifs", "Pharmaciens actifs", stats.countActivePharmacists(), "nombre"));
        elements.add(bars("pharmacies_par_region", "Pharmacies par région", byRegion(stats.officesByRegion()), null));

        var participation = stats.participation(referenceDay);
        long reporting = participation.reporting();
        elements.add(element("taux_participation", "Taux de participation quotidienne", "kpi", ordered(
                "valeur", percent(reporting, participation.expected()), "unite", "%", "date", referenceDay.toString(),
                "numerateur", reporting, "denominateur", participation.expected())));

        elements.add(kpi("medicaments_references", "Médicaments référencés", stats.countActiveMedications(), "nombre"));
        long[] availability = stats.inventoryAvailability(now.minus(INVENTORY_FRESHNESS));
        elements.add(element("disponibilite_medicaments", "Taux de disponibilité des médicaments", "kpi", ordered(
                "valeur", percent(availability[0], availability[1]), "unite", "%",
                "numerateur", availability[0], "denominateur", availability[1])));

        Map<String, Object> shortages = byRegion(stats.shortagesByRegion(monthStart));
        shortages.put("periode", period);
        elements.add(bars("ruptures_par_region", "Ruptures déclarées par région", shortages, null));

        var shortageRows = stats.activeShortagesByMedication(10).stream().map(row -> List.of(row[0], row[1])).toList();
        elements.add(element("medicaments_en_rupture", "Médicaments en rupture active", "tableau", ordered(
                "colonnes", List.of("Médicament", "Officines concernées"), "lignes", shortageRows)));

        elements.add(curve("evolution_ruptures", "Évolution mensuelle des ruptures",
                months(stats.shortagesByMonth(firstHistoryMonth.atDay(1).atStartOfDay(ZONE).toInstant()),
                        firstHistoryMonth, lastMonth), "nombre"));

        LocalDate lastMonthStart = lastMonth.atDay(1);
        LocalDate lastMonthEnd = lastMonth.atEndOfMonth();
        Map<String, Object> sales = byRegion(stats.salesByRegion(lastMonthStart, lastMonthEnd));
        sales.put("periode", lastPeriod);
        elements.add(bars("ventes_par_region", "Ventes pharmaceutiques par région", sales, "boites"));

        Map<String, Object> classes = topClasses(stats.salesByClass(lastMonthStart, lastMonthEnd));
        classes.put("periode", lastPeriod);
        elements.add(bars("consommation_par_classe", "Consommation par classe thérapeutique", classes, "boites"));

        elements.add(curve("evolution_consommation", "Évolution mensuelle des ventes",
                months(stats.salesByMonth(firstHistoryMonth.atDay(1), lastMonthEnd), firstHistoryMonth, lastMonth),
                "boites"));

        Map<String, Long> batches = stats.batchesByStatus(referenceDay);
        elements.add(element("importations_par_statut", "Importations par statut", "tableau", ordered(
                "colonnes", List.of("Statut", "Nombre"),
                "lignes", List.of(
                        List.of("Réussies", batches.getOrDefault("ACCEPTED", 0L)),
                        List.of("Rejetées", batches.getOrDefault("REJECTED", 0L)),
                        List.of("En attente", batches.getOrDefault("PENDING", 0L))),
                "date", referenceDay.toString())));

        elements.add(element("anomalies_detectees", "Signaux sanitaires détectés", "kpi", ordered(
                "valeur", stats.countSignalsSince(monthStart), "unite", "nombre", "periode", period)));
        Map<String, Object> signals = byRegion(stats.signalsByRegion(monthStart));
        signals.put("periode", period);
        elements.add(bars("anomalies_par_region", "Signaux sanitaires par région", signals, null));

        // Alerting module (member 4): no alert table yet, keep the contract complete with zero values.
        elements.add(kpi("alertes_actives", "Alertes sanitaires actives", 0, "nombre"));
        elements.add(element("alertes_par_statut", "Alertes sanitaires par statut", "tableau", ordered(
                "colonnes", List.of("Statut", "Nombre"),
                "lignes", List.of(List.of("En attente", 0L), List.of("Validées ou publiées actives", 0L),
                        List.of("Rejetées", 0L), List.of("Clôturées ou expirées", 0L)))));
        elements.add(bars("alertes_par_region", "Alertes actives par région", byRegion(Map.of()), null));
        elements.add(bars("alertes_par_gravite", "Alertes actives par gravité", ordered(
                "categories", List.of("Faible", "Moyenne", "Élevée"), "valeurs", List.of(0L, 0L, 0L)), null));

        elements.add(element("signalements_pharmacovigilance", "Signalements de pharmacovigilance", "kpi", ordered(
                "valeur", stats.countPharmacovigilanceSince(monthStart), "unite", "nombre", "periode", period)));

        return new StatsResponse("pharmacie", now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString(),
                List.copyOf(elements));
    }

    static long percent(long numerator, long denominator) {
        return denominator == 0 ? 0 : Math.round(100.0 * numerator / denominator);
    }

    /** All 12 regions (zero when no data), then any unknown region code found in the data. */
    static Map<String, Object> byRegion(Map<String, Long> values) {
        var categories = new ArrayList<String>();
        var counts = new ArrayList<Long>();
        for (String code : RegionLabels.codesWith(values.keySet())) {
            categories.add(RegionLabels.label(code));
            counts.add(values.entrySet().stream().filter(e -> code.equalsIgnoreCase(e.getKey()))
                    .mapToLong(Map.Entry::getValue).sum());
        }
        return ordered("categories", categories, "valeurs", counts);
    }

    /** The biggest classes, the rest grouped under "Autres" (input is sorted by quantity, descending). */
    static Map<String, Object> topClasses(Map<String, Long> values) {
        var categories = new ArrayList<String>();
        var counts = new ArrayList<Long>();
        long others = 0;
        int index = 0;
        boolean grouped = values.size() > TOP_CLASSES + 1;
        for (var entry : values.entrySet()) {
            if (grouped && index++ >= TOP_CLASSES) {
                others += entry.getValue();
            } else {
                categories.add(entry.getKey());
                counts.add(entry.getValue());
            }
        }
        if (grouped) {
            categories.add("Autres");
            counts.add(others);
        }
        return ordered("categories", categories, "valeurs", counts);
    }

    static List<Map<String, Object>> months(Map<String, Long> values, YearMonth first, YearMonth last) {
        var points = new ArrayList<Map<String, Object>>();
        for (YearMonth month = first; !month.isAfter(last); month = month.plusMonths(1)) {
            String key = month.format(MONTH);
            points.add(ordered("date", key, "valeur", values.getOrDefault(key, 0L)));
        }
        return points;
    }

    private static Element kpi(String code, String label, long value, String unit) {
        return element(code, label, "kpi", ordered("valeur", value, "unite", unit));
    }

    private static Element bars(String code, String label, Map<String, Object> data, String unit) {
        if (unit != null) data.put("unite", unit);
        return element(code, label, "barres", data);
    }

    private static Element curve(String code, String label, List<Map<String, Object>> points, String unit) {
        return element(code, label, "courbe", ordered("points", points, "unite", unit));
    }

    private static Element element(String code, String label, String display, Map<String, Object> data) {
        return new Element(code, label, display, data);
    }

    /** Insertion-ordered map so the JSON keeps the contract's key order. */
    private static Map<String, Object> ordered(Object... keyValues) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keyValues.length; i += 2) map.put((String) keyValues[i], keyValues[i + 1]);
        return map;
    }
}
