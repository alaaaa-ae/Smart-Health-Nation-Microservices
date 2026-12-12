# ms-health-data-exchange

Medical Scribe est intégré à l'espace médecin existant : voir [configuration, compilation et lancement](p1-portal/INTEGRATION-MEDICAL-SCRIBE.md). L'interface reste servie par ce service sur 8013 et les traitements IA sont exécutés par Medical Scribe sur 8015.

| Information | Valeur |
| :--- | :--- |
| Service Name | `ms-health-data-exchange` |
| Groupe | G5 — Interopérabilité & Parcours Hospitalier |
| Rôle fonctionnel | Plateforme d'interopérabilité interhospitalière FHIR R4, fédération des documents cliniques, consentements granulaires et traçabilité. |
| IP Proxmox | `192.168.1.15` |
| Port | `8013` |
| Route API Gateway | `/fhir/v1/exchange/**` |

Le module [`p1-portal/`](p1-portal/) contient P1 (espace patient) et P2 (demandes de partage persistées dans `exchange_db`), l'adaptateur mock G4 par défaut et l'adaptateur HTTP FHIR R4 configurable selon les routes documentées dans `DPI_Reference.md`. Il est lancé comme `ms-health-data-exchange` sur le port `8013`.

## État actuel G5 (décembre 2026)

Le portail G5 (8013) regroupe les trois services G5, en mode réel G1 OIDC et G4 FHIR (aucun mode mock nécessaire) :

| Service | Port | Rôle | Stockage |
| :--- | :--- | :--- | :--- |
| Portail + Health Data Exchange | 8013 | Connexion G1, dossier G4, demandes interhospitalières, consentement patient par e-mail, consultation du document, audit | MySQL `exchange_db` |
| AI Medical Scribe | 8015 | Dictée, génération IA (Groq) sur données fictives, validation, réouverture des comptes rendus | MySQL `scribe_db` |
| Hospital Discharge | 8014 | Préparation de sortie, validation médicale, facture réceptionniste, départ, Bundle FHIR final | MySQL `discharge_db` + outbox Kafka |

Intégrations :

- **G1** (`ms-identite-ins`, 8001) : OIDC code + PKCE, JWT (`roles`, `inpe`, `etablissements`, `etablissement_actif`). Les rôles `MEDECIN` et `RECEPTIONNISTE` et l'établissement actif viennent du jeton.
- **G4** (`ms-mdp-clinique`, 8012) : lecture Patient/Encounter/DocumentReference et fichiers (MinIO) avec le jeton de l'utilisateur. G5 n'écrit pas dans G4 par HTTP.
- **Kafka** : Discharge publie le Bundle final sur `g5.discharge.finalized` (outbox, `eventId` UUID persistant, retries). La version actuelle de G4 consomme ce topic, déduplique par `eventId`, intègre Patient/Encounter/DocumentReference et applique le statut `finished` de l'Encounter ; les messages refusés vont dans `g5.discharge.finalized.dlq`.
- **Mailpit** (8025, SMTP 1025) : réception locale des e-mails de consentement.

Exchange : sources configurées par `APP_EXCHANGE_HOSPITAL_IDS` (le script local propose `CHU-RAB-01,HOP-RAB-02`) ; l'établissement actif du médecin est retiré des sources. Une demande autorisée bloque un doublon pendant son autorisation (1 h), puis expire ; toute nouvelle demande exige un nouveau consentement. G4 contrôle le rôle à la lecture des fichiers ; le consentement est appliqué par G5.

Lancement local et données de démonstration : [p1-portal/demo/G5_REPRODUCTION.md](p1-portal/demo/G5_REPRODUCTION.md). Les comptes G1, les séjours G4 et les identifiants locaux ne sont pas dans Git : chaque poste les crée.
