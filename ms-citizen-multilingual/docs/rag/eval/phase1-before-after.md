# Phase 1 — Embeddings E5 et ré-indexation : rapport avant/après

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut : changements locaux, non commités.

## Objectif

Remplacer l'embedder de repli `signed-feature-hashing-v1` par un vrai modèle
multilingue (`intfloat/multilingual-e5-small`, 384 dimensions) sans changer le
schéma pgvector, puis mesurer l'effet sur la recherche des 31 questions du
corpus `tests/retrieval_cases.json`.

## Ce qui a changé

| Élément | Avant | Après |
| --- | --- | --- |
| Embedder | TheHive hashing 384d (déterministe) | E5 small 384d (fastembed / ONNX) |
| Préfixes | aucun | `query: ` / `passage: ` selon l'usage |
| Seuil de similarité | `RAG_MIN_SCORE=0.15` | `RAG_MIN_SCORE_FASTEMBED=0.7` (0.15 conservé pour le repli) |
| Métadonnées d'index | aucune | table `knowledge_index_meta` (provider, model, dimension, built_at) |
| Ré-indexation | implicite (seed) | `scripts/reindex.py` + avertissement de reconstruction au changement de provider |
| Mesure | — | `scripts/measure_retrieval.py` (hit@1, hit@top, MRR) |

Détails techniques :

- `app/ai/embedder.py` expose `provider`, `model_name`, `embed_document`,
  `embed_query`. `FastEmbedEmbedder` vérifie que le modèle renvoie bien 384
  dimensions et refuse sinon.
- fastembed 0.9.1 ne publie pas `multilingual-e5-small` dans son registre :
  le modèle est enregistré au chargement (`TextEmbedding.add_custom_model`)
  depuis l'export ONNX quantifié uint8 de `Xenova/multilingual-e5-small`
  (≈118 Mo, compatible AVX2 ; l'export int8 « avx512_vnni » d'intfloat ne
  tourne pas sur ce CPU de 13e génération).
- `app/ai/service.py` choisit le seuil selon l'embedder réellement chargé, donc
  un échec de chargement fastembed ne laisse jamais un seuil E5 sur des vecteurs
  de hachage.
- `ensure_seeded` remplace toutes les lignes puis met à jour la ligne unique de
  `knowledge_index_meta` ; le passage `hashing → fastembed` est journalisé comme
  reconstruction.

## Protocole de mesure

`scripts/measure_retrieval.py` reconstruit l'index en mémoire depuis le
manifeste avec l'embedder configuré, emprunte le chemin de production (analyse,
fusion des variantes, filtre de support lexical, préférence d'écriture), puis
compare les documents attendus aux 5 premiers résultats.

## Résultats

| Métrique | Hashing (référence) | E5 small | Écart |
| --- | --- | --- | --- |
| hit@1 | 29/31 (94 %) | 28/31 (90 %) | −1 |
| hit@5 | 31/31 (100 %) | 31/31 (100 %) | 0 |
| MRR | 0.968 | 0.952 | −0.016 |
| Seuil | 0.15 | 0.70 | — |

Rapports : `retrieval-hashing-baseline.json`, `retrieval-fastembed.json`.

### Écarts par cas

- `fr-pres-01` « À quoi sert le portail citoyen ? » : rang 2 → 1 (E5 distingue
  enfin `portal-01-presentation` de `site-capabilities`).
- `fr-pharm-01` « À quoi sert la page Pharmacies ? » : rang 1 → 2.
  `portal-01-presentation` (0.9044) devance `portal-04-pharmacies` (0.9003).
- `fr-sub-02` « canaux disponibles pour les notifications » : rang 1 → 2.
  `portal-03-alertes` (0.9224) devance `portal-05-abonnements` (0.9186).

Les deux régressions sont des quasi-égalités (< 0.005 d'écart) entre chunks
sémantiquement proches, pas des échecs de récupération : les bons documents
restent en tête du top-5.

## Calibration du seuil : constat important

Sur ce corpus, E5 small compresse les similarités :

- score minimal d'un document attendu : 0.821 (`ar-pres-01`) ;
- scores de questions hors sujet : 0.76 à 0.84 (`site-capabilities` remonte
  souvent, ses chunks emploient un vocabulaire générique).

Les deux plages se chevauchent : aucun seuil de cosinus ne sépare proprement
pertinent et hors sujet ici. Le seuil 0.7 reste donc permissif par construction ;
le rejet des questions hors sujet repose sur le classifieur d'intention
(`analyze`) et sur `has_lexical_support`, pas sur le seuil. Relever le seuil
au-dessus de 0.82 casserait des cas légitimes (arabe, darija, données).

## Vérifications d'intégration

- Réindexation PostgreSQL : 13 documents / 124 chunks, meta =
  `fastembed | intfloat/multilingual-e5-small | 384`,
  `built_at = 2026-12-05 12:39:59 UTC`.
- Requêtes SQL via `PgKnowledgeStore` : « Comment recevoir les alertes ? » →
  `portal-03-alertes` (0.9033) ; « À quoi sert la page Pharmacies ? » →
  `portal-04-pharmacies` (0.9003).
- API relancée sur 8005 : log
  `knowledge index: fastembed/intfloat/multilingual-e5-small (384 dims), 13 documents`.
- `/api/v1/citizen/assistant/chat` : FR « À quoi sert la page Pharmacies ? » →
  source `portal-04-pharmacies` ; arabe « اشنو كيدير البوابة » →
  `portal-docs-ar` ; darija latine → variante `darija-latin` (clarification
  déterministe, sans source).
- Suite de tests : 163 passés (`EMBEDDING_PROVIDER=hashing`, `DATABASE_URL=""`).

## Points d'attention

- Le premier téléchargement du modèle (~118 Mo) échoue si Hugging Face Xet est
  actif dans cet environnement ; utiliser `HF_HUB_DISABLE_XET=1` pour ce
  téléchargement unique. Le chargement depuis le cache ne requiert pas le réseau.
- `NO_PROXY` contient `[::1]`, que httpx (utilisé par huggingface_hub) rejette.
  `FastEmbedEmbedder` retire les crochets pour ce processus uniquement.
- Au démarrage, l'API reconstruit l'index (124 chunks) : environ 45 s observées.
- Les quasi-égalités de rang 1 justifient les phases suivantes : fusion hybride
  lexicale (RRF) et découpage par section avec le titre du chunk comme signal.

## Reproduire

```bash
# mesure (index en mémoire)
EMBEDDING_PROVIDER=hashing  .venv/Scripts/python.exe scripts/measure_retrieval.py --label hashing-baseline
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed .venv/Scripts/python.exe scripts/measure_retrieval.py --label fastembed

# ré-indexation PostgreSQL
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed \
  DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
  .venv/Scripts/python.exe scripts/reindex.py
```
