package ma.healthnation.pharmacy.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import ma.healthnation.pharmacy.controller.PharmacyActorContextResolver.Actor;
import ma.healthnation.pharmacy.dto.SalesBatchResponse;
import ma.healthnation.pharmacy.dto.SalesImportRequest;
import ma.healthnation.pharmacy.entity.MedicationEntity;
import ma.healthnation.pharmacy.entity.SalesBatchStatus;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import ma.healthnation.pharmacy.repository.SalesRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Import of the de-identified daily sales of one office (Membre 3, collecte des ventes).
 * Same two-step flow as the medication import: preview (nothing stored), then commit.
 */
@Service
public class SalesImportService {
    static final int MAX_LINES = 500;
    static final long MAX_QUANTITY = 10_000;
    static final int MAX_AGE_DAYS = 30;
    private static final ZoneId SALES_ZONE = ZoneId.of("Africa/Casablanca");

    private final SalesRepository sales;
    private final MedicationRepository medications;
    private final Clock clock;

    @Autowired
    public SalesImportService(SalesRepository sales, MedicationRepository medications) {
        this(sales, medications, Clock.systemUTC());
    }

    SalesImportService(SalesRepository sales, MedicationRepository medications, Clock clock) {
        this.sales = sales;
        this.medications = medications;
        this.clock = clock;
    }

    /** Checks every line without storing anything. */
    @Transactional(readOnly = true)
    public Preview preview(SalesImportRequest request) {
        return check(request);
    }

    /**
     * Stores the batch. Same office, same day and same content as an accepted batch: the existing
     * batch is returned (idempotent). A file with errors is stored as REJECTED, without its lines.
     */
    @Transactional
    public Result commit(Actor actor, SalesImportRequest request, String source) {
        Preview preview = check(request);
        String checksum = checksum(request);
        var accepted = sales.findAccepted(actor.officeCode(), request.salesDate());
        if (accepted.isPresent()) {
            return replay(accepted.get(), checksum, preview);
        }

        Instant now = clock.instant();
        if (!preview.valid()) {
            var rejected = new SalesBatchResponse(UUID.randomUUID(), actor.officeCode(), request.salesDate(), source,
                    request.lines() == null ? 0 : request.lines().size(), 0, SalesBatchStatus.REJECTED,
                    rejectionReason(preview), actor.uid(), now);
            sales.insertBatch(rejected, checksum);
            return new Result(Outcome.REJECTED, rejected, preview.rows());
        }

        long total = preview.lines().stream().mapToLong(SalesRepository.Line::quantity).sum();
        var batch = new SalesBatchResponse(UUID.randomUUID(), actor.officeCode(), request.salesDate(), source,
                preview.lines().size(), total, SalesBatchStatus.ACCEPTED, null, actor.uid(), now);
        if (!sales.insertBatch(batch, checksum)) {
            var winner = sales.findAccepted(actor.officeCode(), request.salesDate()).orElseThrow();
            return replay(winner, checksum, preview);
        }
        sales.insertLines(batch.id(), preview.lines());
        return new Result(Outcome.ACCEPTED, batch, preview.rows());
    }

    private Result replay(SalesRepository.StoredBatch existing, String checksum, Preview preview) {
        if (!existing.checksum().equals(checksum)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Des ventes ont déjà été acceptées pour cette officine à cette date.");
        }
        return new Result(Outcome.ALREADY_IMPORTED, existing.batch(), preview.rows());
    }

    @Transactional(readOnly = true)
    public List<SalesBatchResponse> history(Actor actor, int limit) {
        return sales.findByPharmacy(actor.officeCode(), limit);
    }

    @Transactional(readOnly = true)
    public List<SalesRepository.LineView> lines(Actor actor, UUID batchId) {
        return sales.findLines(batchId, actor.officeCode());
    }

    @Transactional(readOnly = true)
    public List<SalesBatchResponse> batchesOfDay(LocalDate salesDate) {
        return sales.findBySalesDate(salesDate);
    }

    private Preview check(SalesImportRequest request) {
        if (request == null || request.salesDate() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La date des ventes est obligatoire.");
        }
        if (request.lines() == null || request.lines().isEmpty() || request.lines().size() > MAX_LINES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "L’import doit contenir entre 1 et " + MAX_LINES + " lignes.");
        }
        List<String> dateErrors = dateErrors(request.salesDate());
        Map<String, Integer> firstRowByReference = new HashMap<>();
        List<Row> rows = new ArrayList<>();
        List<SalesRepository.Line> lines = new ArrayList<>();

        for (int i = 0; i < request.lines().size(); i++) {
            int rowNumber = i + 1;
            var line = request.lines().get(i);
            List<String> errors = new ArrayList<>();
            MedicationEntity medication = null;
            if (line == null) {
                errors.add("Ligne vide.");
            } else {
                String system = strip(line.system());
                String code = strip(line.code());
                if (system.isEmpty()) errors.add("system : obligatoire.");
                if (code.isEmpty()) errors.add("code : obligatoire.");
                if (line.quantity() == null) {
                    errors.add("quantite : obligatoire.");
                } else if (line.quantity() <= 0) {
                    errors.add("quantite : doit être supérieure à 0.");
                } else if (line.quantity() > MAX_QUANTITY) {
                    errors.add("quantite : dépasse " + MAX_QUANTITY + " boîtes, vérifiez la saisie.");
                }
                if (!system.isEmpty() && !code.isEmpty()) {
                    Integer first = firstRowByReference.putIfAbsent(system + "|" + code, rowNumber);
                    if (first != null) errors.add("Médicament déjà présent à la ligne " + first + ".");
                    medication = medications.findByReference(system, code).orElse(null);
                    if (medication == null) {
                        errors.add("Médicament absent du catalogue.");
                    } else if (!medication.active()) {
                        errors.add("Médicament inactif dans le catalogue.");
                    }
                }
            }
            errors.sort(String::compareTo);
            rows.add(new Row(rowNumber, errors));
            if (errors.isEmpty()) lines.add(new SalesRepository.Line(medication.id(), line.quantity()));
        }
        boolean valid = dateErrors.isEmpty() && rows.stream().allMatch(row -> row.errors().isEmpty());
        return new Preview(valid, dateErrors, rows, valid ? List.copyOf(lines) : List.of());
    }

    private List<String> dateErrors(LocalDate salesDate) {
        LocalDate today = LocalDate.now(clock.withZone(SALES_ZONE));
        if (salesDate.isAfter(today)) return List.of("La date des ventes ne peut pas être dans le futur.");
        if (salesDate.isBefore(today.minusDays(MAX_AGE_DAYS))) {
            return List.of("La date des ventes ne peut pas dépasser " + MAX_AGE_DAYS + " jours.");
        }
        return List.of();
    }

    private static String rejectionReason(Preview preview) {
        long invalidRows = preview.rows().stream().filter(row -> !row.errors().isEmpty()).count();
        String reason = (preview.dateErrors().isEmpty() ? "" : String.join(" ", preview.dateErrors()) + " ")
                + (invalidRows == 0 ? "" : invalidRows + " ligne(s) invalide(s).");
        reason = reason.strip();
        return reason.length() > 500 ? reason.substring(0, 500) : reason;
    }

    /** SHA-256 of the date and the lines sorted by reference, so the line order does not matter. */
    static String checksum(SalesImportRequest request) {
        String canonical = request.salesDate() + "\n" + request.lines().stream()
                .map(line -> line == null ? "" : strip(line.system()) + "|" + strip(line.code()) + "|" + line.quantity())
                .sorted()
                .collect(Collectors.joining("\n"));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String strip(String value) {
        return value == null ? "" : value.strip();
    }

    public enum Outcome { ACCEPTED, ALREADY_IMPORTED, REJECTED }

    public record Row(int row, List<String> errors) {}

    public record Preview(boolean valid, List<String> dateErrors, List<Row> rows, List<SalesRepository.Line> lines) {}

    public record Result(Outcome outcome, SalesBatchResponse batch, List<Row> rows) {}
}
