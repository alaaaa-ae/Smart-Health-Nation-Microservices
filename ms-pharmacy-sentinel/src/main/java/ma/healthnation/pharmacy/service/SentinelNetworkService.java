package ma.healthnation.pharmacy.service;

import java.time.Instant;
import java.util.List;
import ma.healthnation.pharmacy.repository.PharmacyRepository;
import ma.healthnation.pharmacy.repository.SentinelNetworkRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Which offices belong to the sentinel network (basis of the daily participation rate). */
@Service
public class SentinelNetworkService {
    private final SentinelNetworkRepository network;
    private final PharmacyRepository offices;

    public SentinelNetworkService(SentinelNetworkRepository network, PharmacyRepository offices) {
        this.network = network;
        this.offices = offices;
    }

    @Transactional(readOnly = true)
    public List<SentinelNetworkRepository.Member> members() {
        return network.findActive();
    }

    /** Idempotent: enrolling an office that is already enrolled changes nothing. */
    @Transactional
    public Status enroll(String pharmacyCode, String actorUid) {
        String code = normalize(pharmacyCode);
        var office = offices.findByCode(code)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Officine introuvable."));
        if (!office.active()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Une officine inactive ne peut pas rejoindre le réseau sentinelle.");
        }
        var since = network.activeSince(office.code());
        if (since.isPresent()) return new Status(office.code(), true, since.get());
        Instant now = Instant.now();
        try {
            network.enroll(office.code(), actorUid, now);
        } catch (DuplicateKeyException concurrentEnrolment) {
            return new Status(office.code(), true, network.activeSince(office.code()).orElse(now));
        }
        return new Status(office.code(), true, now);
    }

    @Transactional
    public Status leave(String pharmacyCode, String actorUid) {
        String code = normalize(pharmacyCode);
        offices.findByCode(code)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Officine introuvable."));
        network.end(code, actorUid, Instant.now());
        return new Status(code, false, null);
    }

    @Transactional(readOnly = true)
    public Status status(String pharmacyCode) {
        String code = normalize(pharmacyCode);
        var since = network.activeSince(code);
        return new Status(code, since.isPresent(), since.orElse(null));
    }

    private static String normalize(String code) {
        return code == null ? "" : code.strip().toUpperCase();
    }

    public record Status(String pharmacyCode, boolean sentinel, Instant enrolledAt) {}
}
