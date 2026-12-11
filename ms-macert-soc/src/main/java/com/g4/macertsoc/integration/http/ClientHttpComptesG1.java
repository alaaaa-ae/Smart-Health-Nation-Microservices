package com.g4.macertsoc.integration.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.g4.macertsoc.config.MacertProperties;
import com.g4.macertsoc.config.OptionsMetier;
import com.g4.macertsoc.erreur.ApiException;
import com.g4.macertsoc.erreur.CodeErreur;
import com.g4.macertsoc.integration.ClientComptesG1;
import com.g4.macertsoc.integration.ClientJetonSysteme;
import com.g4.macertsoc.integration.ClientsHttp;
import com.g4.macertsoc.integration.JetonSystemeIndisponibleException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Client REST des comptes G1 (D23), sur les routes existantes de {@code ms-identite-ins} : une route par type
 * de compte ({@code /api/v1/ins/comptes/analystes-cert/{id}}, {@code /declarants-hopital/{id}}…), réponse
 * {@code {compte: {id, nom, prenom, roles, statut_compte}, …}}, listes au format
 * {@code {content, page, size, total_elements, total_pages}}.
 * <p>
 * G1 ouvre les {@code GET} de ces routes au scope de lecture seule {@code comptes.lecture}, attribué au client
 * {@code ms-macert-soc} ; le scope demandé reste réglable ({@code MACERT_SCOPE_COMPTES}).
 * Délai de 3 s, une nouvelle tentative.
 */
@Component
@ConditionalOnProperty(name = "macert.stubs-enabled", havingValue = "false", matchIfMissing = true)
public class ClientHttpComptesG1 implements ClientComptesG1 {

    static final String SCOPE_PAR_DEFAUT = "comptes.lecture";
    static final String COMPTES = "/api/v1/ins/comptes/";
    /** Au-delà, la liste des analystes est tronquée (100 par page). */
    static final int PAGES_MAX = 10;

    /**
     * Route G1 de chaque rôle professionnel, dans l'ordre où {@link #lireCompte(String)} les essaie. Ni
     * {@code PATIENT} (jamais référent ni analyste) ni {@code SUPER_ADMIN} (route réservée aux super-admins).
     */
    static final Map<String, String> ROUTES_PAR_ROLE = routes();

    private static final Logger log = LoggerFactory.getLogger(ClientHttpComptesG1.class);

    private final RestClient restClient;
    private final MacertProperties proprietes;
    private final ClientJetonSysteme jetons;
    private final Clock horloge;
    private final Duration dureeCache;
    private final String scope;

    private volatile List<CompteG1> analystesEnCache;
    private volatile Instant cacheExpireLe = Instant.MIN;

    @Autowired
    public ClientHttpComptesG1(RestClient.Builder builder, MacertProperties proprietes, ClientJetonSysteme jetons,
                               Clock horloge, OptionsMetier options,
                               @Value("${macert.client.scope-comptes:" + SCOPE_PAR_DEFAUT + "}") String scope) {
        this(ClientsHttp.construire(builder, Duration.ofSeconds(3), Duration.ofSeconds(3)), proprietes, jetons,
                horloge, options.cacheComptes(), scope);
    }

    ClientHttpComptesG1(RestClient restClient, MacertProperties proprietes, ClientJetonSysteme jetons,
                        Clock horloge, Duration dureeCache, String scope) {
        this.restClient = restClient;
        this.proprietes = proprietes;
        this.jetons = jetons;
        this.horloge = horloge;
        this.dureeCache = dureeCache;
        this.scope = scope == null || scope.isBlank() ? SCOPE_PAR_DEFAUT : scope.trim();
    }

    /** Compte de rôle inconnu (référent) : les routes de G1 sont essayées une à une jusqu'au premier trouvé. */
    @Override
    public Optional<CompteG1> lireCompte(String uid) {
        if (!estIdentifiantG1(uid)) {
            return Optional.empty();
        }
        for (String route : ROUTES_PAR_ROLE.values()) {
            Optional<CompteG1> compte = lireSur(route, uid.trim());
            if (compte.isPresent()) {
                return compte;
            }
        }
        return Optional.empty();
    }

    /** Compte d'un rôle connu (analyste assigné) : un seul appel, sur la route de ce rôle. */
    @Override
    public Optional<CompteG1> lireCompte(String uid, String role) {
        String route = role == null ? null : ROUTES_PAR_ROLE.get(role);
        if (route == null) {
            return lireCompte(uid);
        }
        return estIdentifiantG1(uid) ? lireSur(route, uid.trim()) : Optional.empty();
    }

    @Override
    public List<CompteG1> listerAnalystes() {
        Instant maintenant = horloge.instant();
        List<CompteG1> cache = analystesEnCache;
        if (cache != null && maintenant.isBefore(cacheExpireLe)) {
            return cache;
        }
        List<CompteG1> analystes = new ArrayList<>();
        int totalPages = 1;
        for (int numero = 0; numero < Math.min(totalPages, PAGES_MAX); numero++) {
            int n = numero;
            JsonNode page = avecUneNouvelleTentative(() -> restClient.get()
                    // Pas de paramètre sort : G1 refuse « id » (400 INVALID_SORT), ses clés de tri sont internes.
                    .uri(base() + COMPTES + ROUTES_PAR_ROLE.get("ANALYSTE_CERT") + "?page={page}&size=100", n)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jetons.obtenirJeton(scope))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class));
            JsonNode contenu = page == null ? null : (page.has("content") ? page.get("content") : page);
            if (contenu != null && contenu.isArray()) {
                for (JsonNode element : contenu) {
                    CompteG1 compte = lire(element);
                    if (compte != null && compte.estActif()) {
                        analystes.add(compte);
                    }
                }
            }
            if (page != null && page.hasNonNull("total_pages")) {
                totalPages = page.get("total_pages").asInt(1);
            }
        }
        if (totalPages > PAGES_MAX) {
            log.warn("Liste des analystes G1 tronquée à {} pages", PAGES_MAX);
        }
        analystesEnCache = List.copyOf(analystes);
        cacheExpireLe = maintenant.plus(dureeCache);
        return analystesEnCache;
    }

    private Optional<CompteG1> lireSur(String route, String uid) {
        try {
            JsonNode corps = avecUneNouvelleTentative(() -> restClient.get()
                    .uri(base() + COMPTES + route + "/{id}", uid)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + jetons.obtenirJeton(scope))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(JsonNode.class));
            return Optional.ofNullable(lire(corps));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Les comptes G1 ont un identifiant numérique : tout autre uid est inconnu, sans appel. */
    private static boolean estIdentifiantG1(String uid) {
        return uid != null && uid.trim().matches("\\d{1,18}");
    }

    private static Map<String, String> routes() {
        Map<String, String> r = new LinkedHashMap<>();
        r.put("ANALYSTE_CERT", "analystes-cert");
        r.put("DECLARANT_HOPITAL", "declarants-hopital");
        r.put("AGENT_AGENCE", "agents-agence");
        r.put("ADMIN_PHARMACIE", "admins-pharmacie");
        r.put("PHARMACIEN", "pharmaciens");
        r.put("MEDECIN", "medecins");
        r.put("ANALYSTE_FRAUDE", "analystes-fraude");
        r.put("AGENT_AMO", "agents-amo");
        r.put("MEMBRE_COMITE_CERT", "membres-comite-certification");
        r.put("CHERCHEUR", "chercheurs");
        r.put("COMITE_RECHERCHE", "membres-comite-recherche");
        r.put("RECEPTIONNISTE", "receptionnistes");
        return Collections.unmodifiableMap(r);
    }

    /** Lit la forme minimale (D23) ou la forme G1 (objet {@code compte} imbriqué). */
    static CompteG1 lire(JsonNode noeud) {
        if (noeud == null || noeud.isNull()) {
            return null;
        }
        JsonNode c = noeud.has("compte") ? noeud.get("compte") : noeud;
        String uid = texte(c, "uid");
        if (uid == null) {
            uid = texte(c, "id");
        }
        if (uid == null) {
            return null;
        }
        String statut = texte(c, "statut");
        if (statut == null) {
            statut = texte(c, "statut_compte");
        }
        Set<String> roles = new LinkedHashSet<>();
        JsonNode r = c.get("roles");
        if (r != null && r.isArray()) {
            r.forEach(x -> roles.add(x.asText()));
        } else if (r != null && r.isTextual()) {
            roles.add(r.asText());
        }
        String prenom = texte(c, "prenom");
        String nom = texte(c, "nom");
        String nomAffiche = (prenom == null && nom == null) ? null
                : ((prenom == null ? "" : prenom + " ") + (nom == null ? "" : nom)).trim();
        return new CompteG1(uid, statut == null ? "ACTIF" : statut, Set.copyOf(roles), nomAffiche);
    }

    private static String texte(JsonNode n, String champ) {
        JsonNode v = n.get(champ);
        return v == null || v.isNull() ? null : v.asText();
    }

    private <T> T avecUneNouvelleTentative(Supplier<T> appel) {
        RuntimeException derniere = null;
        for (int essai = 0; essai < 2; essai++) {
            try {
                return appel.get();
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                    throw e;
                }
                if (e.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                    jetons.invaliderCache();
                }
                derniere = e;
            } catch (JetonSystemeIndisponibleException | RestClientException e) {
                derniere = e;
            }
        }
        log.warn("G1 n'a pas répondu à la lecture d'un compte : {}", derniere.getClass().getSimpleName());
        throw new ApiException(CodeErreur.IDENTITE_INDISPONIBLE,
                "Le service d'identité (G1) ne répond pas : impossible de vérifier le compte. Réessayez plus tard.");
    }

    private String base() {
        return proprietes.services().identityBaseUrl().replaceAll("/+$", "");
    }
}
