# Capacités du portail citoyen

## Disponible dans le prototype frontend

- Accueil public centralisé.
- Changement entre français, arabe, Darija et Amazigh.
- Maquette d'alertes par province.
- Maquette de recherche de pharmacies avec filtres ville, médicament et ouverture.
- Assistant flottant accessible depuis toutes les pages.
- Interface RTL pour l'arabe et l'Amazigh.
- Affichage des sources citées sous les réponses de l'assistant.

## Disponible dans le backend

- /health, /ready, /info et /docs.
- Endpoints squelettes pour pharmacies, médicaments et alertes.
- Assistant RAG : recherche vectorielle dans les documents approuvés, réponses sourcées et refus hors périmètre.
- Embeddings hors ligne déterministes (384 dimensions), avec option fastembed multilingue.
- Génération Groq optionnelle ; repli extractif local sans clé.
- Persistance PostgreSQL 16 + pgvector, avec repli en mémoire si la base est absente.
- Abonnements aux alertes avec consentement et statut PENDING_VERIFICATION.
- Canaux web, SMS, email et push simulés via les abonnements ; aucun envoi réel, numéro non conservé.
- Garde-fous de sécurité de l'assistant.

## À développer

- Connexion à Pharmacy Sentinel et réception A2 des alertes validées.
- Sessions citoyennes et consentement complet.
- Authentification G1/Keycloak.
- Redirection vers les espaces selon le rôle actif.
- Choix du rôle pour les utilisateurs multirôles.

## Explicitement exclu

- Diagnostic médical.
- Prescription ou dosage.
- Modification d'un traitement.
- Accès aux dossiers patients.
- Stockage de l'identité ou du texte complet des conversations.
- Publication automatique d'une alerte algorithmique.
- Invention d'un endpoint externe.

