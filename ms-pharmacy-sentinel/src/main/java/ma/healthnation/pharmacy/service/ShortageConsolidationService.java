package ma.healthnation.pharmacy.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import ma.healthnation.pharmacy.dto.ShortageConsolidationResponse;
import ma.healthnation.pharmacy.dto.TerritorialShortageStat;
import ma.healthnation.pharmacy.entity.PharmacyTerritory;
import ma.healthnation.pharmacy.entity.ShortageAvailability;
import ma.healthnation.pharmacy.entity.TerritoryLevel;
import ma.healthnation.pharmacy.entity.PharmacySector;
import ma.healthnation.pharmacy.integration.TerritoryDirectory;
import ma.healthnation.pharmacy.repository.ShortageReportRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShortageConsolidationService {
    private final ShortageReportRepository reports;
    private final TerritoryDirectory territories;

    public ShortageConsolidationService(ShortageReportRepository reports, TerritoryDirectory territories) {
        this.reports = reports;
        this.territories = territories;
    }

    @Transactional(readOnly = true)
    public ShortageConsolidationResponse consolidate(
            Jwt jwt, PharmacySector sector, TerritoryLevel level, String medicationSystem, String medicationCode) {
        requirePharmacyAdmin(jwt);
        if (sector == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le secteur de consolidation est requis.");
        }
        if ((medicationSystem == null) != (medicationCode == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "medicationSystem et medicationCode doivent etre fournis ensemble");
        }

        Map<ConsolidationKey, Counts> grouped = new HashMap<>();
        Set<String> unmappedPharmacies = new HashSet<>();
        var activeReports = reports.findActiveForConsolidation(medicationSystem, medicationCode, sector);
        Set<String> pharmacyCodes = activeReports.stream()
                .map(ShortageReportRepository.ActiveShortage::pharmacyCode)
                .collect(Collectors.toSet());
        Map<String, PharmacyTerritory> territoryByPharmacy = territories.findByPharmacyCodes(pharmacyCodes);

        for (var report : activeReports) {
            var territory = territoryByPharmacy.get(report.pharmacyCode());
            if (territory == null) {
                unmappedPharmacies.add(report.pharmacyCode());
                continue;
            }
            var bucket = selectBucket(territory, level);
            if (bucket.code() == null || bucket.code().isBlank()) {
                unmappedPharmacies.add(report.pharmacyCode());
                continue;
            }
            var key = new ConsolidationKey(bucket, report.medicationSystem(), report.medicationCode());
            grouped.computeIfAbsent(key, ignored -> new Counts()).add(report.availability());
        }

        List<TerritorialShortageStat> results = new ArrayList<>();
        grouped.forEach((key, counts) -> results.add(new TerritorialShortageStat(
                level,
                key.territory().code(),
                key.territory().parentCode(),
                key.territory().name(),
                key.medicationSystem(),
                key.medicationCode(),
                counts.reportingPharmacies,
                counts.lowStockPharmacies,
                counts.outOfStockPharmacies)));
        results.sort(Comparator.comparing(TerritorialShortageStat::territoryCode)
                .thenComparing(TerritorialShortageStat::medicationSystem)
                .thenComparing(TerritorialShortageStat::medicationCode));

        return new ShortageConsolidationResponse(
                Instant.now(), territories.sourceName(), sector, unmappedPharmacies.size(), List.copyOf(results));
    }

    private void requirePharmacyAdmin(Jwt jwt) {
        List<String> roles = jwt == null ? null : jwt.getClaimAsStringList("roles");
        if (roles == null || !roles.contains("ADMIN_PHARMACIE")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Role ADMIN_PHARMACIE requis");
        }
    }

    private TerritoryBucket selectBucket(PharmacyTerritory territory, TerritoryLevel level) {
        return switch (level) {
            case REGION -> new TerritoryBucket(
                    territory.regionCode(), null, displayName(territory.regionCode(), territory.regionName()));
            case PROVINCE -> new TerritoryBucket(
                    territory.provinceCode(), territory.regionCode(),
                    displayName(territory.provinceCode(), territory.provinceName()));
            case COMMUNE -> new TerritoryBucket(
                    territory.communeCode(), territory.provinceCode(),
                    displayName(territory.communeCode(), territory.communeName()));
        };
    }

    private String displayName(String code, String name) {
        return name == null || name.isBlank() ? code : name;
    }

    private record TerritoryBucket(String code, String parentCode, String name) {}

    private record ConsolidationKey(TerritoryBucket territory, String medicationSystem, String medicationCode) {}

    private static final class Counts {
        private int reportingPharmacies;
        private int lowStockPharmacies;
        private int outOfStockPharmacies;

        void add(ShortageAvailability availability) {
            reportingPharmacies++;
            if (availability == ShortageAvailability.LOW_STOCK) {
                lowStockPharmacies++;
            } else if (availability == ShortageAvailability.OUT_OF_STOCK) {
                outOfStockPharmacies++;
            }
        }
    }
}
