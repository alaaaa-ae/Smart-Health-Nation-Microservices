package ma.healthnation.pharmacy.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver;
import ma.healthnation.pharmacy.dto.ShortageReportRequest;
import ma.healthnation.pharmacy.dto.ShortageReportResponse;
import ma.healthnation.pharmacy.entity.ShortageReportEntity;
import ma.healthnation.pharmacy.entity.ShortageStatus;
import ma.healthnation.pharmacy.entity.ShortageSource;
import ma.healthnation.pharmacy.repository.ShortageReportRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShortageReportService {
    private final ShortageReportRepository reports;
    private final PharmacyActorContextResolver actorResolver;

    public ShortageReportService(ShortageReportRepository reports, PharmacyActorContextResolver actorResolver) {
        this.reports = reports;
        this.actorResolver = actorResolver;
    }

    @Transactional
    public ShortageReportResponse report(Jwt jwt, String office, ShortageReportRequest request) {
        var actor = actorResolver.resolve(jwt, office);
        Instant now = Instant.now();
        var report = new ShortageReportEntity(UUID.randomUUID(), actor.officeCode(), request.medicationSystem(),
                request.medicationCode(), request.availability(), ShortageStatus.REPORTED, ShortageSource.DECLARED,
                actor.uid(), now, null, null);
        try {
            reports.insert(report);
        } catch (DuplicateKeyException duplicateActiveReport) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Un signalement actif existe déjà pour ce médicament dans cette officine");
        }
        reports.appendEvent(report.id(), ShortageStatus.REPORTED.name(), actor.uid(), now);
        return response(report);
    }

    @Transactional(readOnly = true)
    public List<ShortageReportResponse> list(Jwt jwt, String office, ShortageStatus status, int limit) {
        var actor = actorResolver.resolve(jwt, office);
        return reports.findByPharmacy(actor.officeCode(), status, limit).stream().map(this::response).toList();
    }

    @Transactional(readOnly = true)
    public ShortageReportResponse get(Jwt jwt, String office, UUID id) {
        var actor = actorResolver.resolve(jwt, office);
        return reports.findByIdAndPharmacy(id, actor.officeCode()).map(this::response)
                .orElseThrow(() -> notFound());
    }

    @Transactional
    public ShortageReportResponse resolve(Jwt jwt, String office, UUID id) {
        var actor = actorResolver.resolve(jwt, office);
        var existing = reports.findByIdAndPharmacy(id, actor.officeCode()).orElseThrow(() -> notFound());
        if (existing.source() == ShortageSource.AUTOMATIC) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Une rupture automatique se résout lorsque le stock repasse au-dessus du seuil");
        }
        if (existing.status() == ShortageStatus.RESOLVED) {
            return response(existing);
        }

        Instant now = Instant.now();
        if (reports.resolve(id, actor.officeCode(), actor.uid(), now)) {
            reports.appendEvent(id, ShortageStatus.RESOLVED.name(), actor.uid(), now);
        }
        return reports.findByIdAndPharmacy(id, actor.officeCode()).map(this::response)
                .orElseThrow(() -> notFound());
    }

    private ShortageReportResponse response(ShortageReportEntity report) {
        return new ShortageReportResponse(report.id(), report.medicationSystem(), report.medicationCode(),
                report.availability(), report.status(), report.source(), report.reportedAt(), report.resolvedAt());
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Signalement introuvable");
    }
}
