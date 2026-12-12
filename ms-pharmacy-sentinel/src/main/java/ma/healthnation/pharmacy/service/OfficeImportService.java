package ma.healthnation.pharmacy.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import ma.healthnation.pharmacy.dto.PharmacyDto;
import ma.healthnation.pharmacy.entity.PharmacySector;
import ma.healthnation.pharmacy.repository.PharmacyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OfficeImportService {
    public record Authorization(@NotBlank @Size(max = 100) String number,
                                @NotNull @PastOrPresent LocalDate date,
                                @NotBlank @Size(max = 160) String authority) {}
    public record Row(PharmacyDto office, Authorization authorization) {}
    public record Line(int row, List<String> errors) {}
    public record Result(int imported, List<Line> skipped) {}

    private final PharmacyService offices;
    private final PharmacyRepository repository;
    private final RegistryHistory history;
    private final Validator validator;
    private final JdbcTemplate jdbc;

    public OfficeImportService(PharmacyService offices, PharmacyRepository repository,
                               RegistryHistory history, Validator validator, JdbcTemplate jdbc) {
        this.offices = offices;
        this.repository = repository;
        this.history = history;
        this.validator = validator;
        this.jdbc = jdbc;
    }

    public List<Line> preview(List<Row> rows) {
        if (rows.isEmpty() || rows.size() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Importez entre 1 et 500 officines à la fois.");
        }
        Map<String, Long> counts = rows.stream().filter(row -> row != null && row.office() != null)
                .map(Row::office).map(PharmacyDto::code).filter(code -> code != null && !code.isBlank())
                .collect(Collectors.groupingBy(OfficeImportService::normalize, Collectors.counting()));
        List<Line> lines = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            List<String> errors = new ArrayList<>();
            if (row == null || row.office() == null) {
                errors.add("Fiche officine manquante.");
            } else {
                PharmacyDto office = row.office();
                errors.addAll(violations(office, ""));
                if (office.sector() == PharmacySector.PUBLIC) {
                    errors.add("Utilisez le formulaire de création des pharmacies publiques avec pharmacien associé.");
                }
                if ((office.latitude() == null) != (office.longitude() == null)) {
                    errors.add("Renseignez les deux coordonnées GPS ou laissez les deux vides.");
                }
                if (office.code() != null && !office.code().isBlank()) {
                    String code = normalize(office.code());
                    if (counts.get(code) > 1) errors.add("Code en double dans le fichier.");
                    if (repository.findByCode(code).isPresent()) errors.add("Ce code existe déjà dans le registre.");
                }
                if (office.regionCode() != null && office.provinceCode() != null
                        && !repository.provinceBelongsToRegion(normalize(office.provinceCode()), normalize(office.regionCode()))) {
                    errors.add("La province ne correspond pas à la région.");
                }
                if (row.authorization() == null) errors.add("Autorisation administrative manquante.");
                else errors.addAll(violations(row.authorization(), "autorisation."));
            }
            lines.add(new Line(index + 1, errors));
        }
        return lines;
    }

    public Result save(Jwt jwt, List<Row> rows) {
        int imported = 0;
        List<Line> skipped = new ArrayList<>();
        for (Line line : preview(rows)) {
            if (!line.errors().isEmpty()) {
                skipped.add(line);
                continue;
            }
            Row row = rows.get(line.row() - 1);
            try {
                history.writeAs(jwt, () -> {
                    String code = offices.create(row.office()).code();
                    Authorization auth = row.authorization();
                    jdbc.update("""
                            INSERT INTO pharmacy_office_authorization (pharmacy_code, number, decision_date, authority)
                            VALUES (?, ?, ?, ?)
                            """, code, auth.number().strip(), auth.date(), auth.authority().strip());
                    return code;
                });
                imported++;
            } catch (ResponseStatusException failure) {
                skipped.add(new Line(line.row(), List.of(failure.getReason())));
            }
        }
        return new Result(imported, skipped);
    }

    public Optional<Authorization> authorization(String code) {
        return jdbc.query("""
                SELECT number, decision_date, authority FROM pharmacy_office_authorization WHERE pharmacy_code = ?
                """, (rs, index) -> new Authorization(rs.getString(1), rs.getObject(2, LocalDate.class),
                rs.getString(3)), code).stream().findFirst();
    }

    private List<String> violations(Object value, String prefix) {
        return validator.validate(value).stream()
                .map(issue -> prefix + issue.getPropertyPath() + " : " + issue.getMessage()).sorted().toList();
    }

    private static String normalize(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
