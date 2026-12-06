# Gestion des signalements de rupture

## Besoin couvert dans cette première tranche

- Un pharmacien authentifié peut signaler qu'une référence médicament est en stock faible ou indisponible dans son officine.
- Le signalement est attribué à l'officine depuis la configuration serveur déjà utilisée par le flux de dispensation. L'API n'accepte pas l'identifiant d'officine dans le corps de la requête.
- Les membres de la même officine peuvent consulter ses signalements actifs et historiques.
- Un pharmacien de cette officine peut marquer un signalement résolu lorsque le produit est de nouveau disponible.
- La création et la résolution sont conservées dans un historique technique.
- Un seul signalement actif est autorisé par officine et référence médicament.

Un signalement reflète une déclaration locale. Il ne constitue pas une confirmation nationale de rupture, une mesure calculée à partir du stock ou une alerte citoyenne publiée.

## Modules

- `entity`: disponibilité, état et modèle de persistance.
- `dto`: contrat HTTP d'entrée et de sortie.
- `repository`: persistance PostgreSQL avec `JdbcTemplate`.
- `service`: attribution à l'officine, règles métier et transitions d'état.
- `controller`: API REST protégée par le JWT de la plateforme.
- `db/migration/V4__shortage_reports.sql`: tables de signalement et d'audit.

## API locale

Préfixe : `/api/v1/sentinel/shortages`.

### Créer un signalement

`POST /api/v1/sentinel/shortages`

Requiert un JWT dont `roles` contient `PHARMACIEN`, ainsi que `uid` et `inpe`. L'officine est résolue côté serveur à partir du mapping déjà employé par la dispensation.

```json
{
  "medicationSystem": "<système-de-référence-validé>",
  "medicationCode": "<code-du-catalogue>",
  "availability": "OUT_OF_STOCK"
}
```

`availability` accepte `OUT_OF_STOCK` ou `LOW_STOCK`. Le couple système/code est opaque jusqu'au raccordement du catalogue de médicaments. Aucun nom commercial ni code officiel n'est inventé ici.

### Consulter et résoudre

- `GET /api/v1/sentinel/shortages?status=REPORTED&limit=50` — signalements de l'officine du pharmacien. `status` est facultatif ; `limit` va de 1 à 100.
- `GET /api/v1/sentinel/shortages/{id}` — consulter un signalement de la même officine.
- `POST /api/v1/sentinel/shortages/{id}/resolve` — résolution par un pharmacien de cette officine ; répéter la demande après résolution renvoie l'état existant.

Une officine ne peut pas lire ni résoudre les signalements d'une autre officine. Les réponses HTTP n'exposent ni l'identifiant interne du pharmacien ni son code d'officine.

## Contrats à valider avant l'étape suivante

1. **Référentiel médicament** — système et format des identifiants, règles de validation et éventuelle unité de stock. En attendant, l'API valide uniquement la présence et la longueur du système/code ; elle ne certifie pas la référence.
2. **Rattachement pharmacien/officine** — l'implémentation réutilise le mapping `pharmacy.dispensation.offices` déjà présent. Il est fourni par configuration et le profil de démonstration ; il faudra le remplacer ou le formaliser avec le registre des pharmacies avant une utilisation multi-officines réelle.
3. **Territoire** — aucun code région/province/commune n'est ajouté au signalement. Le registre pharmacie doit fournir l'association fiable entre code d'officine et territoire avant toute consolidation territoriale.
4. **Revue et confirmation** — le premier cycle n'a que `REPORTED` et `RESOLVED`. L'équipe IAM doit confirmer le rôle habilité à examiner, confirmer ou rejeter des signalements avant d'ajouter ces transitions. Aucun rôle d'autorité n'est supposé.
5. **Publication citoyenne** — le service citoyen n'a pas de contrat de consommation des signalements de rupture. Ne pas exposer directement les signalements comme alertes publiques ; convenir d'un contrat de publication après revue humaine.
6. **Stock automatique** — aucune intégration de logiciel de gestion d'officine n'est configurée. Les déclarations sont manuelles et ne représentent pas un stock temps réel garanti.

Ne pas inclure d'identifiant patient, de prescription, de CNIE ou d'INS dans cette API. Les migrations de ce module restent dans la base propre à `ms-pharmacy-sentinel`.
