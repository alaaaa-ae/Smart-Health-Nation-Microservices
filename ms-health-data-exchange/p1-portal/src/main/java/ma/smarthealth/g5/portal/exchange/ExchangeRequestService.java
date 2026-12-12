package ma.smarthealth.g5.portal.exchange;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.HexFormat;
import java.util.UUID;
import ma.smarthealth.g5.portal.client.G4DpiFhirClient;
import ma.smarthealth.g5.portal.patient.EncounterDetail;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ExchangeRequestService {
    private static final Set<ExchangeRequestStatus> AUTHORIZED_STATUSES =
            Set.of(ExchangeRequestStatus.AUTHORIZED, ExchangeRequestStatus.COMPLETED);
    private static final List<ExchangeRequestStatus> EXPIRABLE_STATUSES =
            List.of(ExchangeRequestStatus.PENDING, ExchangeRequestStatus.AWAITING_AUTHORIZATION);
    private static final List<ExchangeRequestStatus> ACTIVE_STATUSES =
            List.of(ExchangeRequestStatus.PENDING, ExchangeRequestStatus.AWAITING_AUTHORIZATION,
                    ExchangeRequestStatus.AUTHORIZED);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ExchangeRequestRepository repository;
    private final ExchangeRequestEventRepository eventRepository;
    private final G4DpiFhirClient g4Client;
    private final AuthorizationProviderClient authorizationProvider;
    private final G4ExchangeDocumentClient documentClient;
    private final PatientContactProvider patientContactProvider;
    private final ConsentMailer consentMailer;
    private final List<String> hospitalIds;
    private final List<String> documentCategories;
    private final Duration pendingExpiry;
    private final Duration consentLinkLifetime;
    private final Duration normalAuthorizationLifetime;
    private final Duration emergencyAuthorizationLifetime;
    private final boolean consentEnabled;
    private final boolean emergencyEnabled;

    public ExchangeRequestService(
            ExchangeRequestRepository repository,
            ExchangeRequestEventRepository eventRepository,
            G4DpiFhirClient g4Client,
            AuthorizationProviderClient authorizationProvider,
            G4ExchangeDocumentClient documentClient,
            PatientContactProvider patientContactProvider,
            ConsentMailer consentMailer,
            @Value("${app.exchange.hospital-ids}") String hospitalIds,
            @Value("${app.exchange.document-categories}") String documentCategories,
            @Value("${app.auth.mode}") String authMode,
            @Value("${app.g4.mode}") String g4Mode,
            @Value("${app.exchange.expiry-hours:72}") long expiryHours,
            @Value("${app.exchange.consent.enabled:true}") boolean consentEnabled,
            @Value("${app.exchange.consent.link-hours:24}") long consentLinkHours,
            @Value("${app.exchange.authorization.hours:1}") long authorizationHours,
            @Value("${app.exchange.emergency.enabled:false}") boolean emergencyEnabled,
            @Value("${app.exchange.emergency.authorization-minutes:30}") long emergencyAuthorizationMinutes) {
        this.repository = repository;
        this.eventRepository = eventRepository;
        this.g4Client = g4Client;
        this.authorizationProvider = authorizationProvider;
        this.documentClient = documentClient;
        this.patientContactProvider = patientContactProvider;
        this.consentMailer = consentMailer;
        List<String> configuredHospitalIds = parseOptions(hospitalIds);
        List<String> configuredDocumentCategories = parseOptions(documentCategories);
        this.hospitalIds = "mock".equalsIgnoreCase(authMode) && configuredHospitalIds.isEmpty()
                ? List.of("HOSPITAL-RABAT", "HOSPITAL-CASA") : configuredHospitalIds;
        this.documentCategories = "mock".equalsIgnoreCase(authMode) && configuredDocumentCategories.isEmpty()
                ? List.of("COMPTE_RENDU", "RESULTAT_BIOLOGIE", "IMAGERIE")
                : "fhir".equalsIgnoreCase(g4Mode) && configuredDocumentCategories.isEmpty()
                        ? List.of("lab_report", "imaging", "ordonnance_pdf", "compte_rendu_pdf", "other")
                        : configuredDocumentCategories;
        if (expiryHours < 1 || expiryHours > 87600) {
            throw new IllegalArgumentException("Exchange authorization expiry must be between 1 and 87600 hours");
        }
        this.pendingExpiry = Duration.ofHours(expiryHours);
        if (consentLinkHours < 1 || consentLinkHours > 168 || authorizationHours < 1 || authorizationHours > 24
                || emergencyAuthorizationMinutes < 1 || emergencyAuthorizationMinutes > 60) {
            throw new IllegalArgumentException("Invalid consent or authorization lifetime");
        }
        this.consentLinkLifetime = Duration.ofHours(consentLinkHours);
        this.normalAuthorizationLifetime = Duration.ofHours(authorizationHours);
        this.emergencyAuthorizationLifetime = Duration.ofMinutes(emergencyAuthorizationMinutes);
        this.consentEnabled = consentEnabled;
        this.emergencyEnabled = emergencyEnabled;
        if ("oidc".equalsIgnoreCase(authMode) && !consentEnabled) {
            throw new IllegalStateException("Patient consent must remain enabled in G1 OIDC mode");
        }
    }

    public ExchangeOptions getOptions(UserContext user) {
        requireDoctor(user);
        return new ExchangeOptions(
                hospitalIds.stream().filter(id -> !id.equals(user.activeHospitalId())).toList(),
                documentCategories, consentEnabled,
                emergencyEnabled && documentClient.supportsEmergencyAuthorization());
    }

    @Transactional
    public ExchangeRequestResponse create(CreateExchangeRequestRequest body, UserContext user) {
        requireDoctor(user);
        requireSourceHospital(body.sourceHospitalId(), user.activeHospitalId());
        requireDocumentCategory(body.documentCategory());

        PatientIdentity patient = g4Client.getPatientByIns(body.patientIns(), user)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found in G4"));
        if (!patient.patientReference().equals(body.patientReference())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Patient reference does not match the INS resolved by G4");
        }
        if (body.encounterId() != null) {
            Optional<EncounterDetail> encounter = g4Client.getEncounter(
                    body.encounterId(), body.patientIns(), patient.patientReference(), user);
            if (encounter.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Encounter not found for this patient");
            }
        }
        // A request whose authorization window has passed is finished: it must not block a new request.
        expireLapsedAuthorizations();
        if (repository.existsByPatientInsAndEncounterIdAndRequestingDoctorInpeAndTargetHospitalIdAndSourceHospitalIdAndStatusIn(
                body.patientIns(), body.encounterId(), user.professionalId(), user.activeHospitalId(),
                body.sourceHospitalId(), ACTIVE_STATUSES)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An active request already exists for this patient, source and encounter");
        }

        ExchangeRequest request = repository.save(new ExchangeRequest(
                body.patientIns(), body.encounterId(), user.professionalId(), body.sourceHospitalId(),
                user.activeHospitalId(), body.reason().trim(), body.documentCategory(), ExchangeRequestMode.NORMAL));
        addEvent(request, "REQUEST_CREATED", user.userId(), "Demande de partage créée");
        if (consentEnabled) {
            sendConsentInvitation(request, patient, user);
            return ExchangeRequestResponse.from(
                    request, patient.patientReference(), user.userId(), body.documentCategory());
        }
        AuthorizationProviderClient.AuthorizationDecision decision = authorizationProvider.evaluate(request);
        if (!ACTIVE_STATUSES.contains(decision.status())
                && decision.status() != ExchangeRequestStatus.REJECTED
                && decision.status() != ExchangeRequestStatus.EXPIRED
                && decision.status() != ExchangeRequestStatus.FAILED) {
            throw new IllegalStateException("Authorization provider returned an unsupported status");
        }
        transition(request, decision.status(), "AUTHORIZATION_" + decision.status().name(),
                authorizationEventDetail(decision.status()), user.userId());
        if (AUTHORIZED_STATUSES.contains(request.status())) {
            request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC)
                    .plus(normalAuthorizationLifetime));
            repository.save(request);
        }
        return ExchangeRequestResponse.from(
                request, patient.patientReference(), user.userId(), body.documentCategory());
    }

    @Transactional
    public ExchangeRequestResponse createEmergency(CreateExchangeRequestRequest body, UserContext user) {
        requireDoctor(user);
        requireSourceHospital(body.sourceHospitalId(), user.activeHospitalId());
        requireDocumentCategory(body.documentCategory());
        PatientIdentity patient = g4Client.getPatientByIns(body.patientIns(), user)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found in G4"));
        if (!patient.patientReference().equals(body.patientReference())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Patient reference does not match the INS resolved by G4");
        }
        ExchangeRequest request = repository.save(new ExchangeRequest(
                body.patientIns(), body.encounterId(), user.professionalId(), body.sourceHospitalId(),
                user.activeHospitalId(), body.reason().trim(), body.documentCategory(), ExchangeRequestMode.EMERGENCY));
        addEvent(request, "EMERGENCY_REQUESTED", user.userId(), "Accès d'urgence demandé");

        if (!emergencyEnabled || !documentClient.supportsEmergencyAuthorization()) {
            request.setStatus(ExchangeRequestStatus.REJECTED);
            repository.save(request);
            addEvent(request, "EMERGENCY_ACCESS_DENIED", user.userId(),
                    "Contrat d'accès d'urgence G4 non activé ou non implémenté");
            return ExchangeRequestResponse.from(
                    request, patient.patientReference(), user.userId(), body.documentCategory());
        }
        if (user.accessToken() == null || user.accessToken().isBlank()) {
            request.setStatus(ExchangeRequestStatus.REJECTED);
            repository.save(request);
            addEvent(request, "EMERGENCY_ACCESS_DENIED", user.userId(),
                    "Jeton utilisateur G1 requis pour l'accès G4");
            return ExchangeRequestResponse.from(
                    request, patient.patientReference(), user.userId(), body.documentCategory());
        }
        if (body.encounterId() == null || body.encounterId().isBlank()) {
            request.setStatus(ExchangeRequestStatus.REJECTED);
            repository.save(request);
            addEvent(request, "EMERGENCY_ACCESS_DENIED", user.userId(),
                    "Contexte de prise en charge actif requis");
            return ExchangeRequestResponse.from(
                    request, patient.patientReference(), user.userId(), body.documentCategory());
        }
        EncounterDetail encounter = g4Client.getEncounter(
                        body.encounterId(), body.patientIns(), patient.patientReference(), user)
                .orElse(null);
        if (encounter == null || !"in-progress".equalsIgnoreCase(encounter.encounter().status())) {
            request.setStatus(ExchangeRequestStatus.REJECTED);
            repository.save(request);
            addEvent(request, "EMERGENCY_ACCESS_DENIED", user.userId(),
                    "Une rencontre active vérifiée par G4 est obligatoire");
            return ExchangeRequestResponse.from(
                    request, patient.patientReference(), user.userId(), body.documentCategory());
        }
        request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC)
                .plus(emergencyAuthorizationLifetime));
        request.setStatus(ExchangeRequestStatus.AUTHORIZED);
        repository.save(request);
        addEvent(request, "EMERGENCY_ACCESS_GRANTED", user.userId(),
                "Autorisation d'urgence temporaire; chaque lecture reste soumise à G4");
        return ExchangeRequestResponse.from(
                request, patient.patientReference(), user.userId(), body.documentCategory());
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public ConsentDetails consentDetails(String rawToken) {
        ExchangeRequest request = repository.findByConsentTokenHash(hashToken(rawToken))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation invalide ou expirée"));
        if (request.status() != ExchangeRequestStatus.PENDING || request.consentExpiresAt() == null) {
            throw new ResponseStatusException(HttpStatus.GONE, "Cette invitation n'est plus disponible");
        }
        if (!request.consentExpiresAt().isAfter(Instant.now())) {
            expireConsent(request, "Lien de consentement expiré");
            throw new ResponseStatusException(HttpStatus.GONE, "Cette invitation a expiré");
        }
        addEvent(request, "CONSENT_INVITATION_VIEWED", "patient-link",
                "Page de décision consultée; aucun consentement n'a été accordé");
        return new ConsentDetails(request.id(), request.requestingDoctorInpe(),
                request.targetHospitalId(), request.sourceHospitalId(), request.documentCategory(),
                request.reason(), request.consentExpiresAt());
    }

    @Transactional
    public ExchangeRequestStatus decideConsent(String rawToken, boolean accepted) {
        String tokenHash = hashToken(rawToken);
        ExchangeRequest request = repository.findByConsentTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation invalide ou déjà utilisée"));
        if (request.requestMode() != ExchangeRequestMode.NORMAL
                || request.status() != ExchangeRequestStatus.PENDING
                || request.consentExpiresAt() == null) {
            throw new ResponseStatusException(HttpStatus.GONE, "Cette invitation n'est plus disponible");
        }
        if (!request.consentExpiresAt().isAfter(Instant.now())) {
            expireConsent(request, "Lien de consentement expiré");
            return ExchangeRequestStatus.EXPIRED;
        }
        request.setConsentDecidedAt(LocalDateTime.now(ZoneOffset.UTC));
        request.setConsentTokenHash(null);
        if (accepted) {
            request.setStatus(ExchangeRequestStatus.AUTHORIZED);
            request.setAuthorizationExpiresAt(LocalDateTime.now(ZoneOffset.UTC)
                    .plus(normalAuthorizationLifetime));
            repository.save(request);
            addEvent(request, "PATIENT_CONSENT_ACCEPTED", "patient-link",
                    "Accord explicite limité à la catégorie demandée");
            addEvent(request, "AUTHORIZATION_GRANTED", "system",
                    "Autorisation temporaire accordée après consentement");
            return ExchangeRequestStatus.AUTHORIZED;
        }
        request.setStatus(ExchangeRequestStatus.REJECTED);
        repository.save(request);
        addEvent(request, "PATIENT_CONSENT_REFUSED", "patient-link", "Refus explicite du patient");
        return ExchangeRequestStatus.REJECTED;
    }

    @Transactional
    public ExchangeRequestResponse retryConsentEmail(Long requestId, UserContext user) {
        ExchangeRequest request = load(requestId, user);
        if (request.requestMode() != ExchangeRequestMode.NORMAL
                || request.status() != ExchangeRequestStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Seule une demande normale en attente peut être renvoyée");
        }
        if ("SENT".equals(request.emailDeliveryStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "L'invitation a déjà été envoyée");
        }
        PatientIdentity patient = g4Client.getPatientByIns(request.patientIns(), user)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found in G4"));
        sendConsentInvitation(request, patient, user);
        return ExchangeRequestResponse.from(request, patient.patientReference(), user.userId(), request.documentCategory());
    }

    public List<ExchangeRequestResponse> list(
            ExchangeRequestStatus status,
            String patientIns,
            String sourceHospitalId,
            Instant createdFrom,
            Instant createdTo,
            UserContext user) {
        requireDoctor(user);
        expirePendingRequests();
        if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "createdFrom must be earlier than or equal to createdTo");
        }
        return repository.findVisible(user.professionalId(), user.activeHospitalId(), status, patientIns,
                        sourceHospitalId, toUtcDateTime(createdFrom), toUtcDateTime(createdTo))
                .stream().map(ExchangeRequestResponse::from).toList();
    }

    public ExchangeRequestResponse get(Long requestId, UserContext user) {
        return ExchangeRequestResponse.from(load(requestId, user));
    }

    public List<ExchangeRequestEventResponse> getEvents(Long requestId, UserContext user) {
        ExchangeRequest request = load(requestId, user);
        return eventRepository.findByRequestIdOrderByCreatedAtAscIdAsc(request.id())
                .stream().map(ExchangeRequestEventResponse::from).toList();
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public List<ExchangeDocumentResponse> getDocuments(
            Long requestId, String documentCategory, UserContext user) {
        ExchangeRequest request = load(requestId, user);
        try {
            requireDocumentCategory(documentCategory);
            requireDocumentListingAllowed(request, documentCategory);
            List<SharedDocument> documents = documentClient.findDocument(request, documentCategory, user);
            if (documents.isEmpty()) {
                addEvent(request, "DOCUMENT_CATALOGUE_EMPTY", user.userId(),
                        "Aucun document disponible dans le périmètre autorisé");
                return List.of();
            }
            SharedDocument document = documents.stream()
                    .filter(item -> matchesRequest(item, request, documentCategory))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            "G4 document does not match the approved exchange request"));
            persistDocumentReference(request, document, user);
            addEvent(request, "DOCUMENT_CATALOGUE_ACCESSED", user.userId(),
                    "Catalogue G4 consulté pour la catégorie autorisée");
            return List.of(toDocumentResponse(requestId, document));
        } catch (ResponseStatusException exception) {
            addEvent(request, "DOCUMENT_CATALOGUE_DENIED", user.userId(),
                    "Consultation du catalogue refusée (" + exception.getStatusCode().value() + ")");
            throw exception;
        }
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public SharedDocumentContent openDocument(
            Long requestId, String documentId, String documentCategory, UserContext user) {
        ExchangeRequest request = load(requestId, user);
        try {
            requireDocumentCategory(documentCategory);
            requireDocumentReadAllowed(request, documentCategory);
            SharedDocument document = documentClient.findDocument(request, documentCategory, user).stream()
                    .filter(item -> item.documentReference() != null)
                    .filter(item -> publicDocumentId(item.documentReference()).equals(documentId))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found"));
            if (!matchesRequest(document, request, documentCategory)) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "G4 document does not match the approved exchange request");
            }
            SharedDocumentContent content = documentClient.readDocument(request,
                    document.storageKey() == null ? document.documentReference() : document.storageKey(), user);
            persistDocumentReference(request, document, user);
            addEvent(request, "DOCUMENT_READ", user.userId(),
                    request.requestMode() == ExchangeRequestMode.EMERGENCY
                            ? "Document lu via G4 sous autorisation d'urgence active"
                            : "Document lu via G4 sous autorisation temporaire");
            if (request.status() == ExchangeRequestStatus.AUTHORIZED) {
                transition(request, ExchangeRequestStatus.COMPLETED, "DOCUMENT_ACCESSED",
                        "Document consulté par le médecin demandeur", user.userId());
            }
            return content;
        } catch (ResponseStatusException exception) {
            addEvent(request, exception.getStatusCode() == HttpStatus.FORBIDDEN
                            ? "G4_ACCESS_REJECTED" : "DOCUMENT_READ_FAILED",
                    user.userId(), "Lecture du document refusée/échouée (" + exception.getStatusCode().value() + ")");
            throw exception;
        }
    }

    private ExchangeDocumentResponse toDocumentResponse(Long requestId, SharedDocument document) {
        String documentId = publicDocumentId(document.documentReference());
        return new ExchangeDocumentResponse(
                documentId,
                document.category(),
                document.sourceHospitalId(),
                document.description(),
                document.issuedAt(),
                "/api/v1/exchange/requests/" + requestId + "/documents/" + documentId
                        + "/content?documentCategory=" + document.category());
    }

    private void persistDocumentReference(
            ExchangeRequest request, SharedDocument document, UserContext user) {
        String reference = document.documentReference();
        if (request.documentReference() != null) {
            if (!request.documentReference().equals(reference)) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "G4 document reference changed after authorization");
            }
            return;
        }
        request.setDocumentReference(reference);
        repository.save(request);
        addEvent(request, "DOCUMENT_REFERENCE_AVAILABLE", user.userId(),
                "Référence de document G4 associée à la demande");
    }

    private boolean matchesRequest(SharedDocument document, ExchangeRequest request, String documentCategory) {
        return document.documentReference() != null
                && document.sourceHospitalId() != null
                && document.category() != null
                && document.sourceHospitalId().equals(request.sourceHospitalId())
                && document.category().equals(documentCategory)
                && (request.encounterId() == null || request.encounterId().equals(document.encounterId()));
    }

    private String publicDocumentId(String reference) {
        return UUID.nameUUIDFromBytes(reference.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private ExchangeRequest load(Long requestId, UserContext user) {
        requireDoctor(user);
        expirePendingRequests();
        return repository.findByIdAndRequestingDoctorInpeAndTargetHospitalId(
                        requestId, user.professionalId(), user.activeHospitalId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Exchange request not found"));
    }

    private void requireSourceHospital(String sourceHospitalId, String targetHospitalId) {
        if (!hospitalIds.contains(sourceHospitalId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown source hospital");
        }
        if (sourceHospitalId.equals(targetHospitalId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "An exchange request must target a different hospital");
        }
    }

    private void requireDocumentCategory(String documentCategory) {
        if (!documentCategories.contains(documentCategory)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported document category");
        }
    }

    private void requireAuthorized(ExchangeRequest request) {
        if (!AUTHORIZED_STATUSES.contains(request.status())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Document access is unavailable until sharing is authorized");
        }
    }

    private void requireDoctor(UserContext user) {
        if (!user.roles().contains("MEDECIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only an authorized physician can use inter-hospital exchange");
        }
        if (user.professionalId() == null || user.professionalId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A verified professional identifier is required for exchange requests");
        }
        if (user.professionalId().length() > 64) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "The professional identifier exceeds the supported length");
        }
        if (user.activeHospitalId() == null || user.activeHospitalId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select an authorized active hospital");
        }
        if (user.userId() == null || user.userId().isBlank() || user.userId().length() > 100) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A verified G1 uid is required for exchange requests");
        }
    }

    private void requireDocumentListingAllowed(ExchangeRequest request, String documentCategory) {
        requireAuthorizedScope(request, documentCategory);
    }

    private void requireDocumentReadAllowed(ExchangeRequest request, String documentCategory) {
        requireAuthorizedScope(request, documentCategory);
    }

    private void requireAuthorizedScope(ExchangeRequest request, String documentCategory) {
        if (!request.documentCategory().equals(documentCategory)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Document category is outside the authorized request scope");
        }
        if (!AUTHORIZED_STATUSES.contains(request.status())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Document access is unavailable until sharing is authorized");
        }
        Instant expiresAt = request.authorizationExpiresAt();
        if (expiresAt == null || !expiresAt.isAfter(Instant.now())) {
            request.setStatus(ExchangeRequestStatus.EXPIRED);
            repository.save(request);
            addEvent(request, "AUTHORIZATION_EXPIRED", "system",
                    "Autorisation temporaire expirée");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "The document authorization has expired");
        }
    }

    private void transition(
            ExchangeRequest request,
            ExchangeRequestStatus nextStatus,
            String eventType,
            String details,
            String actorId) {
        if (!canTransition(request.status(), nextStatus)) {
            throw new IllegalStateException(
                    "Invalid exchange request transition: " + request.status() + " -> " + nextStatus);
        }
        request.setStatus(nextStatus);
        if (nextStatus == ExchangeRequestStatus.EXPIRED) {
            request.setConsentTokenHash(null);
        }
        repository.save(request);
        addEvent(request, eventType, actorId, details);
    }

    private void addEvent(ExchangeRequest request, String eventType, String actorId, String details) {
        eventRepository.save(new ExchangeRequestEvent(request.id(), eventType, actorId, details));
    }

    private boolean canTransition(ExchangeRequestStatus current, ExchangeRequestStatus next) {
        return switch (current) {
            case PENDING -> Set.of(ExchangeRequestStatus.AWAITING_AUTHORIZATION,
                    ExchangeRequestStatus.AUTHORIZED, ExchangeRequestStatus.REJECTED,
                    ExchangeRequestStatus.EXPIRED, ExchangeRequestStatus.FAILED).contains(next);
            case AWAITING_AUTHORIZATION -> Set.of(ExchangeRequestStatus.AUTHORIZED,
                    ExchangeRequestStatus.REJECTED, ExchangeRequestStatus.EXPIRED,
                    ExchangeRequestStatus.FAILED).contains(next);
            case AUTHORIZED -> Set.of(ExchangeRequestStatus.COMPLETED,
                    ExchangeRequestStatus.EXPIRED, ExchangeRequestStatus.FAILED).contains(next);
            case COMPLETED -> Set.of(ExchangeRequestStatus.EXPIRED).contains(next);
            case REJECTED, EXPIRED, FAILED -> false;
        };
    }

    private List<String> parseOptions(String values) {
        return Arrays.stream(values.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .distinct()
                .toList();
    }

    @Transactional
    @Scheduled(fixedDelayString = "${app.exchange.expiry-check-ms:60000}")
    public void expirePendingRequests() {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime cutoff = now.minus(pendingExpiry);
        List<ExchangeRequest> expired = repository.findByStatusInAndCreatedAtBefore(EXPIRABLE_STATUSES, cutoff);
        for (ExchangeRequest request : expired) {
            transition(request, ExchangeRequestStatus.EXPIRED, "REQUEST_EXPIRED",
                    "Délai d'autorisation dépassé", "system");
        }
        List<ExchangeRequest> expiredConsentLinks =
                repository.findByConsentTokenHashIsNotNullAndConsentExpiresAtBefore(now);
        for (ExchangeRequest request : expiredConsentLinks) {
            if (request.status() == ExchangeRequestStatus.PENDING) {
                expireConsent(request, "Lien de consentement expiré");
            }
        }
        expireLapsedAuthorizations();
    }

    /**
     * Ends authorizations whose temporary access window has passed. The comparison is made on the entity's UTC
     * Instant, not in SQL, so it does not depend on how the JDBC driver shifts LocalDateTime parameters.
     */
    private void expireLapsedAuthorizations() {
        Instant now = Instant.now();
        List<ExchangeRequest> granted = repository.findByStatusInAndAuthorizationExpiresAtIsNotNull(
                List.of(ExchangeRequestStatus.AUTHORIZED, ExchangeRequestStatus.COMPLETED));
        for (ExchangeRequest request : granted) {
            if (request.authorizationExpiresAt().isAfter(now)) {
                continue;
            }
            request.setStatus(ExchangeRequestStatus.EXPIRED);
            repository.save(request);
            addEvent(request, request.requestMode() == ExchangeRequestMode.EMERGENCY
                    ? "EMERGENCY_ACCESS_EXPIRED" : "AUTHORIZATION_EXPIRED",
                    "system", "Autorisation temporaire expirée");
        }
    }

    private void sendConsentInvitation(ExchangeRequest request, PatientIdentity patient, UserContext user) {
        Optional<String> recipient = patientContactProvider.emailForConsent(patient, user)
                .filter(value -> value.matches("(?i)^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,63}$"));
        if (recipient.isEmpty()) {
            request.setEmailDeliveryStatus("NO_ADDRESS");
            repository.save(request);
            addEvent(request, "CONSENT_EMAIL_UNAVAILABLE", user.userId(),
                    "Aucune adresse patient vérifiée fournie par une source autorisée");
            return;
        }

        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        String rawToken = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        LocalDateTime expiresAt = LocalDateTime.now(ZoneOffset.UTC).plus(consentLinkLifetime);
        request.setConsentTokenHash(hashToken(rawToken));
        request.setConsentExpiresAt(expiresAt);
        request.setEmailDeliveryStatus("PENDING_SEND");
        repository.save(request);
        try {
            consentMailer.send(recipient.get(), rawToken, consentLinkLifetime.toHours());
            request.setEmailDeliveryStatus("SENT");
            repository.save(request);
            addEvent(request, "CONSENT_EMAIL_SENT", user.userId(),
                    "Invitation de consentement transmise au serveur SMTP");
        } catch (RuntimeException exception) {
            request.setConsentTokenHash(null);
            request.setEmailDeliveryStatus("SEND_FAILED");
            repository.save(request);
            addEvent(request, "CONSENT_EMAIL_FAILED", user.userId(),
                    "Échec de transmission SMTP; aucun lien actif conservé");
        }
    }

    private void expireConsent(ExchangeRequest request, String details) {
        request.setConsentTokenHash(null);
        request.setStatus(ExchangeRequestStatus.EXPIRED);
        repository.save(request);
        addEvent(request, "CONSENT_LINK_EXPIRED", "system", details);
    }

    private String hashToken(String rawToken) {
        if (rawToken == null || !rawToken.matches("[A-Za-z0-9_-]{43}")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Invitation invalide ou expirée");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the runtime", exception);
        }
    }

    private LocalDateTime toUtcDateTime(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private String authorizationEventDetail(ExchangeRequestStatus status) {
        return switch (status) {
            case AWAITING_AUTHORIZATION -> "Accès au document vérifié par G4 lors de sa consultation";
            case AUTHORIZED -> "Demande autorisée par le mode de démonstration";
            case REJECTED -> "Demande refusée par le mode de démonstration";
            case EXPIRED -> "Demande expirée selon le mode de démonstration";
            case FAILED -> "Échec technique du mécanisme d'autorisation";
            default -> "État d'autorisation reçu";
        };
    }
}
