# Phase 3 — Découpage par section, chemin DOC · section · titre : rapport avant/après

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut : changements locaux, non commités.

## Objectif

Découper les documents par section Markdown (≤ 1200 caractères), ne jamais
fusionner deux sections dans un même chunk, et donner à chaque passage son
chemin `DOC · section · titre` pour l'embedding. Recalibrer la fusion hybride
sur ces nouveaux chunks, puis vérifier que la détection de langue et les seuils
restent cohérents avec les cinq variantes (fr, ar, darija arabe, darija latine,
tamazight).

## Ce qui a changé

| Élément | Avant | Après |
| --- | --- | --- |
| Taille de chunk | 700 caractères | 1200 caractères |
| Frontières | un titre flush, mais un chunk pouvait mélanger une section et la suivante | jamais de mélange : chaque chunk appartient à une seule section |
| Section longue | coupée n'importe où | coupée sur les paragraphes, chaque partie répète sa ligne de titre |
| Embedding | `titre + contenu` | `document_id · titre · chemin de section` + contenu |
| Poids lexical RRF | 0.5 | 1.0 (recalibré après mesure) |
| Chunks indexés | 124 | 91 |

Détails techniques :

- `_split_chunks` suit la hiérarchie des titres (`#` à `######`) et retourne des
  `_SectionChunk(path, text)`. Le chemin est la suite des titres parents, par
  exemple `("Limites de l'assistant", "Ce que l'assistant ne fait jamais")`.
- Chaque chunk commence par sa ligne de titre. Quand une section dépasse
  `MAX_CHUNK_CHARS`, les parties suivantes répètent ce titre : un passage séparé
  de son titre reste attribuable à sa section, à l'embedding comme à l'index
  lexical.
- `_embedding_text` préfixe le passage avec `document_id · titre · section`
  avant l'appel E5, pour que le thème de la section pèse dans la similarité
  même si le corps parle d'autre chose en apparence.
- Le texte stocké reste le Markdown d'origine (titres compris) : la citation et
  le repli extractif continuent de lire le document tel qu'il a été validé.

## Seuils dynamiques et détection de langue

La détection existante d'`analyze()` couvre déjà les cinq cas et a été
revérifiée sur les 31 questions : `fr`, `ar`, `darija` (arabe), `darija-latin`
(réponse en écriture latine) et `zgh`. C'est elle qui choisit le corpus frère
interrogé (`_search_variants(language=...)`) et la préférence d'écriture
(`_prefer_script`).

Le seuil n'est pas une constante globale :

- il dépend de l'embedder réellement chargé (`0.15` hachage, `0.7` E5) ;
- la liste lexicale n'applique aucun seuil de cosinus : elle entre par rang,
  donc une correspondance exacte de mots peut fonder la réponse même sous le
  seuil vectoriel ;
- le plancher des cas hors sujet ne peut pas être réglé par langue : sur ce
  corpus, les documents pertinents vont de 0.82 (arabe) à 0.93 (fr), tandis que
  les questions hors sujet montent à 0.76–0.84. Les deux plages se chevauchent,
  et un seuil par langue ne séparerait rien de plus que le seuil actuel. Le
  rejet repose sur le classifieur d'intention et `has_lexical_support`, pas sur
  une valeur par langue.

Conclusion assumée : « seuil dynamique » ici = seuil lié au provider + entrée
lexicale par rang + routage par langue détectée. Aucun seuil par langue n'est
ajouté sans données qui le justifient.

## Protocole de mesure

`scripts/measure_retrieval.py` sur le store PostgreSQL réel (13 documents),
avec E5 et l'hybride actif. Les cas sont les 31 questions de
`tests/retrieval_cases.json`, top 5.

## Résultats

| Configuration | hit@1 | hit@5 | MRR |
| --- | --- | --- | --- |
| E5 vecteur, chunks 700 (Phase 2) | 28/31 (90 %) | 31/31 | 0.952 |
| RRF 0.5, chunks 700 (Phase 2) | 29/31 (94 %) | 31/31 | 0.9677 |
| RRF 0.5, chunks par section | 28/31 (90 %) | 31/31 | 0.952 |
| RRF 0.75, chunks par section | 29/31 (94 %) | 31/31 | 0.968 |
| **RRF 1.0, chunks par section** | **30/31 (97 %)** | **31/31** | **0.984** |

Rapports : `retrieval-pg-section-rrf.json`,
`retrieval-pg-section-rrf-w075.json`, `retrieval-pg-section-rrf-w100.json`.

Le passage aux sections fait perdre une quasi-égalité à poids 0.5
(`fr-sub-01`, deux scores à 0.0241) ; relever le poids lexical à 0.75 le
rétablit, et 1.0 rétablit aussi `fr-sub-02` sans aucune régression. Avec des
chunks de taille section, le handicap de 0.5 n'a plus de justification : les
deux classements ont la même fiabilité, le poids égal est le choix mesuré.

### Répartition des chunks

91 chunks au lieu de 124 : les traductions longues (arabe, darija, tamazight)
regroupent désormais chaque sujet en un chunk de section au lieu de le couper
en deux. Exemple : `portal-docs-ar` 10 chunks, `portal-docs-darija-latin` 14,
`portal-07-limites` 5.

### Seul cas non top-1 restant : `fr-lim-03`

« Est-ce que ce service remplace un médecin ? » → rang 2, derrière
`portal-01-presentation` (0.0328) devant `portal-07-limites` (0.0318).

Ce n'est pas un échec de récupération : le chunk de DOC-01, section « Ce que le
portail ne remplace pas », répond littéralement (« Il ne remplace ni un médecin,
ni un pharmacien… »). Le classement suit le titre de section qui correspond
exactement au verbe de la question. Le libellé du cas attend DOC-07 par
convention de classement, pas parce que DOC-01 serait hors sujet ; forcer
DOC-07 demanderait une règle codée en dur sur l'identifiant du document, ce qui
serait du surapprentissage sur un cas unique. Laissé tel quel, à trancher en
Phase 6/7 si le libellé doit être assoupli.

## Vérifications d'intégration

- Réindexation PostgreSQL : `reindexed 13 documents / 91 chunks with fastembed
  (intfloat/multilingual-e5-small, 384 dims)`.
- API relancée sur 8005 ; log :
  `knowledge index: fastembed/intfloat/multilingual-e5-small (384 dims), 13 documents`.
- `GET /api/v1/citizen/assistant/sources` : total 91 chunks, réparti par
  document (7 pour `portal-05-abonnements`, 5 pour les DOC-01 à DOC-07 hors
  abonnements).
- `POST /api/v1/citizen/assistant/chat` :
  - « À quoi sert la page Pharmacies ? » → `portal-04-pharmacies` ;
  - « Quels canaux sont disponibles pour les notifications ? » →
    `portal-05-abonnements` puis `portal-03-alertes` ;
  - « Comment s'abonner aux alertes ? » → `portal-05-abonnements` puis
    `portal-03-alertes` ;
  - arabe et darija → documents frères correspondants, réponses dans la langue
    du message ;
  - hors sujet « horaires » → aucune source d'horaire, réponse qui refuse
    d'inventer.
- Suite de tests : **174 passés** (dont `tests/test_section_chunking.py`,
  6 cas : frontières de section, découpage avec titre conservé, chemin de
  titres imbriqués, préambule, préfixe d'embedding, chemins réellement
  transmis à l'embedder).

## Points d'attention

- Toute modification du découpage exige une ré-indexation PostgreSQL
  (`scripts/reindex.py`) : les chunks en base ne se mettent pas à jour seuls.
- Le store mémoire (BM25 maison) mesure 27/31 avec le même réglage. Il ne
  reproduit pas `ts_rank_cd` ; PostgreSQL reste la référence de production, le
  store mémoire n'est qu'un repli sans base configurée.
- Le repli extractif peut citer la ligne de titre de section comme une puce
  (« - Ce que montre la page Pharmacies aujourd'hui »). C'est le comportement
  d'avant la phase (les chunks commençaient déjà par un titre) ; à lisser en
  Phase 4 si le prompt structuré doit produire des réponses plus rédigées.

## Reproduire

```bash
# ré-indexation avec le découpage par section
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed \
  DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
  .venv/Scripts/python.exe scripts/reindex.py

# mesure hybride sur PostgreSQL
HF_HUB_DISABLE_XET=1 EMBEDDING_PROVIDER=fastembed RAG_HYBRID_ENABLED=true \
  RAG_RRF_K=60 RAG_LEXICAL_WEIGHT=1.0 \
  DATABASE_URL=postgresql://citizen:citizen@localhost:5435/citizen \
  .venv/Scripts/python.exe scripts/measure_retrieval.py --store pg --label pg-section-rrf-w100
```
