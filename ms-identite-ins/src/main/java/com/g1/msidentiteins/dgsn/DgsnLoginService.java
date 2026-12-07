package com.g1.msidentiteins.dgsn;

import com.g1.msidentiteins.entity.DgsnAuthAudit;
import com.g1.msidentiteins.entity.DgsnAuthChallenge;
import com.g1.msidentiteins.entity.DgsnChallengeStatus;
import com.g1.msidentiteins.entity.DgsnCitizen;
import com.g1.msidentiteins.entity.DgsnVerificationStatus;
import com.g1.msidentiteins.entity.Role;
import com.g1.msidentiteins.entity.StatutCompte;
import com.g1.msidentiteins.entity.User;
import com.g1.msidentiteins.otp.OtpService;
import com.g1.msidentiteins.repository.DgsnAuthAuditRepository;
import com.g1.msidentiteins.repository.DgsnAuthChallengeRepository;
import com.g1.msidentiteins.repository.DgsnCitizenRepository;
import com.g1.msidentiteins.repository.UserRepository;
import com.g1.msidentiteins.security.LoginAssurance;
import com.g1.msidentiteins.service.compte.CompteSupport;
import com.g1.msidentiteins.web.BadRequestException;
import com.g1.msidentiteins.web.ConflictException;
import com.g1.msidentiteins.web.NotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Simulated DGSN identity provider. The browser signs a one-time payload with the card's private key
 * (unlocked by the PIN locally). This service checks the signature, the revocation status and that a
 * platform account already exists, then waits for the citizen's consent before opening a session.
 */
@Service
public class DgsnLoginService {

    /** Session attribute holding the challenge id between the signature and the consent. */
    public static final String SESSION_CHALLENGE = "g1.dgsn.challenge";

    /** Session attribute holding the CNIE whose authentication journal the browser may read. */
    public static final String SESSION_CNIE = "g1.dgsn.journal-cnie";

    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(2);
    private static final int MAX_SIGNATURE_CHARS = 200;

    private final DgsnCitizenRepository citizens;
    private final DgsnAuthChallengeRepository challenges;
    private final DgsnAuthAuditRepository audits;
    private final UserRepository users;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public DgsnLoginService(DgsnCitizenRepository citizens, DgsnAuthChallengeRepository challenges,
                            DgsnAuthAuditRepository audits, UserRepository users) {
        this(citizens, challenges, audits, users, Clock.systemUTC());
    }

    DgsnLoginService(DgsnCitizenRepository citizens, DgsnAuthChallengeRepository challenges,
                     DgsnAuthAuditRepository audits, UserRepository users, Clock clock) {
        this.citizens = citizens;
        this.challenges = challenges;
        this.audits = audits;
        this.users = users;
        this.clock = clock;
    }

    /** A fresh nonce for a known enrolled card. Revocation is checked after the signature. */
    @Transactional
    public Challenge start(String rawCnie) {
        if (!OtpService.isValidCin(rawCnie)) {
            throw new BadRequestException("CNIE_INVALIDE", "Numéro de CNIE invalide.");
        }
        String cnie = CompteSupport.normaliseCin(rawCnie);
        DgsnCitizen citizen = citizens.findById(cnie)
                .orElseThrow(() -> new NotFoundException("CNIE_INCONNUE", "Cette CNIE n'est pas reconnue."));
        if (citizen.getPublicKeySpki() == null || citizen.getPublicKeySpki().isBlank()) {
            throw new ConflictException("CARTE_NON_ACTIVEE", "Cette carte n'est pas activée.");
        }
        Instant now = clock.instant();
        String id = UUID.randomUUID().toString();
        String nonce = HexFormat.of().formatHex(randomBytes(32));
        DgsnAuthChallenge challenge = new DgsnAuthChallenge();
        challenge.setId(id);
        challenge.setCnie(cnie);
        challenge.setNonce(nonce);
        challenge.setPayload(VirtualCard.payload(id, nonce, cnie));
        challenge.setStatus(DgsnChallengeStatus.OPEN);
        challenge.setExpiresAt(now.plus(CHALLENGE_TTL));
        challenge.setCreatedAt(now);
        challenges.save(challenge);
        return new Challenge(id, nonce, challenge.getPayload());
    }

    /**
     * Checks the signature. On success the challenge waits for consent and the caller must keep
     * {@code challengeId} in the session. The PIN is not an argument: a wrong PIN cannot produce a
     * valid signature.
     */
    @Transactional
    public String submitSignature(String challengeId, String signatureBase64) {
        DgsnAuthChallenge challenge = challenges.findForUpdate(challengeId).orElse(null);
        if (challenge == null) {
            return DgsnLoginCodes.DEFI_INCONNU;
        }
        if (challenge.getStatus() != DgsnChallengeStatus.OPEN) {
            return DgsnLoginCodes.DEFI_DEJA_UTILISE;
        }
        if (!challenge.getExpiresAt().isAfter(clock.instant())) {
            return fail(challenge, DgsnLoginCodes.DEFI_EXPIRE);
        }
        byte[] signature = decodeSignature(signatureBase64);
        DgsnCitizen citizen = citizens.findById(challenge.getCnie()).orElse(null);
        boolean valid = citizen != null && signature != null
                && VirtualCard.verify(citizen.getPublicKeySpki(),
                challenge.getPayload().getBytes(java.nio.charset.StandardCharsets.UTF_8), signature);
        if (!valid) {
            return fail(challenge, DgsnLoginCodes.SIGNATURE_INVALIDE);
        }
        if (citizen.getStatus() != DgsnVerificationStatus.VALID) {
            return fail(challenge, DgsnLoginCodes.CARTE_REVOQUEE);
        }
        Optional<User> account = users.findByCin(challenge.getCnie());
        if (account.isEmpty() || account.get().hasRole(Role.SUPER_ADMIN) || account.get().getRoles().isEmpty()) {
            return fail(challenge, DgsnLoginCodes.AUCUN_COMPTE);
        }
        if (account.get().getStatutCompte() != StatutCompte.ACTIF) {
            return fail(challenge, DgsnLoginCodes.COMPTE_DESACTIVE);
        }
        challenge.setStatus(DgsnChallengeStatus.AWAITING_CONSENT);
        return null;
    }

    @Transactional(readOnly = true)
    public Optional<ConsentView> consentView(String challengeId) {
        if (challengeId == null) {
            return Optional.empty();
        }
        return challenges.findById(challengeId)
                .filter(challenge -> challenge.getStatus() == DgsnChallengeStatus.AWAITING_CONSENT)
                .filter(challenge -> challenge.getExpiresAt().isAfter(clock.instant()))
                .flatMap(challenge -> citizens.findById(challenge.getCnie())
                        .map(citizen -> new ConsentView(challenge.getId(), citizen.getCnie(), citizen.getNom(),
                                citizen.getPrenom(), citizen.getDateNaissance(), citizen.getLieuNaissance())));
    }

    /** Opens the account session. Empty when the consent is no longer acceptable; the code says why. */
    @Transactional
    public ConsentResult accept(String challengeId) {
        DgsnAuthChallenge challenge = challenges.findForUpdate(challengeId).orElse(null);
        if (challenge == null) {
            return ConsentResult.rejected(DgsnLoginCodes.DEFI_INCONNU);
        }
        if (challenge.getStatus() != DgsnChallengeStatus.AWAITING_CONSENT) {
            return ConsentResult.rejected(DgsnLoginCodes.DEFI_DEJA_UTILISE);
        }
        if (!challenge.getExpiresAt().isAfter(clock.instant())) {
            fail(challenge, DgsnLoginCodes.DEFI_EXPIRE);
            return ConsentResult.rejected(DgsnLoginCodes.DEFI_EXPIRE);
        }
        User account = users.findByCin(challenge.getCnie()).orElse(null);
        if (account == null || account.hasRole(Role.SUPER_ADMIN) || account.getRoles().isEmpty()) {
            fail(challenge, DgsnLoginCodes.AUCUN_COMPTE);
            return ConsentResult.rejected(DgsnLoginCodes.AUCUN_COMPTE);
        }
        if (account.getStatutCompte() != StatutCompte.ACTIF) {
            fail(challenge, DgsnLoginCodes.COMPTE_DESACTIVE);
            return ConsentResult.rejected(DgsnLoginCodes.COMPTE_DESACTIVE);
        }
        DgsnCitizen citizen = citizens.findById(challenge.getCnie()).orElse(null);
        if (citizen == null || citizen.getStatus() != DgsnVerificationStatus.VALID) {
            fail(challenge, DgsnLoginCodes.CARTE_REVOQUEE);
            return ConsentResult.rejected(DgsnLoginCodes.CARTE_REVOQUEE);
        }
        challenge.setStatus(DgsnChallengeStatus.CONSUMED);
        audit(challenge.getCnie(), DgsnLoginCodes.SUCCESS, LoginAssurance.CARD_ACR);
        return ConsentResult.granted(account, citizen.getSubDgsn());
    }

    @Transactional
    public void refuse(String challengeId) {
        DgsnAuthChallenge challenge = challenges.findForUpdate(challengeId).orElse(null);
        if (challenge == null || challenge.getStatus() != DgsnChallengeStatus.AWAITING_CONSENT) {
            return;
        }
        fail(challenge, DgsnLoginCodes.CONSENTEMENT_REFUSE);
    }

    private String fail(DgsnAuthChallenge challenge, String code) {
        challenge.setStatus(DgsnChallengeStatus.FAILED);
        audit(challenge.getCnie(), code, null);
        return code;
    }

    /** Rows of one CNIE, newest first. Empty when the CNIE is missing. */
    @Transactional(readOnly = true)
    public java.util.List<com.g1.msidentiteins.entity.DgsnAuthAudit> history(String cnie) {
        if (cnie == null || cnie.isBlank()) {
            return java.util.List.of();
        }
        return audits.findTop20ByCnieOrderByCreatedAtDesc(cnie);
    }

    /** One line of the e-mail one-time-password login, so the journal can show both methods. */
    @Transactional
    public void auditOtp(String cnie, boolean success) {
        if (cnie == null || cnie.isBlank()) {
            return;
        }
        audit(CompteSupport.normaliseCin(cnie),
                success ? DgsnLoginCodes.OTP_SUCCESS : DgsnLoginCodes.OTP_ECHEC,
                success ? LoginAssurance.OTP_ACR : null);
    }

    private void audit(String cnie, String result, String acr) {
        DgsnAuthAudit row = new DgsnAuthAudit();
        row.setCnie(cnie);
        row.setResult(result);
        row.setAcr(acr);
        row.setCreatedAt(clock.instant());
        audits.save(row);
    }

    private byte[] decodeSignature(String signatureBase64) {
        if (signatureBase64 == null || signatureBase64.isBlank() || signatureBase64.length() > MAX_SIGNATURE_CHARS) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(signatureBase64.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        random.nextBytes(bytes);
        return bytes;
    }

    public record Challenge(String challengeId, String nonce, String payload) {
    }

    public record ConsentView(String challengeId, String cnie, String nom, String prenom,
                              LocalDate dateNaissance, String lieuNaissance) {
    }

    public record ConsentResult(User account, String subDgsn, String errorCode) {
        static ConsentResult granted(User account, String subDgsn) {
            return new ConsentResult(account, subDgsn, null);
        }

        static ConsentResult rejected(String errorCode) {
            return new ConsentResult(null, null, errorCode);
        }

        public boolean granted() {
            return account != null;
        }
    }
}
