package com.g4.msmdpclinique.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.g4.msmdpclinique.entity.AuditEvent;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.fhir.mapper.EncounterMapper;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.security.PermissionMatrix.Operation;
import com.g4.msmdpclinique.service.AuditEventService;
import com.g4.msmdpclinique.service.AuthenticatedUser;
import com.g4.msmdpclinique.service.PatientReadService;
import com.g4.msmdpclinique.web.ApiErrors;
import com.g4.msmdpclinique.web.ErrorCodes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * Read side of the permission matrix (DPI_Reference.md §4.3): which role may read which resource, of which
 * patient. Also the only writer of read audit events, except the file download itself, which
 * {@code FileReadController} records once the file is opened.
 *
 * <p><strong>Closed by default:</strong> a {@code GET} or {@code HEAD} under {@code /fhir/} that is not
 * listed in {@link #routes} is refused, so a new read route has to be added here before anyone can call it.
 * Not a bean, so that Spring Boot does not also register it outside the security chain.
 */
public class ReadPermissionFilter extends OncePerRequestFilter {

    /** S3's {@code client_credentials} client: no role, admitted on {@code AuditEvent} only (M4). */
    public static final String S3_CLIENT_ID = "ms-macert-soc";

    private static final String ROLE_ATTRIBUTE = ReadPermissionFilter.class.getName() + ".role";
    private static final String PATIENT_ATTRIBUTE = ReadPermissionFilter.class.getName() + ".patient";

    private static final Logger log = LoggerFactory.getLogger(ReadPermissionFilter.class);

    /** Widest view first, so that a caller holding several roles is not narrowed by one of them. */
    private static final List<String> ROLE_ORDER =
            List.of("MEDECIN", "RECEPTIONNISTE", "PATIENT", "PHARMACIEN", "ANALYSTE_CERT");

    private enum Kind {
        PATIENT_SEARCH, PATIENT, PATIENT_BY_INS, ENCOUNTER_SEARCH, ENCOUNTER, BY_PATIENT_PARAMETER, FILE, AUDIT
    }

    /** {@code dossierReason} is set on the dossier-level reads, logged whatever the role (conventions.md §4). */
    private record Route(RequestMatcher matcher, Kind kind, Operation operation, String resource, String scope,
                         String dossierReason) {
    }

    /**
     * What a request asks to see. {@code MISSING}: no target named, the controller answers 400.
     * {@code UNKNOWN}: a target that does not exist.
     */
    private record Target(State state, List<String> patientIds, String practitionerInpe, String entityId) {

        enum State { MISSING, UNKNOWN, PATIENTS, PRACTITIONER }

        static Target missing() {
            return new Target(State.MISSING, List.of(), null, null);
        }

        static Target unknown(String entityId) {
            return new Target(State.UNKNOWN, List.of(), null, entityId);
        }

        static Target patients(List<String> ids, String entityId) {
            return new Target(State.PATIENTS, ids, null, entityId);
        }

        static Target practitioner(String inpe) {
            return new Target(State.PRACTITIONER, List.of(), inpe, null);
        }

        String patientId() {
            return patientIds.size() == 1 ? patientIds.get(0) : null;
        }
    }

    /** {@code role} is null for the S3 service client. */
    private record Grant(String role) {
    }

    private final List<Route> routes = List.of(
            route("/fhir/v1/mdp/Patient", Kind.PATIENT_SEARCH, Operation.PATIENT_READ,
                    "Patient", "patient.read", "patient_search"),
            route("/fhir/v1/mdp/Patient/{patientId}", Kind.PATIENT, Operation.PATIENT_READ,
                    "Patient", "patient.read", "patient_read"),
            route("/fhir/v1/mdp/Patient/{patientId}/$everything", Kind.PATIENT, Operation.EVERYTHING_READ,
                    "Patient", "patient.read", "everything_read"),
            route("/fhir/v1/mdp/patient/{ins}/research-consent", Kind.PATIENT_BY_INS,
                    Operation.RESEARCH_CONSENT_READ, "Patient", "consent.read", null),
            route("/fhir/v1/mdp/Encounter", Kind.ENCOUNTER_SEARCH, Operation.ENCOUNTER_READ,
                    "Encounter", "encounter.read", "encounter_list_read"),
            route("/fhir/v1/mdp/Encounter/{encounterId}", Kind.ENCOUNTER, Operation.ENCOUNTER_READ,
                    "Encounter", "encounter.read", null),
            clinical("Observation", Operation.CLINICAL_READ, "observation.read"),
            clinical("Condition", Operation.CLINICAL_READ, "condition.read"),
            clinical("AllergyIntolerance", Operation.ALLERGY_READ, "allergies.read"),
            clinical("MedicationRequest", Operation.MEDICATION_REQUEST_READ, "prescriptions.read"),
            // The same read at the path G2's pharmacy calls: same roles, same narrowing, same audit.
            route("/fhir/v1/mdp/fhir/MedicationRequest", Kind.BY_PATIENT_PARAMETER, Operation.MEDICATION_REQUEST_READ,
                    "MedicationRequest", "prescriptions.read", null),
            clinical("MedicationDispense", Operation.CLINICAL_READ, "dispensations.read"),
            clinical("DiagnosticReport", Operation.CLINICAL_READ, "diagnosticreport.read"),
            clinical("DocumentReference", Operation.CLINICAL_READ, "documentreference.read"),
            clinical("Composition", Operation.CLINICAL_READ, "composition.read"),
            route("/fhir/v1/mdp/files/{*storageKey}", Kind.FILE, Operation.FILES_READ,
                    "DocumentReference", "files.read", null),
            route("/fhir/v1/mdp/AuditEvent", Kind.AUDIT, Operation.AUDIT_READ,
                    "Agent", "audit.read", null));

    /** Gated on its own service scope by {@code SecurityConfig}. */
    private final RequestMatcher stats = PathPatternRequestMatcher.withDefaults().matcher("/fhir/v1/mdp/stats");

    private final PatientReadService patients;
    private final ConsultationRepository consultations;
    private final AuditEventService audit;
    private final ObjectMapper objectMapper;

    public ReadPermissionFilter(PatientReadService patients, ConsultationRepository consultations,
                                AuditEventService audit, ObjectMapper objectMapper) {
        this.patients = patients;
        this.consultations = consultations;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    /** The role this read was granted to; null for the S3 service client, or off the read routes. */
    public static String grantedRole(HttpServletRequest request) {
        return (String) request.getAttribute(ROLE_ATTRIBUTE);
    }

    /** The patient this read concerns, when it is exactly one existing patient. */
    public static String patientId(HttpServletRequest request) {
        return (String) request.getAttribute(PATIENT_ATTRIBUTE);
    }

    private static Route route(String pattern, Kind kind, Operation operation, String resource, String scope,
                               String dossierReason) {
        // No method in the matcher: HEAD is served by the GET handler and must be checked alike.
        return new Route(PathPatternRequestMatcher.withDefaults().matcher(pattern), kind, operation, resource,
                scope, dossierReason);
    }

    private static Route clinical(String resource, Operation operation, String scope) {
        return route("/fhir/v1/mdp/" + resource, Kind.BY_PATIENT_PARAMETER, operation, resource, scope, null);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
        if (!read || stats.matches(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        Route route = routes.stream().filter(candidate -> candidate.matcher().matches(request))
                .findFirst().orElse(null);
        if (route == null
                || !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            log.warn("Refused a read with no permission rule: {}", request.getRequestURI());
            deny(request, response, "Accès refusé.");
            return;
        }
        AuthenticatedUser caller = AuthenticatedUser.from(token.getToken(), request.getRemoteAddr());
        Target target = target(route, request);
        Grant grant = authorize(route, target, caller, request).orElse(null);
        if (grant == null) {
            refuse(route, target, caller);
            deny(request, response, refusalMessage(route, caller));
            return;
        }
        request.setAttribute(ROLE_ATTRIBUTE, grant.role());
        request.setAttribute(PATIENT_ATTRIBUTE, target.patientId());

        String reason = auditReason(route, target, grant);
        if (reason == null) {
            filterChain.doFilter(request, response);
            return;
        }
        // Held back until the event is stored: nothing leaves unlogged, and a 400 or 404 is not a read.
        ContentCachingResponseWrapper buffered = new ContentCachingResponseWrapper(response);
        filterChain.doFilter(request, buffered);
        if (HttpStatusCode.valueOf(buffered.getStatus()).is2xxSuccessful()) {
            audit.record(AuditEventService.ACTION_READ, AuditEventService.OUTCOME_SUCCESS, caller, grant.role(),
                    entity(route, target), scope(route, grant), reason);
        }
        buffered.copyBodyToResponse();
    }

    /** Parameters are read as the controllers read them: repeated values joined, blank meaning absent. */
    private static String parameter(HttpServletRequest request, String name) {
        String[] values = request.getParameterValues(name);
        if (values == null) {
            return null;
        }
        String joined = String.join(",", values);
        return joined.isBlank() ? null : joined;
    }

    private static String variable(Route route, HttpServletRequest request, String name) {
        return route.matcher().matcher(request).getVariables().get(name);
    }

    private Target target(Route route, HttpServletRequest request) {
        return switch (route.kind()) {
            case PATIENT_SEARCH -> {
                String ins = parameter(request, "identifier");
                yield ins == null ? Target.missing() : of(patients.findByIns(ins.trim()));
            }
            case PATIENT -> of(patients.findByIdOrIns(variable(route, request, "patientId")));
            // An INS only, as on the PUT of the same path: an S4 id names nothing here.
            case PATIENT_BY_INS -> of(patients.findByIns(variable(route, request, "ins")));
            case ENCOUNTER_SEARCH -> {
                String patient = parameter(request, "patient");
                if (patient != null) {
                    yield of(patients.findByIdOrIns(patient.trim()));
                }
                String practitioner = parameter(request, "practitioner");
                yield practitioner == null ? Target.missing() : Target.practitioner(practitioner.trim());
            }
            case ENCOUNTER -> {
                String id = variable(route, request, "encounterId");
                yield consultations.findById(id)
                        .map(found -> Target.patients(List.of(found.patientId()), found.id()))
                        .orElseGet(() -> Target.unknown(EncounterMapper.idOrNull(id)));
            }
            case BY_PATIENT_PARAMETER -> {
                String patient = parameter(request, "patient");
                yield patient == null ? Target.missing() : of(patients.findByIdOrIns(patient.trim()));
            }
            case FILE -> fileTarget(variable(route, request, "storageKey"));
            case AUDIT -> new Target(Target.State.MISSING, List.of(), null, parameter(request, "agent"));
        };
    }

    private static Target of(Optional<Patient> patient) {
        return patient.map(found -> Target.patients(List.of(found.id()), null))
                .orElseGet(() -> Target.unknown(null));
    }

    /** A file belongs to the patients of the consultations that reference it, whatever its path says. */
    private Target fileTarget(String rawKey) {
        String key = rawKey != null && rawKey.startsWith("/") ? rawKey.substring(1) : rawKey;
        if (key == null || key.isBlank()) {
            return Target.unknown(null);
        }
        List<String> owners = consultations.findByAttachedDocumentsStorageKey(key).stream()
                .map(Consultation::patientId)
                .distinct()
                .toList();
        return owners.isEmpty() ? Target.unknown(key) : Target.patients(owners, key);
    }

    private Optional<Grant> authorize(Route route, Target target, AuthenticatedUser caller,
                                      HttpServletRequest request) {
        if (route.kind() == Kind.AUDIT && caller.isService(S3_CLIENT_ID)) {
            return Optional.of(new Grant(null));
        }
        // An unreferenced file may still sit in the bucket: nobody gets it.
        if (route.kind() == Kind.FILE && target.state() != Target.State.PATIENTS) {
            return Optional.empty();
        }
        return ROLE_ORDER.stream()
                .filter(caller.matrixRoles()::contains)
                .filter(role -> PermissionMatrix.allows(route.operation(), role))
                .filter(role -> inScope(role, route, target, caller, request))
                .findFirst()
                .map(Grant::new);
    }

    private boolean inScope(String role, Route route, Target target, AuthenticatedUser caller,
                            HttpServletRequest request) {
        return switch (role) {
            // Only patients seen in a consultation that was not cancelled, as for writing an allergy.
            case "MEDECIN" -> switch (target.state()) {
                case MISSING, UNKNOWN -> true;
                case PRACTITIONER -> caller.isPractitioner(target.practitionerInpe());
                case PATIENTS -> caller.inpe() != null && target.patientIds().stream()
                        .allMatch(id -> consultations.existsByPatientIdAndDoctorInpeAndStatusNot(
                                id, caller.inpe(), "cancelled"));
            };
            // Own dossier only. An unknown reference is refused too, so that it tells nothing apart.
            case "PATIENT" -> switch (target.state()) {
                case MISSING -> true;
                case UNKNOWN, PRACTITIONER -> false;
                case PATIENTS -> ownId(caller)
                        .map(own -> target.patientIds().stream().allMatch(own::equals))
                        .orElse(false);
            };
            case "PHARMACIEN" -> route.operation() != Operation.MEDICATION_REQUEST_READ
                    || "active".equalsIgnoreCase(parameter(request, "status"));
            default -> true;
        };
    }

    private Optional<String> ownId(AuthenticatedUser caller) {
        return caller.ins() == null ? Optional.empty() : patients.findByIns(caller.ins()).map(Patient::id);
    }

    /** Why a successful read is logged; null when it is not (conventions.md §4). */
    private static String auditReason(Route route, Target target, Grant grant) {
        if (route.kind() == Kind.AUDIT) {
            return "forensic_search";
        }
        // Nothing was disclosed; the file download is logged by its controller.
        if (route.kind() == Kind.FILE || target.state() == Target.State.MISSING
                || target.state() == Target.State.UNKNOWN) {
            return null;
        }
        return switch (grant.role()) {
            case "PATIENT" -> "patient_self_read";
            case "PHARMACIEN" -> "pharmacy_read";
            default -> route.dossierReason();
        };
    }

    private static String scope(Route route, Grant grant) {
        return "PHARMACIEN".equals(grant.role()) && route.operation() == Operation.MEDICATION_REQUEST_READ
                ? "prescriptions.active" : route.scope();
    }

    private static AuditEvent.EntityRef entity(Route route, Target target) {
        String patientId = target.patientId();
        return switch (route.kind()) {
            case PATIENT_SEARCH, PATIENT, PATIENT_BY_INS -> new AuditEvent.EntityRef("Patient", patientId, patientId);
            // A list for one patient is an access to that dossier; one by practitioner names none.
            case ENCOUNTER_SEARCH -> patientId == null
                    ? new AuditEvent.EntityRef("Encounter", null, null)
                    : new AuditEvent.EntityRef("Patient", patientId, patientId);
            // For a forensic search, the entity is the account that was investigated.
            case AUDIT -> new AuditEvent.EntityRef("Agent", EncounterMapper.idOrNull(target.entityId()), null);
            case ENCOUNTER, BY_PATIENT_PARAMETER, FILE ->
                    new AuditEvent.EntityRef(route.resource(), target.entityId(), patientId);
        };
    }

    private void refuse(Route route, Target target, AuthenticatedUser caller) {
        try {
            audit.record(AuditEventService.ACTION_READ, AuditEventService.OUTCOME_REFUSED, caller, caller.firstRole(),
                    entity(route, target), route.scope(), "permission_denied");
        } catch (RuntimeException e) {
            log.error("Could not audit a refused {} read by {}", route.resource(), caller.auditIdentity(), e);
        }
    }

    private static String refusalMessage(Route route, AuthenticatedUser caller) {
        if (route.operation() == Operation.MEDICATION_REQUEST_READ && caller.matrixRoles().contains("PHARMACIEN")) {
            return "Un pharmacien ne lit que les prescriptions actives (status=active).";
        }
        return "Vous n'avez pas accès à cette ressource ou à ce patient.";
    }

    private void deny(HttpServletRequest request, HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiErrors.of(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN,
                message, request));
    }
}
