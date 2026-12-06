# Capacités du portail citoyen

## Disponible dans le prototype frontend

- Accueil public centralisé.
- Changement entre français, arabe, Darija et Amazigh.
- Page d'alertes par province alimentée par l'API publique : le portail ne reçoit pas encore de flux direct, et une page vide ne prouve pas qu'aucune alerte n'existe.
- Maquette de recherche de pharmacies avec filtres ville, médicament et ouverture.
- Assistant flottant accessible depuis toutes les pages.
- Formulaire d'abonnement aux alertes sur la page Alertes : zone de démonstration, langue de réception, canal SMS ou e-mail avec sa coordonnée, puis confirmation affichée avec le statut renvoyé par le serveur (abonnement actif dès l'enregistrement).
- Parcours bulletin sans espace citoyen : une fois la confirmation affichée, il n'y a ni liste d'abonnements, ni boîte de notifications, ni bouton de désabonnement. La confirmation s'accompagne d'une animation et d'un signal sonore discret.
- Interface RTL pour l'arabe et la Darija en écriture arabe ; l'amazigh (tifinagh) reste en lecture gauche-droite.
- Réponses appuyées sur les documents validés ; la liste des documents utilisés n'apparaît pas dans l'interface.

## Disponible dans le backend

- /health, /ready, /info et /docs.
- Endpoints squelettes pour pharmacies, médicaments et alertes.
- Assistant RAG : recherche vectorielle dans les documents approuvés, réponses sourcées et refus hors périmètre.
- Embeddings hors ligne déterministes (384 dimensions), avec option fastembed multilingue.
- Génération Groq optionnelle ; repli extractif local sans clé.
- Persistance PostgreSQL 16 + pgvector, avec repli en mémoire si la base est absente.
- Abonnements aux alertes avec consentement : les abonnements SMS et e-mail créés par le portail sont ACTIVE dès l'enregistrement ; lecture limitée au navigateur propriétaire via un jeton citoyen. Les canaux web et push restent acceptés et lus côté serveur pour compatibilité, mais le portail ne les propose plus.
- Envois SMS et e-mail simulés via les abonnements ; aucun envoi réel, numéro non conservé.
- Traitement d'une alerte validée : notification unique pour chaque abonnement ACTIVE de la même zone (rejeu sans doublon) ; aucun envoi pour une autre zone ou un abonnement supprimé.
- Garde-fous de sécurité de l'assistant.

## Prévu, pas encore disponible

- La connexion au service Pharmacy Sentinel n'est pas encore active : les alertes validées ne sont pas encore reçues.
- Il n'y a pas encore de sessions citoyennes ni de consentement complet.
- La connexion à un compte (authentification) n'est pas encore disponible.
- La redirection vers un espace selon le rôle actif n'existe pas encore.
- Le choix du rôle pour les utilisateurs multirôles n'existe pas encore.

## Ce qui n'est pas proposé

- Diagnostic médical.
- Prescription ou dosage.
- Modification d'un traitement.
- Accès aux dossiers patients.
- Stockage de l'identité ou du texte complet des conversations.

