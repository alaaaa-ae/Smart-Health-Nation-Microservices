package ma.healthnation.pharmacy.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.validation.Validator;
import ma.healthnation.pharmacy.dto.MedicationRequest;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MedicationImportService {
    private final Validator validator;
    private final MedicationRepository repository;
    private final MedicationService medications;

    public MedicationImportService(Validator validator, MedicationRepository repository, MedicationService medications) {
        this.validator = validator;
        this.repository = repository;
        this.medications = medications;
    }

    public List<Row> preview(List<MedicationRequest> requests) {
        if (requests == null || requests.isEmpty() || requests.size() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "L’import doit contenir entre 1 et 500 lignes.");
        }
        Set<Reference> seen = new HashSet<>();
        List<Row> result = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            var request = requests.get(i);
            List<String> errors = new ArrayList<>();
            if (request == null) {
                errors.add("Ligne vide.");
            } else {
                validator.validate(request).forEach(error ->
                        errors.add(error.getPropertyPath() + " : " + error.getMessage()));
                if (request.system() != null && !request.system().isBlank()
                        && request.code() != null && !request.code().isBlank()) {
                    var reference = new Reference(request.system().strip(), request.code().strip());
                    if (!seen.add(reference)) errors.add("Couple système/code répété dans le fichier.");
                    if (repository.findByReference(reference.system(), reference.code()).isPresent()) {
                        errors.add("Couple système/code déjà présent dans le catalogue.");
                    }
                }
                errors.sort(String::compareTo);
            }
            result.add(new Row(i + 1, errors));
        }
        return result;
    }

    public int commit(List<MedicationRequest> requests) {
        if (preview(requests).stream().anyMatch(row -> !row.errors().isEmpty())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Corrigez les lignes signalées ou relancez la prévisualisation.");
        }
        requests.forEach(medications::create);
        return requests.size();
    }

    private record Reference(String system, String code) {}
    public record Row(int row, List<String> errors) {}
    public record Result(int imported) {}
}
