# Catalogue des endpoints et fonctionnalités

Ce catalogue est destiné au RAG. Le chatbot doit respecter la colonne Statut.

## Citizen Layer — code actuel

| Endpoint | Méthode | Statut | Fonction |
|---|---:|---|---|
| /health | GET | IMPLEMENTÉ | Vérifier que le service est actif |
| /ready | GET | IMPLEMENTÉ | Vérifier que le service est prêt |
| /info | GET | IMPLEMENTÉ | Lire le nom, la version et l'environnement |
| /docs | GET | IMPLEMENTÉ | Documentation OpenAPI FastAPI |
| /api/v1/citizen/pharmacies | GET | SQUELETTE | Recherche publique ; retourne actuellement une liste vide en attendant Sentinel |
| /api/v1/citizen/medications | GET | SQUELETTE | Recherche publique ; catalogue à brancher |
| /api/v1/citizen/alerts | GET | SQUELETTE | Alertes publiques ; source validée à brancher |
| /api/v1/citizen/subscriptions | POST | IMPLEMENTÉ | Abonnement avec consentement (statut PENDING_VERIFICATION), stocké en mémoire ou PostgreSQL |
| /api/v1/citizen/subscriptions/{id} | DELETE | IMPLEMENTÉ | Retrait du consentement ; 404 si l'abonnement est inconnu |
| /api/v1/citizen/channels/sms | POST | IMPLEMENTÉ | Envoi SMS simulé ; destination validée mais non conservée |
| /api/v1/citizen/channels/notifications | POST | IMPLEMENTÉ | Notifications simulées vers les abonnements d'une province, filtrables par langue |
| /api/v1/citizen/assistant/chat | POST | IMPLEMENTÉ | RAG pgvector + Groq optionnel, repli local, refus hors périmètre et sources citées |
| /api/v1/citizen/assistant/sources | GET | IMPLEMENTÉ | Liste les documents indexés et approuvés utilisés par le RAG |

Le RAG n'indexe que les documents dont le statut figure dans `require_status` du manifest
(`APPROVED_CANDIDATE`, `VALIDATED_PUBLIC`) ; les documents `DESIGN` sont exclus.

Sources : [main.py](../../app/main.py), [routers.py](../../app/routers.py), [assistant_router.py](../../app/assistant_router.py), [notifications_router.py](../../app/notifications_router.py), [rag.py](../../app/ai/rag.py), [init.sql](../../db/init.sql).

## Pharmacy Sentinel — état réel

| Endpoint | Statut | Fonction |
|---|---|---|
| /api/v1/sentinel/pharmacies | NON IMPLÉMENTÉ | Le contrôleur existe mais n'expose actuellement aucune méthode |
| /api/v1/sentinel/** | ROUTE GATEWAY | Préfixe prévu par la Gateway, pas une preuve qu'un endpoint existe |

Sources : [PharmacyController.java](../../../ms-pharmacy-sentinel/src/main/java/ma/healthnation/pharmacy/controller/PharmacyController.java), [README Pharmacy Sentinel](../../../ms-pharmacy-sentinel/README.md).

## Endpoints cibles non disponibles

| Endpoint cible | Origine | Statut |
|---|---|---|
| /api/v1/sentinel/signalements | Conception G2 | À DÉVELOPPER |
| /api/v1/sentinel/pharmacies?province= | Conception G2 | À CONTRACTUALISER |
| /api/v1/citizen/alertes | Échange A2 | À CONTRACTUALISER |
| /api/v1/citizen/sessions | Spécification Citizen | À DÉVELOPPER |
| /api/v1/citizen/sessions/{id}/messages | Spécification Citizen | À DÉVELOPPER |
| /api/v1/citizen/alertes?province=&langue= | Spécification Citizen | À DÉVELOPPER |
| /api/v1/citizen/services | Proposition d'annuaire | PROPOSITION |
| /api/v1/citizen/auth/redirect | Portail et rôles G1 | À ALIGNER AVEC G1 |

Le chatbot doit dire « disponible » uniquement pour IMPLEMENTÉ. Pour SQUELETTE, PROTOTYPE ou À DÉVELOPPER, il doit dire que la fonctionnalité est prévue ou en cours.

