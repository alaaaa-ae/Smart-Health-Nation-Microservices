package ma.healthnation.pharmacy.integration;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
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
            DirectoryEntry entry = client.get().uri(baseUrl + PHARMACISTS + "/{id}", id)
                    .headers(headers -> headers.setBearerAuth(token)).retrieve().body(DirectoryEntry.class);
            if (!isActive(entry) || entry.compte().id() != id) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Compte pharmacien G1 inactif.");
            }
            return publicFields(entry);
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().value() == 404) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Compte pharmacien G1 introuvable.");
            }
            throw unavailable();
        } catch (RestClientException failure) {
            throw unavailable();
        }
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
        form.add("scope", "comptes.gestion");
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

    private ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Répertoire des pharmaciens G1 indisponible.");
    }

    public record Pharmacist(String uid, String prenom, String nom, String inpe) {}
    public record PharmacistPage(List<Pharmacist> content, int page, int totalPages) {}

    private record AccessToken(@JsonProperty("access_token") String value) {}
    private record DirectoryEntry(DirectoryAccount compte, String inpe) {}
    private record DirectoryAccount(long id, String prenom, String nom, @JsonProperty("statut_compte") String status) {}
    private record DirectoryPage(List<DirectoryEntry> content, int page, @JsonProperty("total_pages") int totalPages) {}
}
