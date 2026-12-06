# Phase 2 — Fusion hybride RRF (vecteurs + lexique) : rapport avant/après

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut : changements locaux, non commités.

## Objectif

Ajouter une recherche lexicale (full-text PostgreSQL, BM25 approximé en mémoire)
à la recherche vectorielle E5, puis fusionner les deux classements par
Reciprocal Rank Fusion pondérée. Le but est de corriger les quasi-égalités de la
Phase 1 (`fr-pharm-01`, `fr-sub-02`) où le vecteur seul confond deux chunks
sémantiquement proches, sans régression sur les 31 questions du corpus.

## Ce qui a changé

| Élément | Avant | Après |
| --- | --- | --- |
| Recherche primaire | vecteurs E5 seulement | vecteurs E5 + lexique, fusion RRF (si activée) |
| Lexique PostgreSQL | — | `to_tsvector` / `ts_rank_cd`, config `french` / `arabic` / `simple` |
| Lexique mémoire | — | BM25 maison (k1=1.2, b=0.75, préfixe 5 caractères) |
| Fusion | — | RRF `1/(k + rang)`, `k=60`, poids vecteur 1.0 / lexique 0.5 |
| Réglages | — | `RAG_HYBRID_ENABLED`, `RAG_RRF_K`, `RAG_LEXICAL_WEIGHT` |
| Mesure | vecteur seul | mode `--store {memory,pg}` et bascule hybride |

Détails techniques :

- `app/ai/service.py` expose `reciprocal_rank_fusion(*rankings, k, weights)` :
  chaque liste est parcourue par rang, `poids / (k + rang)` est cumulé par
  `(document_id, chunk_index)`, un poids nul ignore la liste, puis les
  candidats sont triés par score fusionné décroissant.
- `_hybrid_search` récupère les vecteurs (`_search_variants`), les résultats
  lexicaux (`KnowledgeStore.lexical_search`, `k = max(top*3, 20)` filtrés par
  `has_lexical_support`), puis fusionne avec `weights=(1.0, rag_lexical_weight)`.
- `_primary_search` choisit hybride ou vecteur seul selon `rag_hybrid_enabled` ;
  `_retrieve` passe désormais par `_primary_search`, donc la production et la
  mesure empruntent le même chemin.
- `PgKnowledgeStore.lexical_search` construit une requête tsquery **en OR** à
  partir des lexèmes du message (voir plus bas), classe par `ts_rank_cd` et
  filtre sur la langue du document.
- `MemoryKnowledgeStore.lexical_search` précalcule les textes normalisés à la
  construction de l'index pour éviter de renormaliser à chaque requête.

## Correction `plainto_tsquery` : ET → OU

`plainto_tsquery` combine les termes en **ET** : « À quoi sert la page
Pharmacies ? » exigeait un chunk contenant tous les lexèmes et ne renvoyait
rien. La requête est maintenant reconstruite à partir des lexèmes du message
(`tsvector_to_array(to_tsvector(...))` joints par ` | `), donc en **OU** : un
chunk qui partage quelques termes remonte, et `ts_rank_cd` ordonne. Vérifié :
le chunk pharmacies arrive premier (0.8) pour cette question.

## Protocole de mesure

`scripts/measure_retrieval.py` emprunte le chemin de production : `analyze`,
`_primary_search` (hybride si activé, vecteur sinon), préférence d'écriture,
puis compare les documents attendus aux 5 premiers résultats. Deux stores
mesurables : `memory` (index en mémoire) et `pg` (PostgreSQL/pgvector réel).

## Résultats

| Métrique | E5 vecteur (PG) | E5 + RRF (PG) | Écart |
| --- | --- | --- | --- |
| hit@1 | 28/31 (90 %) | 29/31 (94 %) | +1 |
| hit@5 | 31/31 (100 %) | 31/31 (100 %) | 0 |
| MRR | 0.952 | 0.9677 | +0.016 |
| Réglage | `hybrid=False` | `hybrid=True`, `k=60`, `w=0.5` | — |

Rapports : `retrieval-pg-fastembed-vector.json`, `retrieval-pg-fastembed-rrf.json`.

Note : sur le store `memory`, l'hybride reste à 28/31 (0.9516). Le BM25 maison
ne reproduit pas exactement `ts_rank_cd` (stemming et configurations de langue
propres à PostgreSQL). Le store de production étant PostgreSQL, c'est la mesure
`pg` qui fait foi ; la mesure `memory` sert de filet quand aucune base n'est
configurée.

### Écarts par cas (PG, vecteur → RRF)

- `fr-pharm-01` « À quoi sert la page Pharmacies ? » : rang 2 → 1. Le lexical
  remonte `portal-04-pharmacies` au-dessus de `portal-01-presentation`.
- Aucune régression : les 30 autres cas gardent leur rang.

### Non top-1 restants (PG, RRF)

- `fr-sub-02` « canaux disponibles pour les notifications » : rang 2
  (`portal-03-alertes` 0.0245 devant `portal-05-abonnements` 0.0238, puis un
  second chunk abonnements 0.0236).
- `fr-lim-03` : rang 2 (`portal-01-presentation` 0.0246 devant
  `portal-07-limites` 0.0239).

Ces deux cas étaient déjà non top-1 en vecteur seul. Les scores fusionnés y sont
très serrés et les bons documents restent dans le top-3. Ils visent le découpage
par section de la Phase 3 (le titre du chunk devient un signal).

## Vérifications d'intégration

- API relancée sur 8005 avec le code hybride ; log de démarrage :
  `knowledge index: fastembed/intfloat/multilingual-e5-small (384 dims), 13 documents`,
  puis `storage: PostgreSQL ... at localhost:5435/citizen`.
- `POST /api/v1/citizen/assistant/chat` (provider local, mode hermétique) :
  - FR « À quoi sert la page Pharmacies ? » → `portal-04-pharmacies`,
    `grounded=true` ;
  - AR « ما هي صفحة الصيدليات؟ » → `portal-docs-ar`, réponse en arabe ;
  - Darija arabe « شنو كاين في صفحة الصيدليات؟ » → `portal-docs-darija-ar`,
    réponse en darija ;
  - FR hors sujet « Quels sont les horaires du service ? » → pas de source
    d'horaire, réponse qui refuse d'inventer.
- Suite de tests : **168 passés** (`EMBEDDING_PROVIDER=hashing`,
  `DATABASE_URL=""`, `AI_PROVIDER=local-fallback`).
- Tests dédiés : `tests/test_hybrid_retrieval.py` (5 cas) — ordre RRF, poids,
  BM25 mémoire et filtre de langue, fusion hybride via un store factice,
  désactivation de l'hybride.

## Points d'attention

- La pondération 0.5 du lexique est calibrée sur ce corpus (31 questions). Le
  poids 1.0/1.0 remontait davantage de bruit sur les questions générales ; 0.5
  corrige `fr-pharm-01` sans déplacer les autres cas.
- Un poids strictement nul (`RAG_LEXICAL_WEIGHT=0`) n'exclut pas la liste : la
  fusion ignore une liste de poids ≤ 0, mais l'appel lexical reste fait. Pour
  désactiver réellement l'hybride, utiliser `RAG_HYBRID_ENABLED=false`.
- Les seuils de similarité restent ceux de la Phase 1 ; l'hybride ne change que
  l'ordonnancement, pas le filtrage par score.

## Reproduire

```bash
# mesure vecteur seul (PG)
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed \
  DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
  .venv/Scripts/python.exe scripts/measure_retrieval.py --store pg --label pg-fastembed-vector

# mesure hybride RRF (PG)
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed RAG_HYBRID_ENABLED=true \
  RAG_RRF_K=60 RAG_LEXICAL_WEIGHT=0.5 \
  DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
  .venv/Scripts/python.exe scripts/measure_retrieval.py --store pg --label pg-fastembed-rrf

# suite de tests hermétique
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe -m pytest -q
```
