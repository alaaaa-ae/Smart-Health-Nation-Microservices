package ma.healthnation.pharmacy.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ma.healthnation.pharmacy.config.SurveillanceSettings;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository;
import ma.healthnation.pharmacy.repository.SanitarySignalRepository.Signal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Detects sanitary signals from the collected data. A signal is a statistical deviation, not a confirmed
 * epidemic: an administrator reviews it, then dismisses it or escalates it to the alerting module.
 * Nothing is ever published automatically.
 *
 * <p>Rules, all computed on the 7 days ending on the reference day (yesterday):
 * <ul>
 *   <li>SALES_SPIKE: weekly sales of a therapeutic class in a region against the previous weeks (z-score).</li>
 *   <li>SHORTAGE_CLUSTER: at least N offices of a region report an active shortage of the same medication.</li>
 *   <li>MISSING_REPORTS: participation of a region below the threshold two days in a row.</li>
 * </ul>
 */
@Service
public class SanitarySurveillanceService {
    public static final Set<String> STATUSES = Set.of("NEW", "DISMISSED", "ESCALATED");
    static final ZoneId ZONE = ZoneId.of("Africa/Casablanca");
    private static final Logger log = LoggerFactory.getLogger(SanitarySurveillanceService.class);

    private final SanitarySignalRepository signals;
    private final SurveillanceSettings settings;
    private final Clock clock;

    @Autowired
    public SanitarySurveillanceService(SanitarySignalRepository signals, SurveillanceSettings settings) {
        this(signals, settings, Clock.systemUTC());
    }

    SanitarySurveillanceService(SanitarySignalRepository signals, SurveillanceSettings settings, Clock clock) {
        this.signals = signals;
        this.settings = settings;
        this.clock = clock;
    }

    /** Every night at 02:30, after the previous day's collection. */
    @Scheduled(cron = "${pharmacy.surveillance.cron:0 30 2 * * *}", zone = "Africa/Casablanca")
    public void nightlyRun() {
        var result = run();
        log.info("Sanitary surveillance run: {} new signal(s) for {}", result.created(), result.referenceDay());
    }

    @Transactional
    public RunResult run() {
        Instant now = clock.instant();
        LocalDate referenceDay = LocalDate.ofInstant(now, ZONE).minusDays(1);
        LocalDate weekStart = referenceDay.minusDays(6);
        var candidates = new ArrayList<Signal>();
        candidates.addAll(salesSpikes(referenceDay, now));
        candidates.addAll(shortageClusters(referenceDay, weekStart, now));
        candidates.addAll(missingReports(referenceDay, now));
        int created = 0;
        for (Signal candidate : candidates) {
            if (signals.insertIfNew(candidate)) created++;
        }
        return new RunResult(referenceDay, candidates.size(), created);
    }

    List<Signal> salesSpikes(LocalDate referenceDay, Instant now) {
        int weeks = settings.historyWeeks();
        LocalDate from = referenceDay.minusDays(7L * (weeks + 1) - 1);
        // week index 0 = the observed week, 1..weeks = history
        Map<String, long[]> series = new HashMap<>();
        for (var day : signals.dailySalesByRegionAndClass(from, referenceDay)) {
            int week = (int) ((referenceDay.toEpochDay() - day.day().toEpochDay()) / 7);
            series.computeIfAbsent(day.regionCode() + "\u0000" + day.productClass(), key -> new long[weeks + 1])
                    [week] += day.quantity();
        }
        var found = new ArrayList<Signal>();
        series.forEach((key, totals) -> {
            var history = new ArrayList<Long>();
            for (int week = 1; week <= weeks; week++) history.add(totals[week]);
            AnomalyDetector.spike(history, totals[0], settings.minHistoryWeeks(), settings.spikeMinRatio(),
                    settings.spikeZThreshold()).ifPresent(spike -> {
                String[] parts = key.split("\u0000", 2);
                found.add(signal("SALES_SPIKE", parts[0], parts[1], referenceDay.minusDays(6), referenceDay,
                        totals[0], spike.expected(), spike.zScore(), now));
            });
        });
        return found;
    }

    List<Signal> shortageClusters(LocalDate referenceDay, LocalDate weekStart, Instant now) {
        Instant since = weekStart.atStartOfDay(ZONE).toInstant();
        Instant until = referenceDay.plusDays(1).atStartOfDay(ZONE).toInstant();
        return signals.shortageClusters(since, until, settings.shortageClusterMinOffices()).stream()
                .map(cluster -> signal("SHORTAGE_CLUSTER", cluster.regionCode(),
                        cluster.medicationSystem() + "|" + cluster.medicationCode(), weekStart, referenceDay,
                        cluster.offices(), settings.shortageClusterMinOffices(),
                        AnomalyDetector.round((double) cluster.offices() / settings.shortageClusterMinOffices()), now))
                .toList();
    }

    List<Signal> missingReports(LocalDate referenceDay, Instant now) {
        var yesterday = rates(signals.participationByRegion(referenceDay));
        var dayBefore = rates(signals.participationByRegion(referenceDay.minusDays(1)));
        int threshold = settings.participationThresholdPercent();
        var found = new ArrayList<Signal>();
        yesterday.forEach((region, rate) -> {
            Long previous = dayBefore.get(region);
            if (rate < threshold && previous != null && previous < threshold) {
                found.add(signal("MISSING_REPORTS", region, "", referenceDay.minusDays(1), referenceDay,
                        Math.min(rate, previous), threshold,
                        AnomalyDetector.round((threshold - Math.min(rate, previous)) / 100.0), now));
            }
        });
        return found;
    }

    @Transactional(readOnly = true)
    public List<Signal> list(String status, String regionCode, Integer limit) {
        if (status != null && !status.isBlank() && !STATUSES.contains(status.strip().toUpperCase())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Statut de signal inconnu.");
        }
        int size = limit == null ? 100 : Math.max(1, Math.min(limit, 500));
        return signals.find(status, regionCode, size);
    }

    @Transactional(readOnly = true)
    public Signal get(UUID id) {
        return signals.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Signal introuvable."));
    }

    @Transactional
    public Signal dismiss(UUID id, String reviewerUid, String note) {
        if (note == null || note.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le motif du classement est obligatoire.");
        }
        return review(id, "DISMISSED", reviewerUid, note.strip());
    }

    /** Hands the signal to the alerting module, which decides (with human validation) whether to raise an alert. */
    @Transactional
    public Signal escalate(UUID id, String reviewerUid, String note) {
        return review(id, "ESCALATED", reviewerUid, note == null || note.isBlank() ? null : note.strip());
    }

    private Signal review(UUID id, String status, String reviewerUid, String note) {
        if (note != null && note.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le motif ne doit pas dépasser 500 caractères.");
        }
        get(id);
        if (!signals.review(id, status, reviewerUid, note, clock.instant())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce signal a déjà été examiné.");
        }
        return get(id);
    }

    private static Map<String, Long> rates(List<SanitarySignalRepository.RegionParticipation> rows) {
        var rates = new HashMap<String, Long>();
        for (var row : rows) {
            if (row.expected() > 0) rates.put(row.regionCode(), PharmacyStatsService.percent(row.reporting(), row.expected()));
        }
        return rates;
    }

    private static Signal signal(String type, String region, String subject, LocalDate start, LocalDate end,
                                 double observed, double expected, double score, Instant now) {
        return new Signal(UUID.randomUUID(), type, region, subject, start, end,
                BigDecimal.valueOf(observed), BigDecimal.valueOf(AnomalyDetector.round(expected)),
                BigDecimal.valueOf(score), "NEW", now, null, null, null);
    }

    public record RunResult(LocalDate referenceDay, int candidates, int created) {}
}
