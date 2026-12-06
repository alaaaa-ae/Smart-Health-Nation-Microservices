# Dispensation pharmacie — intégration avec le DPI S4

Cette implémentation suit la référence DPI S4 v2.3 du 3 décembre 2026, sections 4.1 à 4.3. Le backend de Sentinel coordonne G1 pour l’identité et la facturation, et S4 pour la prescription et la délivrance.

## Flux à valider en équipe

| # | Acteur et action | Condition pour continuer |
|---|---|---|
| 1 | Le pharmacien se connecte auprès de G1. Sentinel contrôle le JWT, le rôle `PHARMACIEN`, le `uid`, l’INPE et le rattachement à l’officine. | Pharmacien autorisé dans l’officine. |
| 2 | Le pharmacien saisit la CIN du patient. Un éventuel scan remplit le même champ. Sentinel appelle G1 en REST. | Identité unique. Le statut AMO est communiqué au pharmacien. Si l’identité est introuvable ou ambiguë, l’identification doit être résolue avant de poursuivre. |
| 3 | Sentinel lit la prescription active chez S4 en REST FHIR. Le pharmacien vérifie le médicament et saisit la quantité effectivement délivrée. | Prescription active pour le patient, quantité remise valide. |
| 4 | Le pharmacien confirme. Sentinel revérifie les droits auprès de G1, puis enregistre la transaction technique locale. | Identité confirmée. Si les droits sont fermés, la délivrance continue hors AMO. |
| 5 | Sentinel soumet la délivrance au DPI par `POST MedicationDispense`. | Réponse S4 HTTP 200 ou 201. En cas de refus ou de résultat incertain, aucune FSE. |
| 6 | Si les droits sont ouverts, Sentinel envoie la FSE à G1. Sinon le statut est `HORS_AMO`. | En cas de panne de facturation après une écriture DPI confirmée, la reprise cible la FSE seule. |

## Parcours implémenté

| Étape | Appel sortant de Sentinel | Résultat |
|---|---|---|
| Identification | `POST /api/v1/ins/match` chez G1 avec la CNIE | Contexte créé dès que le patient est identifié, avec le statut des droits AMO. Une identité ambiguë renvoie HTTP 422. |
| Lecture | `GET /fhir/v1/mdp/fhir/MedicationRequest?patient={ins}&status=active` chez S4 | Sentinel sélectionne la `MedicationRequest.id` demandée dans le Bundle et renvoie uniquement sa ligne utile. |
| Confirmation du pharmacien | Nouvelle vérification des droits G1, puis `POST /fhir/v1/mdp/fhir/MedicationDispense` chez S4 | Création FHIR liée à la prescription d’origine. La délivrance est enregistrée même si les droits AMO sont fermés. |
| Facturation | `POST /api/v1/fse/pharmacy` chez G1 | Sentinel envoie la FSE uniquement si les droits sont ouverts et après une réponse DPI HTTP 200 ou 201. G1 calcule le remboursement. |

Le JWT de G1 doit contenir `PHARMACIEN` dans `roles`, ainsi que `uid` et `inpe`. L’officine est rattachée au `uid` côté serveur. L’INS vit dans un contexte mémoire temporaire de dix minutes. L’API Sentinel renvoie un identifiant de contexte. PostgreSQL conserve l’état technique et les identifiants opérateur/officine, sans INS ni CNIE.

Le DPI exprime le médicament en DCI et dosage, avec un ATC optionnel. Sentinel reprend le `medicationCodeableConcept` pour le POST FHIR. Pour G1, une correspondance côté serveur associe le libellé exact à un code produit facturable, avec un prix unitaire configuré. Tant que le référentiel du Membre 1 n’est pas raccordé, ces deux valeurs doivent être configurées. Une correspondance ou un prix manquant met uniquement la facturation AMO à reprendre. Une délivrance hors AMO ne requiert aucune de ces données.

| Situation | Écriture DPI | Facturation AMO |
|---|---|---|
| Médicament remis, droits ouverts | Oui | FSE après confirmation du DPI |
| Médicament remis, droits fermés | Oui | Aucune FSE, statut `HORS_AMO` |
| Médicament non remis | Aucune | Aucune |

## Routes de Sentinel

Le contrôle actuel vérifie la quantité saisie par rapport à la prescription. Le contrôle du stock réel sera raccordé au module du Membre 1 avant la remise au patient. Les [exemples REST](README-INTEGRATION-DPI.md) regroupent les URL et les requêtes destinées à G1 et G4.

Préfixe `/api/v1/sentinel/dispensation`.

1. `POST /identification` avec `{"cnie":"..."}`. Récupérer `contextId` et lire `droitsOuverts` pour déterminer si la délivrance relève de l’AMO.
2. `GET /{contextId}/prescription?reference=ORD-2026-00318`. La référence est le `MedicationRequest.id` attribué par S4.
3. `POST /confirm` après validation explicite du pharmacien. Conserver l’UUID généré pour cette opération.

```json
{
  "dispensationId": "40a97a7a-482b-4d83-89a4-2bb2cd69305c",
  "contextId": "UUID_RENVOYE_PAR_IDENTIFICATION",
  "prescriptionRef": "ORD-2026-00318",
  "lines": [{"lineRef": "ORD-2026-00318", "quantity": 1}]
}
```

4. `GET /{dispensationId}` pour lire séparément `dpi` et `facturation`.

Une confirmation couvre une seule `MedicationRequest`, car S4 représente chaque prescription de médicament par sa propre ressource. Le service vérifie la quantité maximale lorsqu’elle figure dans la prescription. Seule la première page du Bundle est exploitée. Si la prescription demandée manque et que le DPI indique une page suivante, l’API signale explicitement le résultat incomplet.

## Écriture et reprise

Le `MedicationDispense` contient `status=completed`, le médicament FHIR, la référence interne `Patient/…` retournée par S4, `authorizingPrescription`, le pharmacien, l’officine, la date de remise et la quantité réelle. Le code UCUM est repris lorsqu’il est présent. Chaque écriture utilise un `identifier` stable dérivé de l’UUID et un en-tête `If-None-Exist` pour demander une création conditionnelle.

- **DPI enregistré** (`ENREGISTREE`) — La facturation peut démarrer. Une reprise n’envoie que la FSE si l’écriture est déjà confirmée localement.
- **DPI incertain** (`INCERTAINE`) — Aucune FSE. Réenvoyer la même confirmation avec le même UUID pour utiliser la même création conditionnelle.
- **DPI refusé** (`REFUSEE`) — Aucune FSE. Le service conserve le refus.
- **Ancienne transaction Kafka** (`LEGACY_A_VERIFIER`) — La migration la signale pour vérification avant tout nouvel envoi FHIR.

Une reprise utilise le contexte encore valide et le même contenu. Après expiration, réidentifier le même patient. Si S4 a déjà retiré la prescription des résultats actifs, une reprise après expiration peut nécessiter une réconciliation avec S4. Le résultat G1 en attente reflète la dernière réponse reçue. L’interface web métier reste à implémenter.

## Démo locale sans Kafka

Le Compose Sentinel démarre `pharmacy-api`, `pharmacy-web` et `pharmacy-db`. Pour préparer uniquement la base de G1 facturation, lancez `docker compose up -d postgres` depuis `ms-facturation-amo`. Pour la démo REST avec les simulateurs G1, démarrez ensuite l’application G1 facturation avec `SPRING_PROFILES_ACTIVE=dev`, `APP_STUBS_ENABLED=true` et `FACTURATION_KAFKA_ENABLED=false`. Son résultat AMO peut rester en attente en mode simulé.

Dans PowerShell, depuis `ms-pharmacy-sentinel`, copiez `.env.example` vers `.env`. Pour simuler S4, configurez dans `.env` :

```dotenv
SPRING_PROFILES_ACTIVE=dpi-demo
PHARMACY_DPI_URL=http://localhost:8004
PHARMACY_DEMO_PHARMACIST_UID=<uid_du_pharmacien_G1>
```

Démarrez séparément G1 identité et G1 facturation, puis lancez `docker compose up --build`. Utilisez l’ordonnance fictive `ORD-2026-00318` du patient de test `INS-MA-2026-77120345` avec droits ouverts. Le simulateur répond aux routes FHIR et déduplique en PostgreSQL. Avec S4 réel, désactivez le profil `dpi-demo` et fournissez son URL de base dans `PHARMACY_DPI_URL`. Les propriétés `pharmacy.dispensation.offices`, `pharmacy.dispensation.product-codes` et `pharmacy.dispensation.prices` peuvent être fournies à Compose via `SPRING_APPLICATION_JSON`.

## Points à confirmer pour l’intégration réelle

- **Avec S4** — La prise en charge de la création conditionnelle par `identifier` et de `If-None-Exist` est une hypothèse d’intégration. La référence v2.3 décrit le POST mais ne garantit pas cette extension du contrat. Confirmez aussi le mapping du pharmacien et de l’officine dans `performer` et la stratégie de rapprochement d’une écriture incertaine.
- **Avec G1 et le Membre 1** — Confirmer le code facturable associé à chaque médicament et le prix applicable. Valider l’acceptation de la référence S4 réelle dans la FSE. Le simulateur utilise une référence de type `ORD-…` pour correspondre à la démo G1.
