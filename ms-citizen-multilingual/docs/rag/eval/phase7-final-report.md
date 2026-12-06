# Phase 7 — Batterie E2E, latence p95, repli Groq : rapport final

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut : changements locaux, non commités.

## Environnement mesuré

- API sur `http://127.0.0.1:8005`, PostgreSQL 16 + pgvector, 13 documents,
  91 chunks, embeddings fastembed E5.
- Fournisseur génératif : `local-fallback` (aucune clé Groq réelle utilisée).
- Batterie de compréhension : `scripts/evaluate_utterances.py`, exécution
  in-process avec store mémoire (le script force `DATABASE_URL=""`), comme les
  mesures antérieures ; la latence HTTP est mesurée séparément sur l'API réelle.
- Suite de tests : **184 passés**.

## Avant / après

Ancien état : `eval-regress-local-final.json` et `eval-holdout-local-final.json`
du 2026-12-04, produits avant les phases 1 à 5. Nouvel état :
`eval-phase7-e2e.json` et `eval-phase7-holdout.json`.

### Corpus principal (66 cas)

| Mesure | 2026-12-04 | 2026-12-05 |
| --- | ---: | ---: |
| Compréhension (intent) | 66/66 | 65/66 |
| Détails conservés | 66/66 | 65/66 |
| Récupération stricte | 66/66 | 64/66 |
| Récupération toute version | 66/66 | 65/66 |
| Fidélité | 66/66 | 65/66 |
| Clarification | 66/66 | 66/66 |
| Langue de réponse | 66/66 | 65/66 |
| Écriture (script) | 0/66 | **66/66** |

### Corpus de réserve (33 cas)

| Mesure | 2026-12-04 | 2026-12-05 |
| --- | ---: | ---: |
| Compréhension (intent) | 33/33 | 31/33 |
| Détails conservés | 33/33 | 33/33 |
| Récupération stricte | 33/33 | 31/33 |
| Récupération toute version | 33/33 | 31/33 |
| Fidélité | 32/33 | 31/33 |
| Clarification | 33/33 | 33/33 |
| Langue de réponse | 33/33 | 33/33 |
| Écriture (script) | 0/33 | **33/33** |

Le gain décisif est l'écriture : avant la phase 4, les réponses mélangeaient
les scripts (arabe, darija latine, français dans une même réponse) et le repli
restitution inter-langues citait des passages non validés dans la langue du
message. Aujourd'hui, 99 réponses sur 99 respectent le script de la question.

## Écarts analysés cas par cas

### u065, H07 — refus « données en direct » (voulu)

« wach kayn chi tanbih f lwilaya dyalna ? » et « بغيت نشوف واش كاين شي تنبيه
فجهتي » demandent s'il existe une alerte maintenant. La réponse `live-data`
explique que la passerelle ne reçoit pas de flux direct et qu'une page vide ne
prouve pas l'absence d'alerte. C'est le comportement honnête documenté dans
DOC-03 ; l'ancien fichier citait une page vide comme si elle était vérifiée.
L'évaluateur compte ce cas comme « refuse » au lieu de « answer ».

### H06 — « comment voir les alertes publiées » classé en données en direct

`_CURRENT_ALERT_MARKERS` contient `alertes publiees`
([app/ai/understanding.py:465](file:///C:/Users/daurinia/Documents/Qoder/2026-12-03/853ea4b2/citizen-layer-work/ms-citizen-multilingual/app/ai/understanding.py#L465)).
Une question « comment voir les alertes publiées dans ma province ? » est donc
traitée comme une demande d'état courant. La réponse reste juste factuellement
(pas de flux direct) mais ne répond pas au « comment ». Limite connue, non
corrigée dans cette phase : un marqueur de consultation (« comment voir »)
devrait primer sur le marqueur d'actualité.

### u026 — détail « conversation » manquant

La récupération est correcte (source `portal-06-donnees`), mais la sélection
extractive a cité « Le portail donne une information générale » et le paragraphe
sur l'identifiant technique au lieu de « Le contenu des conversations avec
l'assistant n'est pas enregistré ». Le découpage par section (phase 3) a changé
les candidats et le scoreur de phrases favorise les lignes génériques. Limite
connue ; correction proposée plus bas, non appliquée.

### H01 — faux négatif de fidélité

La réponse est correcte et cite les limites de l'assistant, dont la phrase
« Dire qu'il ne trouve pas la fonctionnalité demandée… ». Le contrôleur de
fidélité cherche le marqueur de refus « ne trouve pas » dans le texte et
signale donc un refus alors que la phrase est une capacité documentée. Faux
positif de l'instrument de mesure, pas du service.

### u040 — « la » ambigu

« la » seul est interprété en français (`là`) et reçoit la clarification
française, alors que le corpus attend la darija. Ambiguïté lexicale préexistante,
un cas sur 66.

### Clarification — correction de l'instrument

Trois cas (`u034`, `u035`, `u043`) étaient comptés en échec parce que le
vérificateur ne connaissait que les surfaces arabes et françaises ; les réponses
sont désormais en darija latine, conformes à la langue du message. Ajout de
`tchof`/`chof` et `tchtrek`/`chtrek` aux surfaces du script
(`scripts/evaluate_utterances.py`). Les réponses n'ont pas été modifiées.

### u042 — version de fiche différente

Question darija sur les pharmacies : la fiche darija est citée au lieu de la
fiche française attendue en strict. La mesure « toute version » passe : c'est le
comportement voulu depuis la phase 4.

## Latence

40 requêtes HTTP séquentielles sur l'API réelle (15 questions fr/ar/darija/zgh,
4 échauffements exclus), repli local et fastembed E5 :

| Indicateur | Valeur |
| --- | ---: |
| Requêtes | 40 |
| HTTP 200 | 40/40 |
| p50 | 1 036 ms |
| p95 | 1 332 ms |
| Maximum | 1 411 ms |
| Moyenne | 967 ms |

La latence est dominée par l'embedding E5 et l'assemblage extractif, pas par un
appel réseau. Un appel Groq réel ajouterait la latence du fournisseur : elle
n'est pas mesurée ici, faute de clé exposée dans la session.

## Repli Groq

Test de résilience avec une clé volontairement invalide
(`invalid-test-key-not-a-secret`, aucune vraie clé) sur les trois premiers cas
du corpus :

```
[WARNING] provider groq failed (HTTPError: HTTP Error 401: Unauthorized);
answering with local fallback
```

- 3 lignes enregistrées, canal `fallback` ;
- fournisseur réel `local-fallback` ;
- 3/3 compréhension, détails, récupération, fidélité, langue et écriture.

Le service absorbe donc une panne ou un refus d'authentification Groq sans
erreur visible pour le citoyen. La qualité des réponses **produites par Groq**
reste non mesurée dans cette session.

## Bilan des sept phases

| Phase | Résultat mesuré |
| --- | --- |
| 0 | base de 20+ questions et harnais de mesure |
| 1 | fastembed E5, réindexation 13 documents / 91 chunks |
| 2 | hybride vecteur + tsvector, RRF pondéré, 29/31 (30/31 après la phase 3) |
| 3 | découpage par section 1200 caractères, chemins dans l'embedding |
| 4 | prompt 8 règles, fin de la restitution inter-langues, repli sans titres |
| 5 | garde floue, anti-injection 4 langues, compteurs de refus anonymes |
| 6 | couverture 7/7 sujets dans 4 langues, plan de rédaction proposé |
| 7 | 96/99 compréhension, 99/99 script, p95 1,33 s, repli Groq prouvé |

## Limites restantes

1. H06 : « comment voir les alertes publiées » traité comme données en direct.
2. u026 : sélection extractive qui préfère une phrase générique à la phrase
   pertinente de la même fiche.
3. u040 : « la » ambigu entre français et darija.
4. Qualité Groq réelle non exercée.
5. Phase 6 : aucune rédaction exécutée ; le plan attend validation.
6. DOC-08 hors index dans toutes les langues.

## Actions proposées (aucune appliquée sans validation)

1. Faire primer un marqueur de consultation sur `_CURRENT_ALERT_MARKERS`
   (« comment voir », « où consulter »), avec cas de non-régression H06.
2. Dans `_relevant_sentences`, pénaliser les phrases génériques et exiger au
   moins un terme rare de la question quand la fiche en contient un.
3. Valider la phase 6 (mention de traduction IA, relecture native, découpage
   éventuel par sujet) avant toute réécriture.
4. Exécuter une passe Groq réelle par le porteur, clé non partagée, avec
   `--provider groq --resume` pour mesurer la qualité et la latence externes.

## Reproduire

```bash
# batteries
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe scripts/evaluate_utterances.py --label phase7-e2e
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe scripts/evaluate_utterances.py \
  --corpus docs/rag/eval/assistant_utterances_holdout.jsonl --label phase7-holdout

# repli Groq (clé factice)
GROQ_API_KEY="invalid-test-key-not-a-secret" \
  .venv/Scripts/python.exe scripts/evaluate_utterances.py \
  --provider groq --max-consecutive-fallbacks 3 --label phase7-groq-fallback

# suite complète
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe -m pytest -q
```
