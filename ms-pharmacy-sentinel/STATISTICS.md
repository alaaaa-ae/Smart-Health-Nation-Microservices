# Statistiques et KPI : endpoint `/stats`

## Besoin couvert

- Le service publie ses indicateurs au format commun de la plateforme (`pharmacy-stats-v2`), comme l'endpoint `/stats` de G1. L'entrepôt de données et les tableaux de bord le lisent.
- L'administration pharmacie consulte les mêmes indicateurs dans `/admin/statistiques`.

## Modules

- `dto/StatsResponse` : structure de la réponse, copiée de G1.
- `repository/StatsRepository` : une requête SQL par indicateur, en lecture seule.
- `service/PharmacyStatsService` : périodes, pourcentages, régions et ordre du catalogue.
- `service/RegionLabels` : libellés des 12 régions (`CASABLANCA-SETTAT` → « Casablanca-Settat »).
- `controller/StatsController` : endpoint et règle d'accès.
- Contrat :
  - définition : `docs/stats-catalogue-v2.json` ;
  - exemple utilisé par le test de format : `src/test/resources/stats/pharmacy-stats-v2.json`.
- Front : `frontend/src/features/collecte/pages/StatisticsPage.jsx`. L'écran se construit à partir de la liste `elements` : un nouvel indicateur s'affiche sans modifier le front.

## Contrat

`GET /api/v1/sentinel/stats`

```json
{
  "source": "pharmacie",
  "genere_le": "2026-12-07T00:31:46Z",
  "elements": [
    { "code": "pharmacies_enregistrees", "libelle": "Pharmacies enregistrées", "affichage": "kpi",
      "donnees": { "valeur": 8, "unite": "nombre" } }
  ]
}
```

- **Les 21 codes sont toujours présents, dans l'ordre du catalogue**, même quand une valeur vaut 0.
- `affichage` vaut `kpi`, `barres`, `courbe` ou `tableau`.
- Les indicateurs par région listent toujours les 12 régions, à 0 quand il n'y a pas de données.

### Accès

Même règle que G1, avec en plus le rôle de l'administration pharmacie :

- scope `stats.read`, par exemple le client `entrepot-omop` en `client_credentials`. Ce jeton n'a ni `uid` ni `roles`, il n'est donc pas soumis au contrôle administrateur habituel ;
- ou rôle `ADMIN_PHARMACIE`, `SUPER_ADMIN` ou `SUPERVISION`.

Réponses : sans jeton **401**, jeton sans ces droits (par exemple `PHARMACIEN`) **403**.

## Périodes

Toutes les dates suivent l'heure du Maroc (`Africa/Casablanca`) :

- **jour de référence** : la veille ;
- **mois courant** : du 1er du mois à maintenant ;
- **dernier mois complet** : le mois civil précédent ;
- **évolutions** : les 6 derniers mois complets, à 0 quand il n'y a pas de données.

## Les 21 indicateurs

| # | Code | Calcul | Source |
| --- | --- | --- | --- |
| 1 | `pharmacies_enregistrees` | Nombre d'officines enregistrées | `pharmacy_office` |
| 2 | `pharmacies_sentinelles` | Officines actives inscrites au réseau | `sentinel_enrollment` |
| 3 | `pharmaciens_actifs` | Pharmaciens distincts ayant une affectation active | `pharmacist_assignment` |
| 4 | `pharmacies_par_region` | Officines par région | `pharmacy_office` |
| 5 | `taux_participation` | Sentinelles avec un lot `ACCEPTED` le jour de référence, rapportées aux sentinelles actives, × 100 (arrondi). Donne 0 si le réseau est vide | ventes |
| 6 | `medicaments_references` | Références actives du catalogue | `medication_catalog` |
| 7 | `disponibilite_medicaments` | Couples officine-médicament à stock positif, parmi ceux mis à jour depuis moins de 7 jours | `pharmacy_inventory` |
| 8 | `ruptures_par_region` | Signalements de rupture créés depuis le début du mois, par région | `shortage_report` |
| 9 | `medicaments_en_rupture` | Officines ayant une rupture active, par médicament (10 premiers) | `shortage_report` |
| 10 | `evolution_ruptures` | Signalements de rupture créés par mois | `shortage_report` |
| 11 | `ventes_par_region` | Boîtes vendues (lots acceptés) le dernier mois complet, par région | ventes |
| 12 | `consommation_par_classe` | Même chose, par classe thérapeutique : les 4 premières, le reste dans « Autres » | ventes + catalogue |
| 13 | `evolution_consommation` | Boîtes vendues par mois | ventes |
| 14 | `importations_par_statut` | Lots du jour de référence : Réussies / Rejetées / En attente | `sales_ingestion_batch` |
| 15 | `anomalies_detectees` | Signaux générés depuis le début du mois | `sanitary_signal` |
| 16 | `anomalies_par_region` | Même chose, par région | `sanitary_signal` |
| 17 | `alertes_actives` | **0 pour l'instant** : module d'alertes du membre 4 | à brancher |
| 18 | `alertes_par_statut` | **0 pour l'instant** | à brancher |
| 19 | `alertes_par_region` | **0 pour l'instant** | à brancher |
| 20 | `alertes_par_gravite` | **0 pour l'instant** | à brancher |
| 21 | `signalements_pharmacovigilance` | Déclarations d'effets indésirables depuis le début du mois | `pharmacovigilance_report` |

Les indicateurs 17 à 20 restent dans la réponse, à valeur 0, pour que le contrat soit complet. Quand le membre 4 aura créé sa table d'alertes, il suffira d'ajouter les requêtes dans `StatsRepository` et de remplacer les zéros dans `PharmacyStatsService`.

Les valeurs du fichier d'exemple fourni par l'administration sont fictives : elles ne sont jamais renvoyées par le service.

## Tests

`PharmacyStatsServiceTest` vérifie :

- l'ordre des 21 codes et leurs types d'affichage, comparés au fichier d'exemple ;
- le jour de référence et l'absence de division par zéro ;
- l'arrondi du taux de participation ;
- la présence des 12 régions ;
- la période du dernier mois complet ;
- le regroupement des petites classes dans « Autres ».

```powershell
mvn test
```

Utilisez `mvn` et non `.\mvnw.cmd` si le chemin du dépôt contient une apostrophe.
