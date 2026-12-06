# Catalogue des endpoints et fonctionnalités

Cette page inventorie les services du portail et indique, pour chacun, s'il est disponible aujourd'hui.

## Services du portail aujourd'hui

| Endpoint | Méthode | Statut | Fonction |
|---|---:|---|---|
| /health | GET | IMPLEMENTÉ | Vérifier que le service est actif |
| /ready | GET | IMPLEMENTÉ | Vérifier que le service est prêt |
| /info | GET | IMPLEMENTÉ | Lire le nom, la version et l'environnement |
| /docs | GET | IMPLEMENTÉ | Documentation OpenAPI FastAPI |
| /api/v1/citizen/pharmacies | GET | SQUELETTE | Recherche publique ; retourne actuellement une liste vide en attendant Sentinel |
| /api/v1/citizen/medications | GET | SQUELETTE | Recherche publique ; catalogue à brancher |
| /api/v1/citizen/alerts | GET | SQUELETTE | Alertes publiques ; source validée à brancher |
| /api/v1/citizen/subscriptions | POST | IMPLEMENTÉ | Abonnement avec consentement (statut ACTIVE dès l'enregistrement, tous canaux), stocké en mémoire ou PostgreSQL |
| /api/v1/citizen/subscriptions/{id} | DELETE | IMPLEMENTÉ | Retrait du consentement ; 404 si l'abonnement est inconnu |
| /api/v1/citizen/channels/sms | POST | IMPLEMENTÉ | Envoi SMS simulé ; destination validée mais non conservée |
| /api/v1/citizen/channels/notifications | POST | IMPLEMENTÉ | Notifications simulées vers les abonnements d'une province, filtrables par langue |
| /api/v1/citizen/assistant/chat | POST | IMPLEMENTÉ | RAG pgvector + Groq optionnel, repli local, refus hors périmètre et sources citées |
| /api/v1/citizen/assistant/sources | GET | IMPLEMENTÉ | Liste les documents indexés et approuvés utilisés par le RAG |

## Pharmacy Sentinel — état réel

| Endpoint | Statut | Fonction |
|---|---|---|
| /api/v1/sentinel/pharmacies | NON IMPLÉMENTÉ | Le contrôleur existe mais n'expose actuellement aucune méthode |
| /api/v1/sentinel/** | NON DISPONIBLE | Préfixe réservé à la passerelle ; aucun service n'est encore exposé |

## Endpoints cibles non disponibles

| Endpoint cible | Statut |
|---|---|
| /api/v1/sentinel/signalements | À DÉVELOPPER |
| /api/v1/sentinel/pharmacies?province= | À CONTRACTUALISER |
| /api/v1/citizen/alertes | À CONTRACTUALISER |
| /api/v1/citizen/sessions | À DÉVELOPPER |
| /api/v1/citizen/sessions/{id}/messages | À DÉVELOPPER |
| /api/v1/citizen/alertes?province=&langue= | À DÉVELOPPER |
| /api/v1/citizen/services | PROPOSITION |
| /api/v1/citizen/auth/redirect | À ALIGNER |
