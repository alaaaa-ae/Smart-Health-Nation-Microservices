
# Démarrage local G5

Configuration de développement avec données fictives uniquement : portail P1/P2 sur 8013, sorties P3/P4 sur 8014 avec H2 en mémoire, Medical Scribe sur 8015. Aucun service G1 ou G4 réel n'est nécessaire. Les données H2 disparaissent à l'arrêt du service de sortie.

Prérequis : Java 21, Maven, Node.js, npm et client `mysql` dans le PATH, MySQL accessible localement et accès aux dépôts de dépendances. Depuis la racine du dépôt, préparer une base locale **neuve** avec un compte MySQL autorisé à créer les bases :

```powershell
Get-Content -Raw .\ms-health-data-exchange\p1-portal\sql\local-g5-setup.sql | mysql -u root -p
```

Le script crée `exchange_db` et ses tables à partir du schéma officiel et crée une base `scribe_db` vide. Le premier démarrage de Medical Scribe applique ses migrations Flyway. Ne pas utiliser une base Scribe existante sans historique Flyway : elle doit d'abord être examinée ; ce script ne la vide ni ne la répare. Le compte applicatif doit disposer des droits requis sur les deux bases, notamment pour les migrations Scribe. Le schéma officiel et la propriété des factures ne sont pas modifiés.

Construire une fois les composants Scribe pour le portail, puis recommencer après tout `mvn clean` du portail :

```powershell
npm.cmd install --prefix .\ms-medical-scribe\target\local-preview --no-audit --no-fund --package-lock=false react react-dom esbuild
node .\ms-medical-scribe\frontend-integration\build-portal.cjs
```

Dans trois consoles PowerShell ouvertes à la racine du dépôt, utiliser la même valeur locale pour `APP_AUTH_MOCK_SECRET`, d'au moins 32 caractères, et remplacer les identifiants MySQL :

```powershell
# Console 1 : sorties, H2 local, port 8014
$env:APP_AUTH_MOCK_SECRET = 'secret-local-fictif-a-remplacer-32-caracteres'
mvn -f .\ms-hospital-discharge\pom.xml '-Dspring-boot.run.profiles=local' spring-boot:run
```

```powershell
# Console 2 : portail et partage, port 8013
$env:APP_AUTH_MOCK_SECRET = 'secret-local-fictif-a-remplacer-32-caracteres'
$env:APP_AUTH_MODE = 'mock'
$env:APP_G4_MODE = 'mock'
$env:DATABASE_URL = 'jdbc:mysql://localhost:3306/exchange_db?useUnicode=true&serverTimezone=UTC'
$env:DATABASE_USERNAME = 'VOTRE_UTILISATEUR_MYSQL'
$env:DATABASE_PASSWORD = 'VOTRE_MOT_DE_PASSE_MYSQL'
$env:DISCHARGE_BASE_URL = 'http://127.0.0.1:8014'
$env:SCRIBE_BASE_URL = 'http://127.0.0.1:8015'
mvn -f .\ms-health-data-exchange\p1-portal\pom.xml '-Dspring-boot.run.profiles=local' spring-boot:run
```

```powershell
# Console 3 : Medical Scribe, port 8015
$env:SCRIBE_DB_URL = 'jdbc:mysql://localhost:3306/scribe_db?useUnicode=true&serverTimezone=UTC'
$env:SCRIBE_DB_USER = 'VOTRE_UTILISATEUR_MYSQL'
$env:SCRIBE_DB_PASSWORD = 'VOTRE_MOT_DE_PASSE_MYSQL'
$env:SCRIBE_EXCHANGE_ENABLED = 'true'
$env:HEALTH_DATA_EXCHANGE_URL = 'http://127.0.0.1:8013'
$env:SCRIBE_AI_MODE = 'mock'
mvn -f .\ms-medical-scribe\pom.xml '-Dspring-boot.run.profiles=local' spring-boot:run
```

La connexion commune est `http://127.0.0.1:8013/` : choisir `doctor-demo` (INPE `INPE-DEMO-001`) ou `receptionist-demo` ; établissement commun `HOSPITAL-RABAT`. Patient fictif `INS-DEMO-001`, hospitalisation `encounter-fhir-demo-501` ; `INS-DEMO-002` est également disponible. Le médecin a aussi une affectation à Casablanca. Dans le dossier patient, ouvrir une rencontre pour accéder à Medical Scribe. L'ancien aperçu statique redirige vers ce portail ; il ne remplace pas les services.

Medical Scribe en mode mock et le DPI local utilisent des simulations ; une publication simulée ne constitue pas une publication dans un DPI réel. Les pages réception P4 utilisent le relais authentifié `/api/reception/**`. Les séjours créés dans le catalogue fictif local sont accessibles au médecin affecté et au même établissement ; ce catalogue reste en mémoire et disparaît au redémarrage du service de sortie. Son endpoint est interne au profil local et ne constitue pas un contrat G4.
