# Base commune des entités

Ce document et les modèles sous `src/main/java/ma/healthnation/pharmacy/entity` servent de point de départ aux équipes. Les champs sont des propositions à valider avec les contrats des services concernés.

## Modèles déjà liés aux fonctions existantes

| Modèle | Usage actuel |
|---|---|
| `PharmacyEntity` | Base proposée pour le registre officine et son rattachement territorial. |
| `DispensationTransaction` | État technique local d'une délivrance et de sa publication DPI. |
| `DispensationBillingLine` | État technique de transmission de la FSE ; le calcul et la donnée métier de facturation restent chez G1. |
| `ShortageReportEntity` | Déclaration locale de disponibilité par une officine. |

## Modèles candidats à réutiliser ou adapter

| Modèle | Périmètre pressenti |
|---|---|
| `PharmacistReferenceEntity` | Profil G3 reliant le `uid` stable du compte G1 à une officine. |
| `MedicationEntity` | Référence système/code du catalogue médicament. |
| `InventoryEntity`, `InventoryMovementEntity` | Solde et mouvements de stock officine/médicament. |
| `MedicationAvailabilityEntity` | Observation de disponibilité, distincte d'un signalement manuel de rupture. |
| `SalesIngestionBatchEntity` | Enveloppe d'import idempotent des ventes. Les détails de ventes doivent rester dé-identifiés. |
| `SalesAggregateEntity` | Agrégat de ventes par territoire, médicament et période. |
| `ShortageConsolidationEntity` | Agrégat territorial calculé à partir des signalements. Ce n'est pas une confirmation officielle. |
| `PharmacovigilanceReportEntity` | Signalement protégé d'effet indésirable, sans identifiant patient direct. Le contrat et les accès sont à valider. |
| `SanitaryAlertEntity`, `AlertPublicationEntity` | Alerte revue en interne et état de sa publication externe. |
| `AuditEventEntity` | Trace technique minimale, sans jeton ni contenu clinique. |
| `NotificationDeliveryEntity` | État d'envoi vers un canal, avec destinataire référencé par son service propriétaire. |

## Frontières et éléments volontairement non dupliqués

- G1 gère les comptes et profils de base. Le JWT fournit `uid`, `email`, une liste `roles`, et `inpe` pour `PHARMACIEN`/`MEDECIN`. Utiliser `uid` comme clé étrangère ; ne pas utiliser l'e-mail comme identifiant et vérifier les rôles par appartenance à la liste.
- G1 ne stocke pas les données métier des comptes simples. Le profil pharmacien ne contient chez G1 que l'INPE ; l'affectation à l'officine relève de G3 et est représentée par `PharmacistReferenceEntity`. Ne pas recopier les rôles ni l'INPE si le JWT suffit au besoin.
- Créer un profil G3 seulement après création du compte G1 correspondant. L'INPE peut servir d'identifiant métier, mais les entités G3 utilisent `uid` pour le lien au compte.
- Pour toute donnée à portée établissement, utiliser `etablissement_actif` du JWT et vérifier qu'il figure dans `etablissements`. Ne pas accepter comme autorité un établissement fourni dans le corps de la requête.
- Transition actuelle : la dispensation et les signalements de rupture résolvent encore l'officine via `pharmacy.dispensation.offices` (configuration de démonstration). Remplacer ce mapping par le profil G3 persistant avant l'usage multi-officines ; les modèles candidats de ce document ne sont pas encore persistés.
- Le patient, son identification, l'ordonnance et les ressources cliniques restent chez les services propriétaires (IAM/DPI). Aucun modèle local ne stocke de CNIE, INS, identité patient ou copie de prescription.
- La facturation est gérée par G1 ; `DispensationBillingLine` ne conserve que l'état technique d'envoi nécessaire à la reprise.
- La sécurité, l'intégration, la configuration, les statistiques et l'analyse sont des préoccupations transverses. Elles ne justifient pas automatiquement une table dédiée ; utiliser les composants de configuration, d'intégration et d'observabilité existants.
- Les états textuels non normalisés et les champs de territoire, catalogue, unité et canal restent à aligner sur les contrats officiels avant toute migration.

## Niveau de persistance

Les nouveaux modèles candidats sont des records Java sans annotation JPA. Ils ne créent aucune table et ne changent pas le schéma PostgreSQL. Avant de les rendre persistants, l'équipe doit choisir les champs définitifs, les contraintes, les index, le propriétaire des données et la migration correspondante. Les entités déjà en production locale restent telles quelles.
