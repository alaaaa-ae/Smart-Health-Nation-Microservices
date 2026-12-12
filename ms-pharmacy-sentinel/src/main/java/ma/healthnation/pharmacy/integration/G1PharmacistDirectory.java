package ma.healthnation.pharmacy.integration;

import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonProperty;
import ma.healthnation.pharmacy.dto.PublicPharmacyCreateRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

@Component
public class G1PharmacistDirectory {
    private static final String PHARMACISTS = "/api/v1/ins/comptes/pharmaciens";
    private static final String CIN_VERIFICATION = PHARMACISTS + "/verification-cin";
    private final RestClient client;
    private final String baseUrl;
    private final String clientId;
    private final String secret;

    public G1PharmacistDirectory(RestClient client,
                                 @Value("${pharmacy.dispensation.identity-url}") String baseUrl,
                                 @Value("${pharmacy.assignment.g1-client-id:}") String clientId,
                                 @Value("${pharmacy.assignment.g1-client-secret:}") String secret) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.clientId = clientId;
        this.secret = secret;
    }

    public PharmacistPage list(int page) {
        String token = token();
        try {
            DirectoryPage result = client.get().uri(baseUrl + PHARMACISTS + "?page={page}&size=20", page)
                    .headers(headers -> headers.setBearerAuth(token)).retrieve().body(DirectoryPage.class);
            if (result == null || result.content() == null) {
                throw unavailable();
            }
            return new PharmacistPage(result.content().stream().filter(this::isActive)
                    .map(this::publicFields).toList(), result.page(), result.totalPages());
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    public Pharmacist findActive(long id) {
        String token = token();
        try {
            return findActive(id, token);
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compte pharmacien introuvable.");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    /** Reuse an existing pharmacist, create a free account, or ask G1 to add PHARMACIEN to an existing account. */
    public Pharmacist findOrCreateForRegistration(PublicPharmacyCreateRequest.Pharmacist request) {
        String token = token();
        String cin = normalize(request.cin());
        CinVerification verification = verifyCin(cin, token);
        if (verification.pharmacien() != null) {
            return reuseExistingPharmacist(request, cin, token, verification);
        }

        var accountRequest = new PharmacienCreateRequest(request.nom().strip(), request.prenom().strip(), cin,
                request.email().strip(), request.telephone() == null || request.telephone().isBlank()
                ? null : request.telephone().strip());
        try {
            PharmacienCreated created = client.post().uri(baseUrl + PHARMACISTS)
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(accountRequest)
                    .retrieve().body(PharmacienCreated.class);
            if (created == null || created.compte() == null || created.compte().id() == null
                    || created.inpe() == null || created.inpe().isBlank()) {
                throw unavailable();
            }
            return new Pharmacist(Long.toString(created.compte().id()), created.compte().prenom(),
                    created.compte().nom(), created.inpe());
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 409) {
                // A concurrent request may have claimed the CIN after verification. Reuse it if it
                // became a pharmacist; otherwise preserve G1's conflict (for example email mismatch).
                CinVerification current = verifyCin(cin, token);
                if (current.pharmacien() != null) {
                    return reuseExistingPharmacist(request, cin, token, current);
                }
            }
            throw registrationFailure(failure);
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private Pharmacist reuseExistingPharmacist(PublicPharmacyCreateRequest.Pharmacist request, String cin,
                                                String token, CinVerification verification) {
        if (verification.pharmacien() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cette CIN est déjà liée à un compte qui ne peut pas être associé à la pharmacie.");
        }
        ExistingPharmacist existing = verification.pharmacien();
        if (!"ACTIF".equals(existing.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Le compte pharmacien associé à cette CIN est inactif.");
        }
        try {
            DirectoryEntry entry = getById(existing.id(), token);
            if (!isActive(entry) || entry.compte().id() != existing.id()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Le compte pharmacien est inactif.");
            }
            if (!cin.equals(normalize(entry.compte().cin()))
                    || !request.email().strip().equalsIgnoreCase(entry.compte().email())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "L’adresse e-mail doit correspondre à celle du compte associé à cette CIN.");
            }
            return publicFields(entry);
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 404) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Compte pharmacien introuvable.");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private CinVerification verifyCin(String cin, String token) {
        try {
            CinVerification result = client.get()
                    .uri(baseUrl + CIN_VERIFICATION + "?cin={cin}", cin)
                    .headers(headers -> headers.setBearerAuth(token)).retrieve().body(CinVerification.class);
            if (result == null) throw unavailable();
            return result;
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 400) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le format de la CIN est invalide.");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private ResponseStatusException registrationFailure(RestClientResponseException failure) {
        String body = failure.getResponseBodyAsString();
        if (body.contains("EMAIL_DIFFERENT_POUR_CE_CIN")) {
            return new ResponseStatusException(HttpStatus.CONFLICT,
                    "L’adresse e-mail doit correspondre à celle du compte associé à cette CIN.");
        }
        if (body.contains("COMPTE_INACTIF")) {
            return new ResponseStatusException(HttpStatus.CONFLICT,
                    "Faites réactiver le compte pharmacien avant de l’associer à la pharmacie.");
        }
        if (body.contains("COMPTE_ADMINISTRATEUR_EXCLUSIF")) {
            return new ResponseStatusException(HttpStatus.CONFLICT,
                    "Un compte SUPER_ADMIN ne peut pas être associé comme pharmacien.");
        }
        if (body.contains("ROLE_DEJA_ATTRIBUE")) {
            return new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ce compte est déjà enregistré comme compte pharmacien.");
        }
        if (failure.getStatusCode().value() == 409) {
            return new ResponseStatusException(HttpStatus.CONFLICT,
                    "Impossible d’associer le pharmacien. Vérifiez sa CIN et son adresse e-mail.");
        }
        return unavailable();
    }

    private DirectoryEntry getById(long id, String token) {
        return client.get().uri(baseUrl + PHARMACISTS + "/{id}", id)
                .headers(headers -> headers.setBearerAuth(token)).retrieve().body(DirectoryEntry.class);
    }

    private Pharmacist findActive(long id, String token) {
        DirectoryEntry entry = getById(id, token);
        if (!isActive(entry) || entry.compte().id() != id) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Le compte pharmacien est inactif.");
        }
        return publicFields(entry);
    }

    private boolean isActive(DirectoryEntry entry) {
        return entry != null && entry.compte() != null && "ACTIF".equals(entry.compte().status())
                && entry.inpe() != null && !entry.inpe().isBlank() && entry.inpe().length() <= 32;
    }

    private Pharmacist publicFields(DirectoryEntry entry) {
        var account = entry.compte();
        return new Pharmacist(Long.toString(account.id()), account.prenom(), account.nom(), entry.inpe());
    }

    private String token() {
        if (clientId.isBlank() || secret.isBlank()) {
            throw unavailable();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("scope", "comptes.lecture comptes.pharmaciens.creation comptes.pharmaciens.association");
        try {
            AccessToken token = client.post().uri(baseUrl + "/oauth2/token")
                    .headers(headers -> headers.setBasicAuth(clientId, secret))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(AccessToken.class);
            if (token == null || token.value() == null || token.value().isBlank()) {
                throw unavailable();
            }
            return token.value();
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    private String normalize(String value) {
        return value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
    }

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Impossible de vérifier le compte pharmacien pour le moment.");
    }

    public record Pharmacist(String uid, String prenom, String nom, String inpe) {}
    public record PharmacistPage(List<Pharmacist> content, int page, int totalPages) {}

    private record AccessToken(@JsonProperty("access_token") String value) {}
    private record DirectoryEntry(DirectoryAccount compte, String inpe) {}
    private record DirectoryAccount(long id, String prenom, String nom, String cin, String email,
                                    @JsonProperty("statut_compte") String status) {}
    private record DirectoryPage(List<DirectoryEntry> content, int page,
                                 @JsonProperty("total_pages") int totalPages) {}
    private record CinVerification(boolean exists, ExistingPharmacist pharmacien) {}
    private record ExistingPharmacist(long id, @JsonProperty("statut") String status, String inpe) {}
    private record PharmacienCreateRequest(String nom, String prenom, String cin, String email, String telephone) {}
    private record PharmacienCreated(CreatedAccount compte, String inpe) {}
    private record CreatedAccount(Long id, String nom, String prenom) {}
}
