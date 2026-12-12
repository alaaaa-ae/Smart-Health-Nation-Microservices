# Surveillance sanitaire : détection des anomalies

## Besoin couvert

- Le service repère, à partir des données collectées, des **écarts statistiques** qui méritent l'attention de l'administration pharmacie.
- Un signal **n'est pas une épidémie confirmée** ni une alerte. Un administrateur l'examine, puis il le **classe sans suite** ou le **transmet** au module d'alertes (membre 4), qui décide d'une alerte avec validation humaine.
- Rien n'est publié automatiquement, ni aux citoyens ni aux autorités.
- Les signaux ne contiennent aucune donnée patient : uniquement des agrégats par région, classe thérapeutique ou médicament.

## Modules

- `config/SurveillanceSettings` : seuils réglables (`pharmacy.surveillance.*`).
- `service/AnomalyDetector` : calcul statistique pur, testé sans base de données.
- `service/SanitarySurveillanceService` : les trois règles, la tâche planifiée et la revue des signaux.
- `repository/SanitarySignalRepository` : agrégats lus par les règles et persistance des signaux.
- `controller/SurveillanceController` : API d'administration.
- `db/migration/V21__sanitary_signals.sql` : table `sanitary_signal`.
- Front : `frontend/src/features/collecte/pages/SignalsPage.jsx` (`/admin/surveillance/signaux`).

## Règles de détection

Le **jour de référence** est la veille, à l'heure du Maroc (`Africa/Casablanca`). Les règles portent sur les 7 jours qui se terminent ce jour-là.

| Type | Règle | Valeurs enregistrées |
| --- | --- | --- |
| `SALES_SPIKE` | Pour chaque région et classe thérapeutique, on compare les ventes de la semaine (lots `ACCEPTED`) aux 8 semaines précédentes. Il y a signal si `z = (observé − moyenne) / écart-type ≥ 3` **et** `observé ≥ 1,5 × moyenne`. | observé = boîtes de la semaine, attendu = moyenne, score = z |
| `SHORTAGE_CLUSTER` | Au moins 5 officines d'une même région ont un signalement de rupture actif (`REPORTED`) du même médicament, créé dans les 7 derniers jours. | observé = nombre d'officines, attendu = seuil, score = observé / seuil |
| `MISSING_REPORTS` | Dans une région, la part des officines sentinelles qui ont envoyé un lot accepté est inférieure à 50 % le jour de référence **et** la veille. | observé = participation la plus basse (%), attendu = seuil, score = écart / 100 |

Pour limiter les faux positifs, `SALES_SPIKE` ne produit aucun signal dans trois cas :

- moins de 4 semaines d'historique avec des ventes ;
- un historique sans variation (écart-type nul) ;
- une hausse qui ne dépasse pas le ratio minimal.

### Paramètres (`application.yml`)

| Propriété | Défaut | Variable d'environnement |
| --- | --- | --- |
| `pharmacy.surveillance.cron` | `0 30 2 * * *` (chaque nuit à 02:30) | `PHARMACY_SURVEILLANCE_CRON` |
| `pharmacy.surveillance.spike-z-threshold` | `3.0` | `PHARMACY_SURVEILLANCE_SPIKE_Z` |
| `pharmacy.surveillance.spike-min-ratio` | `1.5` | `PHARMACY_SURVEILLANCE_SPIKE_RATIO` |
| `pharmacy.surveillance.history-weeks` | `8` | |
| `pharmacy.surveillance.min-history-weeks` | `4` | |
| `pharmacy.surveillance.shortage-cluster-min-offices` | `5` | `PHARMACY_SURVEILLANCE_SHORTAGE_MIN_OFFICES` |
| `pharmacy.surveillance.participation-threshold-percent` | `50` | |

## Relance sans doublon

La détection tourne chaque nuit, et l'administrateur peut aussi la lancer à la main. Un signal n'est pas recréé si un signal du même type, de la même région et du même objet couvre déjà une période qui chevauche la nouvelle. Un index unique sur `(type, région, objet, début de période)` protège aussi contre les exécutions concurrentes.

## Cycle de vie d'un signal

```
NEW ──► ESCALATED   (transmis au module d'alertes, commentaire facultatif)
   └──► DISMISSED   (classé sans suite, motif obligatoire)
```

Un signal ne peut être examiné qu'une fois : une seconde décision renvoie `409`. L'auteur (`uid` du jeton), la date et le motif sont conservés.

**Lien avec le membre 4 :** un signal `ESCALATED` est le point d'entrée d'une alerte. Le module d'alertes reprend l'`id` du signal comme source. L'appel direct vers son service sera branché quand son API existera.

## API

Toutes les routes exigent un JWT avec le rôle `ADMIN_PHARMACIE`.

| Méthode | Chemin | Effet |
| --- | --- | --- |
| GET | `/api/v1/sentinel/surveillance/signals?status=NEW&region=CASABLANCA-SETTAT&limit=100` | Liste, signaux les plus récents en premier |
| GET | `/api/v1/sentinel/surveillance/signals/{id}` | Détail d'un signal |
| POST | `/api/v1/sentinel/surveillance/signals/{id}/dismiss` | Corps `{"note": "motif"}`, motif obligatoire |
| POST | `/api/v1/sentinel/surveillance/signals/{id}/escalate` | Corps `{"note": "commentaire"}`, commentaire facultatif |
| POST | `/api/v1/sentinel/surveillance/run` | Lance la détection, renvoie `{referenceDay, candidates, created}` |

## Démonstration

Après chargement de `dev/seed-demo-surveillance.sql` (voir `SALES-COLLECTION.md`), le bouton « Lancer la détection » produit les trois types de signaux :

- `SALES_SPIKE` : antibiotiques en Casablanca-Settat ;
- `SHORTAGE_CLUSTER` : amoxicilline `J01CA04`, 5 officines de Casablanca ;
- `MISSING_REPORTS` : Fès-Meknès, aucun envoi depuis deux jours.

Une seconde exécution renvoie `created: 0`.
