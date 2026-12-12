package ma.smarthealth.g5.discharge.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.Map;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Documentation only; authentication and authorization remain in the security and service layers. */
@Configuration(proxyBeanMethods = false)
public class OpenApiDocumentation {
    private static final Map<String, String> OPERATIONS = Map.ofEntries(
        Map.entry("GET /api/v1/discharge/stats", "Exposer les statistiques agrégées de G5 au Hub"),
        Map.entry("POST /api/v1/discharge", "Créer un workflow pour un séjour éligible"),
        Map.entry("GET /api/v1/discharge/{id}", "Consulter un dossier et ses étapes"),
        Map.entry("GET /api/v1/discharge/{id}/context", "Consulter le contexte patient et séjour via le DPI"),
        Map.entry("GET /api/v1/discharge/my", "Lister les dossiers du médecin"),
        Map.entry("GET /api/v1/discharge/my/summary", "Lister les dossiers avec synthèse de progression"),
        Map.entry("GET /api/v1/discharge/my/tracking", "Rechercher et filtrer les dossiers et statistiques"),
        Map.entry("GET /api/v1/discharge/{id}/tracking", "Consulter les métadonnées administratives"),
        Map.entry("GET /api/v1/discharge/{id}/checklist", "Évaluer les prérequis et blocages"),
        Map.entry("GET /api/v1/discharge/{id}/report", "Consulter le compte rendu"),
        Map.entry("PUT /api/v1/discharge/{id}/report", "Enregistrer le brouillon du compte rendu"),
        Map.entry("POST /api/v1/discharge/{id}/report/complete", "Terminer le compte rendu"),
        Map.entry("GET /api/v1/discharge/{id}/prescription", "Consulter l'ordonnance"),
        Map.entry("PUT /api/v1/discharge/{id}/prescription", "Enregistrer le brouillon d'ordonnance"),
        Map.entry("POST /api/v1/discharge/{id}/prescription/complete", "Terminer l'ordonnance"),
        Map.entry("POST /api/v1/discharge/{id}/prescription/not-applicable", "Justifier l'absence d'ordonnance"),
        Map.entry("GET /api/v1/discharge/{id}/instructions", "Consulter les consignes et le suivi"),
        Map.entry("PUT /api/v1/discharge/{id}/instructions", "Enregistrer les consignes et le suivi"),
        Map.entry("POST /api/v1/discharge/{id}/instructions/complete", "Terminer les consignes"),
        Map.entry("POST /api/v1/discharge/{id}/validate", "Valider médicalement la sortie"),
        Map.entry("GET /api/v1/discharge/{id}/decision/draft", "Consulter le brouillon des informations médicales complémentaires"),
        Map.entry("PUT /api/v1/discharge/{id}/decision/draft", "Enregistrer le brouillon des informations médicales complémentaires"),
        Map.entry("GET /api/v1/discharge/{id}/decision", "Consulter la décision médicale"),
        Map.entry("POST /api/v1/discharge/{id}/final-bundle", "Préparer et conserver le Bundle FHIR final après le départ"),
        Map.entry("GET /api/v1/discharge/{id}/final-bundle", "Relire le Bundle FHIR final préparé"),
        Map.entry("GET /api/reception/patients/{ins}", "Rechercher un patient dans l'établissement actif"),
        Map.entry("GET /api/reception/patients/{ins}/encounters", "Lister les séjours dans l'établissement actif"),
        Map.entry("POST /api/reception/encounters", "Créer un séjour via l'adaptateur DPI"),
        Map.entry("GET /api/reception/discharges", "Lister les sorties de l'établissement actif"),
        Map.entry("GET /api/reception/discharges/{id}", "Consulter le dossier administratif"),
        Map.entry("POST /api/reception/discharges/{id}/confirm-departure", "Confirmer le départ dans G5 après validation médicale et facturation"),
        Map.entry("GET /api/reception/invoices", "Lister les factures de l'établissement actif"),
        Map.entry("GET /api/reception/invoices/{invoiceId}", "Consulter une facture"),
        Map.entry("GET /api/reception/invoices/{invoiceId}/pdf", "Télécharger une facture PDF"),
        Map.entry("POST /api/reception/discharges/{id}/invoice", "Créer ou retrouver la facture d'une sortie"),
        Map.entry("GET /api/reception/discharges/{id}/invoice", "Consulter la facture d'une sortie"),
        Map.entry("GET /api/reception/discharges/{id}/invoice/pdf", "Télécharger la facture PDF d'une sortie")
    );

    @Bean
    OpenApiCustomizer dischargeOpenApi() {
        return api -> {
            api.setInfo(new Info().title("G5 — Sortie hospitalière P3/P4").version("1.0")
                .description("API interne G5. Les contrats G4 et la facturation réelle restent à confirmer ; voir API_REFERENCE.md."));
            if (api.getComponents() == null) api.setComponents(new Components());
            api.getComponents().addSecuritySchemes("g1Bearer", new SecurityScheme()
                .type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"));
            if (api.getPaths() == null) return;
            api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, op) -> {
                String key = method.name() + " " + path;
                String summary = OPERATIONS.get(key);
                if (summary == null) return;
                boolean stats = path.equals("/api/v1/discharge/stats");
                boolean doctor = path.startsWith("/api/v1/discharge");
                op.setSummary(summary);
                op.setTags(java.util.List.of(stats ? "Supervision — Hub" : doctor ? "P3 — Médecin" : "P4 — Réception"));
                op.setSecurity(java.util.List.of(new SecurityRequirement().addList("g1Bearer")));
                String description = doctor
                    ? "Rôle MEDECIN ; établissement actif et INPE du dossier doivent correspondre au JWT. "
                    : "Rôle RECEPTIONNISTE ; accès limité à l'établissement actif du JWT. ";
                if (stats) description = "Jeton de service émis par G1, scope stats.read obligatoire ; renvoie uniquement des agrégats et aucune donnée patient. Les éléments non calculables de manière fiable sont omis. ";
                if (path.equals("/api/v1/discharge/my/tracking")) description += "Dates de création UTC inclusives, tri createdAt/id ; recherche nom et service dépend du DPI. Les statistiques précèdent le filtre de statut. ";
                if (path.contains("/report") || path.contains("/prescription") || path.contains("/instructions") || path.endsWith("/validate") || path.endsWith("/decision"))
                    description += "Stockage documentaire et validation uniquement en profil local ; aucune publication G4 réelle n'est annoncée. ";
                if (path.endsWith("/confirm-departure")) description += "Exige une validation médicale et une facture générée valide. Le départ, sa date et son auteur sont enregistrés dans G5 ; le statut passe à WAITING_PUBLICATION. La reprise outbox publie le Bundle et PUBLISHED signifie uniquement que Kafka a acquitté sa diffusion, sans confirmer un enregistrement dans le DPI G4. ";
                if (path.endsWith("/final-bundle")) description += "Réservé au médecin du dossier après DEPARTURE_CONFIRMED_G5, validation médicale et facture. Lit le Patient/Encounter et le Bundle $everything G4 sans écriture, compose et conserve le Bundle dans G5 puis crée une intention outbox. PREPARED signifie préparé localement ; PUBLISHED est défini uniquement après ack broker et ne prouve pas un traitement ou enregistrement G4. ";
                if (path.endsWith("/invoice")) description += "Facturation de démonstration ; le statut facture GENERATED est distinct du statut workflow CREATED. ";
                op.setDescription(description + "Les erreurs dépendent de l'opération et du profil ; voir API_REFERENCE.md.");
                var responses = op.getResponses();
                responses.addApiResponse("401", new ApiResponse().description("Authentification absente ou JWT invalide."));
                responses.addApiResponse("403", new ApiResponse().description("Rôle, établissement ou accès au dossier refusé."));
                if (path.contains("{id}") || path.contains("{invoiceId}") || path.contains("{ins}")) responses.addApiResponse("404", new ApiResponse().description("Ressource introuvable lorsque l'opération distingue cette situation."));
                if (!method.name().equals("GET") || path.endsWith("/tracking") || path.endsWith("/my") || path.endsWith("/summary")) responses.addApiResponse("400", new ApiResponse().description("Requête ou paramètres invalides, ou données médicales incomplètes."));
                boolean document = path.contains("/report") || path.contains("/prescription") || path.contains("/instructions");
                if (!method.name().equals("GET") && (document || path.endsWith("/validate") || path.endsWith("/confirm-departure") || key.equals("POST /api/v1/discharge")))
                    responses.addApiResponse("409", new ApiResponse().description("Conflit d'état, dossier existant ou modification verrouillée."));
                if (path.endsWith("/confirm-departure") || key.equals("POST /api/reception/discharges/{id}/invoice") || key.equals("POST /api/v1/discharge"))
                    responses.addApiResponse("422", new ApiResponse().description("Conditions métier ou statut non satisfaits."));
                if (path.endsWith("/final-bundle")) {
                    responses.addApiResponse("409", new ApiResponse().description("Le départ n'est pas confirmé ou le dossier ne remplit pas les prérequis."));
                    responses.addApiResponse("422", new ApiResponse().description("Dossier G4 ou documents cliniques incomplets."));
                    responses.addApiResponse("502", new ApiResponse().description("Réponse G4 invalide."));
                    responses.addApiResponse("503", new ApiResponse().description("G4 indisponible."));
                }
                if (document || path.endsWith("/validate") || path.endsWith("/decision") || path.endsWith("/context") || path.endsWith("/my/tracking") || path.contains("/patients/") || key.equals("POST /api/v1/discharge"))
                    responses.addApiResponse("503", new ApiResponse().description("DPI ou stockage nécessaire indisponible ; la disponibilité dépend du profil."));
                if (key.equals("POST /api/reception/encounters")) responses.addApiResponse("501", new ApiResponse().description("Création du séjour non confirmée sur l'adaptateur HTTP G4."));
                if (path.endsWith("/context") || key.equals("POST /api/v1/discharge")) responses.addApiResponse("502", new ApiResponse().description("Réponse DPI invalide."));
                if (path.endsWith("/pdf")) {
                    var ok = responses.get("200");
                    if (ok == null) { ok = new ApiResponse().description("Facture PDF"); responses.addApiResponse("200", ok); }
                    ok.setContent(new Content().addMediaType("application/pdf", new MediaType().schema(new Schema<String>().type("string").format("binary"))));
                }
            }));
        };
    }
}
