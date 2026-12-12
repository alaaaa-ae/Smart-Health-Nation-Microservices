package com.g4.msmdpclinique.dev;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.repository.PatientRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Inserts Salma (DPI_Reference.md §5) and the class's test patients when absent; existing documents are left untouched.
 * The reference writes INPEs as {@code INPE-000001}; they are rewritten to G1's live
 * {@code INPE000000001} form (conventions.md §2).
 */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "mdp.seed.enabled", havingValue = "true")
@Order(2)
public class SeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);
    private static final Pattern LEGACY_INPE = Pattern.compile("INPE-(\\d{1,9})");

    private final ObjectMapper json = JsonMapper.builder().addModule(new JavaTimeModule()).build();
    private final PatientRepository patients;
    private final ConsultationRepository consultations;

    public SeedRunner(PatientRepository patients, ConsultationRepository consultations) {
        this.patients = patients;
        this.consultations = consultations;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        seedPatient("seed/salma-patient.json");
        // The class's shared identities (seed/mysql/01-identite-ins-demo.sql).
        seedPatient("seed/class-alami-patient.json");
        seedPatient("seed/class-tazi-patient.json");
        seedPatient("seed/class-mansouri-patient.json");
        Consultation consultation = read("seed/salma-consultation.json", Consultation.class);
        if (!consultations.existsById(consultation.id())) {
            consultations.insert(consultation);
            log.info("Seeded consultation {}", consultation.id());
        }
    }

    private void seedPatient(String resource) throws IOException {
        Patient patient = read(resource, Patient.class);
        if (patients.findByIns(patient.ins()).isEmpty() && !patients.existsById(patient.id())) {
            patients.insert(patient);
            log.info("Seeded patient {}", patient.id());
        }
    }

    private <T> T read(String resource, Class<T> type) throws IOException {
        String raw = new ClassPathResource(resource).getContentAsString(StandardCharsets.UTF_8);
        return json.readValue(normalizeInpe(raw), type);
    }

    static String normalizeInpe(String text) {
        return LEGACY_INPE.matcher(text)
                .replaceAll(match -> String.format("INPE%09d", Long.parseLong(match.group(1))));
    }
}
