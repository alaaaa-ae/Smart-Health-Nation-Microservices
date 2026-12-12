# Statistiques de supervision G5

`GET /api/v1/discharge/stats` expose les indicateurs agrégés de G5 au Hub, sous le préfixe habituel de l'API Discharge. L'appel exige un JWT G1 valide avec le scope de service `stats.read`. Le contrôleur n'émet aucun identifiant patient ou dossier.

## Indicateurs exposés

- `sorties_medicales` : compteurs prepares en attente d'ack Kafka, diffuses (statut `PUBLISHED`) apres ack, et en attente avant publication. La categorie diffusee ne signifie pas enregistree dans le DPI G4.
- `dossiers_par_etablissement` : nombre de workflows par code d'établissement.

L'enveloppe et les codes suivent le document `SUPERVISION-STATS-API.md`. Les compteurs sont calculés à la demande depuis la base G5 et horodatés à chaque réponse.

## Indicateurs non exposés

G5 n'a pas de donnée fiable correspondant à `documents_partages` (un ack Kafka confirme uniquement le dépôt au broker, pas le partage ou le traitement par un autre groupe). Le lien Scribe ne prouve pas qu'un compte rendu a été généré par IA ni ne fournit une agrégation fiable par statut. Ces éléments sont omis selon la règle du contrat, au lieu d'envoyer des nombres approximatifs.

Exemple de réponse fictive : [doc/payloads/hospitalier-stats.example.json](doc/payloads/hospitalier-stats.example.json).
