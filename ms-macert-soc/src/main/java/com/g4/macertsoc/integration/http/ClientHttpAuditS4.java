package com.g4.macertsoc.integration.http;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.g4.macertsoc.config.MacertProperties;
import com.g4.macertsoc.erreur.ApiException;
import com.g4.macertsoc.erreur.CodeErreur;
import com.g4.macertsoc.integration.ClientAuditS4;
import com.g4.macertsoc.integration.ClientJetonSysteme;
import com.g4.macertsoc.integration.ClientsHttp;
import com.g4.macertsoc.integration.JetonSystemeIndisponibleException;
import com.g4.macertsoc.persistance.AccesM4;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Client REST FHIR R4 de S4 ({@code ms-mdp-clinique}, flux M4, §9.4, §10.3).
 * Délai d'attente de 3 s par page, 2 nouvelles tentatives, maximum 1 000 accès (10 pages de 100).
 */
@Component
@ConditionalOnProperty(name = "macert.stubs-enabled", havingValue = "false", matchIfMissing = true)
public class ClientHttpAuditS4 implements ClientAuditS4 {

    private static final int TAILLE_PAGE = 100;
    private static final int MAX_ACCES = 1000;
    private static final int MAX_PAGES = 10;
    private static final int NOUVELLES_TENTATIVES = 2;

    private final RestClient restClient;
    private final MacertProperties proprietes;
    private final ClientJetonSysteme jetons;

    @Autowired
    public ClientHttpAuditS4(RestClient.Builder builder, MacertProperties proprietes, ClientJetonSysteme jetons) {
        this(ClientsHttp.construire(builder, proprietes.m4().timeout(), proprietes.m4().timeout()), proprietes, jetons);
    }

    protected ClientHttpAuditS4(RestClient restClient, MacertProperties proprietes, ClientJetonSysteme jetons) {
        this.restClient = restClient;
        this.proprietes = proprietes;
        this.jetons = jetons;
    }

    @Override
    public List<AccesM4> rechercherAcces(String compteUid, Instant debut, Instant fin) {
        String base = proprietes.services().s4BaseUrl().replaceAll("/+$", "");
        // Valeurs passées en variables : encode() les encode entièrement (espace, ':', '+'...), une seule fois.
        URI urlCourante = UriComponentsBuilder.fromUriString(base + "/fhir/v1/mdp/AuditEvent")
                .queryParam("agent", "{agent}")
                .queryParam("date", "{debut}")
                .queryParam("date", "{fin}")
                .queryParam("_count", TAILLE_PAGE)
                .encode()
                .buildAndExpand(compteUid, "ge" + debut, "le" + fin)
                .toUri();

        List<AccesM4> acces = new ArrayList<>();
        int page = 0;
        while (urlCourante != null && page < MAX_PAGES && acces.size() < MAX_ACCES) {
            BundleFhir bundle = chargerPageAvecReessais(urlCourante);
            if (bundle.entry() != null) {
                for (EntreeBundle entree : bundle.entry()) {
                    if (acces.size() >= MAX_ACCES) {
                        break;
                    }
                    if (entree.resource() != null) {
                        acces.add(convertir(entree.resource()));
                    }
                }
            }
            urlCourante = uriSuivante(absolue(base, lienSuivant(bundle)));
            page++;
        }
        return List.copyOf(acces);
    }

    /**
     * Le lien {@code next} de S4 est déjà encodé : il est repris tel quel dans une {@link URI}. Passé en
     * {@code String}, RestClient le traiterait comme un modèle et ré-encoderait les {@code %} ({@code %3A} → {@code %253A}).
     */
    private static URI uriSuivante(String lien) {
        if (lien == null) {
            return null;
        }
        try {
            return URI.create(lien);
        } catch (IllegalArgumentException e) {
            throw new ApiException(CodeErreur.AUDIT_ERREUR, "Lien de pagination S4 invalide.");
        }
    }

    private BundleFhir chargerPageAvecReessais(URI uri) {
        RestClientException derniereErreur = null;
        for (int essai = 0; essai <= NOUVELLES_TENTATIVES; essai++) {
            try {
                String jeton = obtenirJeton();
                BundleFhir bundle = restClient.get()
                        .uri(uri)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jeton)
                        .accept(MediaType.APPLICATION_JSON)
                        .retrieve()
                        .body(BundleFhir.class);
                if (bundle == null || !"Bundle".equals(bundle.resourceType())) {
                    throw new ApiException(CodeErreur.AUDIT_ERREUR, "Réponse FHIR S4 invalide.");
                }
                return bundle;
            } catch (HttpStatusCodeException e) {
                int code = e.getStatusCode().value();
                if (code == 401 && essai < NOUVELLES_TENTATIVES) {
                    jetons.invaliderCache();
                    derniereErreur = e;
                    continue;
                }
                if (e.getStatusCode().is5xxServerError() && essai < NOUVELLES_TENTATIVES) {
                    derniereErreur = e;
                    continue;
                }
                if (code == 504) {
                    derniereErreur = e;
                    break;
                }
                throw new ApiException(CodeErreur.AUDIT_ERREUR,
                        "S4 a répondu HTTP " + code + ".");
            } catch (ResourceAccessException e) {
                derniereErreur = e;
            } catch (RestClientException e) {
                throw new ApiException(CodeErreur.AUDIT_ERREUR, "Erreur d'appel vers S4.");
            }
        }
        throw new ApiException(CodeErreur.AUDIT_INDISPONIBLE,
                "S4 n'a pas répondu dans le délai imparti.");
    }

    private String obtenirJeton() {
        try {
            return jetons.obtenirJeton();
        } catch (JetonSystemeIndisponibleException e) {
            throw new ApiException(CodeErreur.AUDIT_INDISPONIBLE, e.getMessage());
        }
    }

    private static AccesM4 convertir(AuditEventFhir evt) {
        String dossierRef = (evt.entity() != null && !evt.entity().isEmpty() && evt.entity().getFirst().what() != null)
                ? evt.entity().getFirst().what().reference()
                : null;
        String ip = (evt.agent() != null && !evt.agent().isEmpty() && evt.agent().getFirst().network() != null)
                ? evt.agent().getFirst().network().address()
                : null;
        String site = evt.source() != null ? evt.source().site() : null;
        return new AccesM4(evt.recorded(), evt.action(), dossierRef, site, ip);
    }

    /**
     * S4 renvoie un lien {@code next} relatif ({@code /fhir/v1/mdp/AuditEvent?_count=…&_page=…}) : il est complété
     * avec l'adresse de S4 ; un lien déjà absolu est gardé tel quel.
     */
    static String absolue(String base, String lien) {
        if (lien == null) {
            return null;
        }
        if (lien.startsWith("http://") || lien.startsWith("https://")) {
            return lien;
        }
        return base + (lien.startsWith("/") ? lien : "/" + lien);
    }

    private static String lienSuivant(BundleFhir bundle) {
        if (bundle.link() == null) {
            return null;
        }
        return bundle.link().stream()
                .filter(l -> "next".equals(l.relation()) && l.url() != null && !l.url().isBlank())
                .map(LienFhir::url)
                .findFirst()
                .orElse(null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BundleFhir(
            @JsonProperty("resourceType") String resourceType,
            @JsonProperty("link") List<LienFhir> link,
            @JsonProperty("entry") List<EntreeBundle> entry) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record LienFhir(@JsonProperty("relation") String relation, @JsonProperty("url") String url) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EntreeBundle(@JsonProperty("resource") AuditEventFhir resource) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AuditEventFhir(
            @JsonProperty("recorded") Instant recorded,
            @JsonProperty("action") String action,
            @JsonProperty("agent") List<AgentFhir> agent,
            @JsonProperty("entity") List<EntiteFhir> entity,
            @JsonProperty("source") SourceFhir source) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AgentFhir(@JsonProperty("network") ReseauFhir network) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReseauFhir(@JsonProperty("address") String address) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EntiteFhir(@JsonProperty("what") ReferenceFhir what) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ReferenceFhir(@JsonProperty("reference") String reference) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SourceFhir(@JsonProperty("site") String site) {
    }
}
