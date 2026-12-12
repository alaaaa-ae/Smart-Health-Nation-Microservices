# Persistance Hospital Discharge (G5)

## MySQL

Le profil `mysql` utilise le driver MySQL et `spring.jpa.hibernate.ddl-auto=validate`. L'initialisation SQL automatique est désactivée ; le service ne crée ni ne migre le schéma au démarrage. Les identifiants viennent de `MYSQL_USER` et `MYSQL_PASSWORD`. `MYSQL_URL` peut remplacer l'URL construite avec `MYSQL_HOST`, `MYSQL_PORT` et `MYSQL_DB` ; l'URL par défaut configure la session JDBC en UTC.

Depuis le schema initial de `database/init/001-g5-schema.sql`, appliquer V1 a V5 dans l'ordre. Le snapshot local `sql/001_discharge_official_local.sql` contient deja les colonnes V2/V3 : appliquer V1, V4 puis V5. Le service ne lance aucune migration au demarrage. V5 ajoute les nouveaux statuts et conserve `WAITING_G4_SYNC` uniquement pour les anciennes lignes.

`DischargeStep.documentContent` stocke les brouillons, documents terminés et décisions comme JSON MySQL natif (`@JdbcTypeCode(SqlTypes.JSON)`). Les brouillons et décisions médicales validées occupent maintenant des clés distinctes dans l'enveloppe JSON ; le lecteur reconnaît aussi le format antérieur sous `content`. Les références Scribe restent des références/événements G5, le contenu source validé demeure sous la responsabilité du service Scribe.

`discharge_invoices` reproduit `DischargeInvoice` : numéro et workflow uniques, montants `DECIMAL(12,2)`, statut `GENERATED` et horodatage d'émission. `discharge_invoice_lines.invoice_id` porte la relation obligatoire vers la facture, avec suppression restreinte ; la relation `discharge_id` reste une référence scalaire comme dans l'entité actuelle. Ces tables conservent la facture de sortie G5 et ne changent pas le contrat de facturation partagé de G1.

`discharge_final_bundle_outbox` est ecrit atomiquement avec `discharge_workflows.final_bundle_json`. L'envoi est at-least-once ; `event_id` est la cle Kafka dedupliquee par les consommateurs. Apres ack broker, le relay marque l'outbox publiee et fait passer le workflow de `WAITING_PUBLICATION` a `PUBLISHED` dans la meme transaction. Ce statut ne confirme pas le traitement ni l'enregistrement dans le DPI G4.

## H2 local

Le profil `local` par défaut utilise H2 mémoire et `create-drop` : les données sont perdues à la fermeture. Le compose local G5 configure Hospital Discharge avec H2 fichier dans le volume `g5_discharge_data` et `ddl-auto=update`, ce qui vise la reprise après redémarrage du conteneur. H2 en mode MySQL n'est pas une validation de MySQL ; les tests MySQL dédiés utilisent un schéma migré et `ddl-auto=validate`.

## Vérification

`DischargeDurablePersistenceIntegrationTest` vérifie sous H2 les workflows, documents, brouillon/décision et facture après vidage du contexte JPA. `MySqlPersistenceRestartIntegrationTest` est un test opt-in : définir `G5_MYSQL_TEST_URL`, `G5_MYSQL_TEST_USER` et `G5_MYSQL_TEST_PASSWORD`. Il démarre deux contextes applicatifs successifs avec le profil `mysql` et `ddl-auto=validate`, écrit dans le premier et relit les enregistrements dans le second.
