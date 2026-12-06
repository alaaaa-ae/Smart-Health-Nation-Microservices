# Fiches des documents RAG

Brouillons du 3 décembre 2026.

Sujets 1 à 7 : version française et traductions sont inscrites dans `knowledge-manifest.json` avec le statut `APPROVED_CANDIDATE`, donc indexées et utilisées par l'assistant. Les traductions portent en métadonnées internes `provenance: ai-assisted` : la relecture native et le statut VALIDE restent à faire.

Sujet 8 : toutes les versions sont `INCOMPLETE` et non indexées, faute de numéros d'urgence vérifiés.

Mise à jour du 5 décembre 2026 : les sujets 5 et 6, en français comme dans les traductions, intègrent le parcours d'abonnement vérifié dans le navigateur et le jeton technique local qui rattache un abonnement à son navigateur. L'abonnement suit un modèle bulletin : formulaire à deux canaux seulement (SMS ou e-mail), chacun avec sa coordonnée, puis confirmation. Une fois le message de confirmation affiché, le parcours est terminé : la page Alertes ne présente ni liste d'abonnements, ni boîte de notifications, ni bouton de désabonnement, et aucun espace citoyen persistant n'est ouvert. Le sujet 5 précise aussi la règle de statut : les abonnements SMS et e-mail passent ACTIVE dès l'enregistrement, car le consentement est enregistré et les envois sont simulés côté serveur ; la vérification de la coordonnée n'est pas encore branchée. Les traductions restent des brouillons IA (`provenance: ai-assisted`) à réviser pour la formulation ; l'amazigh (tifinagh) est à revoir en priorité.

## DOC-01-FR-v1 — Présentation du portail

| Champ | Contenu |
|---|---|
| Identifiant | DOC-01-FR-v1 |
| Sujet et langue | Sujet 1, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `frontend/src/App.tsx` (pages Accueil, Alertes, Pharmacies, assistant flottant) ; `app/routers.py` ; aucune route d'authentification dans `app/` |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-02-FR-v1 — Choix de la langue

| Champ | Contenu |
|---|---|
| Identifiant | DOC-02-FR-v1 |
| Sujet et langue | Sujet 2, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `frontend/src/App.tsx` (sélecteur de langue de la barre du haut, textes par langue, sens d'écriture) ; `app/ai/service.py` (langue de la réponse) ; `docs/rag/knowledge-manifest.json` (documents rédigés en français uniquement) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-03-FR-v1 — Alertes publiques

| Champ | Contenu |
|---|---|
| Identifiant | DOC-03-FR-v1 |
| Sujet et langue | Sujet 3, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `app/routers.py` (`GET /alerts`) ; `app/sentinel.py` (adaptateur vide, aucune alerte reçue) ; `frontend/src/App.tsx` (message « Aucune alerte disponible ») ; `app/notifications_router.py` (abonnements) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-04-FR-v1 — Pharmacies et médicaments

| Champ | Contenu |
|---|---|
| Identifiant | DOC-04-FR-v1 |
| Sujet et langue | Sujet 4, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `frontend/src/App.tsx` (page Pharmacies, données de démonstration, mention « Données de démonstration ») ; `app/sentinel.py` ; `app/routers.py` (`GET /pharmacies`, `GET /medications`) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-05-FR-v1 — Abonnements et notifications

| Champ | Contenu |
|---|---|
| Identifiant | DOC-05-FR-v1 |
| Sujet et langue | Sujet 5, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `frontend/src/App.tsx` (page Alertes : bouton « S'abonner aux alertes », formulaire avec zones de l'API, langue et canal SMS ou e-mail avec sa coordonnée, confirmation avec statut du serveur ; aucun espace d'abonnement ni boîte de notifications après confirmation) ; `app/routers.py` (`GET /zones`) ; `app/notifications_router.py` (création, lecture par jeton, suppression, canaux, distribution) ; `app/models.py` (canaux acceptés par le serveur : sms et email offerts par le portail, web et push hérités encore lus) ; `app/storage/memory.py` et `app/storage/postgres.py` (abonnements SMS et e-mail ACTIVE à la création, `SIMULATED`, distribution limitée aux abonnements ACTIVE de la zone, déduplication par couple abonnement/alerte) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-06-FR-v1 — Données personnelles

| Champ | Contenu |
|---|---|
| Identifiant | DOC-06-FR-v1 |
| Sujet et langue | Sujet 6, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `frontend/src/App.tsx` (effacement après 15 minutes d'inactivité, bouton d'effacement, jeton citoyen aléatoire en stockage local pour retrouver l'abonnement) ; `app/ai/privacy.py` (masquage téléphone, email, pièce d'identité) ; `app/storage/memory.py` (champs d'un abonnement, propriétaire par jeton) ; `app/notifications_router.py` (lecture limitée au propriétaire, suppression, SMS de test sans conservation du numéro) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-07-FR-v1 — Limites de l'assistant

| Champ | Contenu |
|---|---|
| Identifiant | DOC-07-FR-v1 |
| Sujet et langue | Sujet 7, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire |
| Source des faits | `app/ai/safety.py` (garde-fou appliqué à la question et à la réponse) ; `app/ai/service.py` (refus hors périmètre, sources citées) |
| Date de prochaine relecture | à fixer par le groupe |

## DOC-08-FR-v1 — Contacts et urgences

| Champ | Contenu |
|---|---|
| Identifiant | DOC-08-FR-v1 |
| Sujet et langue | Sujet 8, français |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | original |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | brouillon — incomplet, ne pas indexer |
| Source des faits | Numéros d'urgence à ajouter avec leur source officielle. Le reste s'appuie sur `app/ai/safety.py` et sur l'absence de données de contact dans `app/`. |
| Date de prochaine relecture | à fixer par le groupe |

## Traductions des sujets 1 à 7

Ces quatre fichiers reprennent le contenu des DOC-01 à DOC-07 français, sujet par sujet. Aucun fait nouveau n'y est ajouté : ils sont traduits à partir du français, et la version française reste la référence en cas d'écart.

### DOC-AR-v1 — sujets 1 à 7, arabe

| Champ | Contenu |
|---|---|
| Identifiant | DOC-AR-v1 |
| Sujets et langue | Sujets 1 à 7, arabe standard |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | IA (provenance : ai-assisted) |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire (indexé comme `APPROVED_CANDIDATE`) |
| Source des faits | DOC-01-FR-v1 à DOC-07-FR-v1 |
| Date de prochaine relecture | à fixer par le groupe |

### DOC-DARIJA-AR-v1 — sujets 1 à 7, darija en lettres arabes

| Champ | Contenu |
|---|---|
| Identifiant | DOC-DARIJA-AR-v1 |
| Sujets et langue | Sujets 1 à 7, darija marocaine en lettres arabes |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | IA (provenance : ai-assisted) |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire (indexé comme `APPROVED_CANDIDATE`) |
| Source des faits | DOC-01-FR-v1 à DOC-07-FR-v1 |
| Date de prochaine relecture | à fixer par le groupe |

### DOC-DARIJA-LATIN-v1 — sujets 1 à 7, darija en lettres latines

| Champ | Contenu |
|---|---|
| Identifiant | DOC-DARIJA-LATIN-v1 |
| Sujets et langue | Sujets 1 à 7, darija marocaine en lettres latines |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | IA (provenance : ai-assisted) |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire (indexé comme `APPROVED_CANDIDATE`) |
| Source des faits | DOC-01-FR-v1 à DOC-07-FR-v1 |
| Date de prochaine relecture | à fixer par le groupe |

### DOC-ZGH-v1 — sujets 1 à 7, amazigh (tifinagh)

| Champ | Contenu |
|---|---|
| Identifiant | DOC-ZGH-v1 |
| Sujets et langue | Sujets 1 à 7, amazigh en tifinagh |
| Version | 1 |
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | IA (provenance : ai-assisted) |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | à relire (indexé comme `APPROVED_CANDIDATE`) |
| Source des faits | DOC-01-FR-v1 à DOC-07-FR-v1 |
| Date de prochaine relecture | à fixer par le groupe |

## Traductions du sujet 8 — contacts et urgences

Les quatre fichiers `DOC-08-AR-v1`, `DOC-08-DARIJA-AR-v1`, `DOC-08-DARIJA-LATIN-v1` et `DOC-08-ZGH-v1` suivent le même plan que `DOC-08-FR-v1` et restent non indexés.

| Champ | Contenu |
|---|---|
| Auteur | Développeur 3 — nom à renseigner — 3 décembre 2026 |
| Traducteur | IA (provenance : ai-assisted) |
| Relecteur natif | à désigner |
| Validateur | à désigner par le groupe |
| Statut | brouillon — incomplet, ne pas indexer |
| Source des faits | DOC-08-FR-v1 ; numéros d'urgence toujours absents |
| Date de prochaine relecture | à fixer par le groupe |
