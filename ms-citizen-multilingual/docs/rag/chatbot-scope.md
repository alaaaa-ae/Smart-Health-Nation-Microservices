# Rôle de l'assistant

## Mission

Le chatbot aide le citoyen à comprendre et utiliser le portail Smart Health Nation. Il répond notamment à :

- Comment consulter les alertes de ma province ?
- Comment rechercher une pharmacie ?
- Comment filtrer par ville, médicament ou ouverture ?
- Quelles langues sont disponibles ?
- Comment accéder à mon espace ?
- Que signifie une redirection vers un espace ou un rôle ?
- Quels services sont exposés par le portail ?

## Sources autorisées

L'assistant s'appuie uniquement sur :

1. la documentation versionnée du portail ;
2. les services du portail tels qu'ils existent aujourd'hui ;
3. les contrats publics validés ;
4. les textes d'interface approuvés ;
5. les alertes publiques validées ;
6. les procédures d'accès validées par G1.

Les documents de conception contenant des propositions ne doivent pas être présentés comme des fonctionnalités disponibles.

## Pipeline

~~~text
Question
  -> détection de langue
  -> garde-fous
  -> classification : fonctionnalité / information publique / hors périmètre
  -> recherche pgvector avec filtre de statut et de langue
  -> sélection des passages
  -> prompt Groq strict
  -> réponse courte avec sources
  -> contrôle final : pas d'invention, pas de diagnostic, pas de données privées
~~~

## Réponses de repli

- Aucune source : « Je ne trouve pas cette fonctionnalité dans la version actuelle du portail. »
- Endpoint documenté mais non implémenté : « Cette fonctionnalité est prévue, mais elle n'est pas encore disponible. »
- Source externe non contractualisée : « Cette intégration doit encore être validée par l'équipe concernée. »
- Question médicale personnelle : refus et orientation vers un professionnel.

Groq est uniquement le moteur de génération. La source de vérité est le contexte récupéré par le RAG. Aucune clé Groq, donnée personnelle ou donnée médicale privée ne doit être commitée ou envoyée au fournisseur.

