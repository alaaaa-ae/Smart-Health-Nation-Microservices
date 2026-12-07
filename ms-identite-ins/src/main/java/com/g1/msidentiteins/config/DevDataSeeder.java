package com.g1.msidentiteins.config;

import com.g1.msidentiteins.dgsn.DgsnCardFiles;
import com.g1.msidentiteins.entity.ConsentRecord;
import com.g1.msidentiteins.entity.ConsentSource;
import com.g1.msidentiteins.entity.DgsnCitizen;
import com.g1.msidentiteins.entity.DgsnVerificationStatus;
import com.g1.msidentiteins.entity.IdentityStatus;
import com.g1.msidentiteins.entity.LocalIdentifier;
import com.g1.msidentiteins.entity.Patient;
import com.g1.msidentiteins.repository.ConsentRecordRepository;
import com.g1.msidentiteins.repository.DgsnCitizenRepository;
import com.g1.msidentiteins.repository.LocalIdentifierRepository;
import com.g1.msidentiteins.repository.PatientRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Seeds golden DGSN citizens, MPI patients, IPPs, and consent records for local dev & tests.
 */
@Component
@Profile("dev")   // never seeds outside local development
@ConditionalOnProperty(name = "app.seed.enabled", havingValue = "true", matchIfMissing = true)
public class DevDataSeeder implements CommandLineRunner {

    private final DgsnCitizenRepository dgsnRepo;
    private final PatientRepository patientRepo;
    private final LocalIdentifierRepository localIdRepo;
    private final ConsentRecordRepository consentRepo;

    public DevDataSeeder(
            DgsnCitizenRepository dgsnRepo,
            PatientRepository patientRepo,
            LocalIdentifierRepository localIdRepo,
            ConsentRecordRepository consentRepo) {
        this.dgsnRepo = dgsnRepo;
        this.patientRepo = patientRepo;
        this.localIdRepo = localIdRepo;
        this.consentRepo = consentRepo;
    }

    @Override
    @Transactional
    public void run(String... args) {
        seedDgsn("AB123456", DgsnVerificationStatus.VALID, "ALAMI", "Youssef", LocalDate.of(1988, 4, 12), "M", "Rabat");
        seedDgsn("CD789012", DgsnVerificationStatus.VALID, "BENALI", "Salma", LocalDate.of(1992, 9, 23), "F", "Fès");
        seedDgsn("EF345678", DgsnVerificationStatus.VALID, "TAZI", "Karim", LocalDate.of(1975, 1, 15), "M", "Tanger");
        seedDgsn("ST999999", DgsnVerificationStatus.STOLEN, "ZIANI", "Omar", LocalDate.of(1985, 6, 30), "M", "Oujda");

        Patient alami = seedPatient(
                "INS-MA-2026-88492014", "AB123456", "ALAMI", "Youssef",
                LocalDate.of(1988, 4, 12), "M", IdentityStatus.QUALIFIEE, "CNSS", true, false);
        seedIpp("CHU_RABAT", "IPP-104", alami);
        seedIpp("CHU_CASA", "IPP-872", alami);
        seedConsent(alami.getIns(), true, true);

        Patient alamiDuplicate = seedPatient(
                "INS-MA-2026-88492099", "AB123456", "ALAMI", "Youssef",
                LocalDate.of(1988, 4, 12), "M", IdentityStatus.PROVISOIRE, "CNSS", true, false);
        seedIpp("CLINIQUE_AGDAL", "IPP-309", alamiDuplicate);

        Patient benali = seedPatient(
                "INS-MA-2026-77120345", "CD789012", "BENALI", "Salma",
                LocalDate.of(1992, 9, 23), "F", IdentityStatus.QUALIFIEE, "CNOPS", true, true);
        seedIpp("CHU_FES", "IPP-512", benali);
        seedConsent(benali.getIns(), true, false);
    }

    private void seedDgsn(
            String cnie, DgsnVerificationStatus status,
            String nom, String prenom, LocalDate dob, String sexe, String lieu) {
        DgsnCitizen citizen = dgsnRepo.findById(cnie).orElseGet(DgsnCitizen::new);
        if (citizen.getCnie() == null) {
            citizen.setCnie(cnie);
            citizen.setStatus(status);
            citizen.setNom(nom);
            citizen.setPrenom(prenom);
            citizen.setDateNaissance(dob);
            citizen.setSexe(sexe);
            citizen.setLieuNaissance(lieu);
        } else if (citizen.getLieuNaissance() == null) {
            citizen.setLieuNaissance(lieu);
        }
        DgsnCardFiles.read(cnie).ifPresent(card -> {
            if (citizen.getPublicKeySpki() == null) {
                citizen.setPublicKeySpki(card.publicKeySpki());
                citizen.setSubDgsn(card.subDgsn());
            }
        });
        dgsnRepo.save(citizen);
    }

    private Patient seedPatient(
            String ins, String cnie, String nom, String prenom,
            LocalDate dob, String sexe, IdentityStatus status,
            String organismeAmo, boolean droitsOuverts, boolean statutAld) {
        return patientRepo.findByIns(ins).orElseGet(() -> {
            Patient p = new Patient();
            p.setIns(ins);
            p.setCnie(cnie);
            p.setNom(nom);
            p.setPrenom(prenom);
            p.setDateNaissance(dob);
            p.setSexe(sexe);
            p.setStatut(status);
            p.setOrganismeAmo(organismeAmo);
            p.setDroitsOuverts(droitsOuverts);
            p.setStatutAld(statutAld);
            return patientRepo.save(p);
        });
    }

    private void seedIpp(String establishmentCode, String ipp, Patient patient) {
        if (localIdRepo.findByEstablishmentCodeAndIpp(establishmentCode, ipp).isPresent()) {
            return;
        }
        LocalIdentifier li = new LocalIdentifier();
        li.setEstablishmentCode(establishmentCode);
        li.setIpp(ipp);
        li.setPatient(patient);
        localIdRepo.save(li);
    }

    private void seedConsent(String ins, boolean careAllowed, boolean aiTrainingAllowed) {
        if (consentRepo.existsById(ins)) {
            return;
        }
        ConsentRecord cr = new ConsentRecord();
        cr.setIns(ins);
        cr.setCareAllowed(careAllowed);
        cr.setAiTrainingAllowed(aiTrainingAllowed);
        cr.setSource(ConsentSource.G1_FALLBACK);
        cr.setUpdatedBy("SEED_SYSTEM");
        cr.setUpdatedAt(Instant.now());
        consentRepo.save(cr);
    }
}
