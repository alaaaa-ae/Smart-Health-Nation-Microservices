# Phase 4 — Prompt structuré, refus par langue, repli local : rapport

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut : changements locaux, non commités.

## Objectif

Aligner le prompt Groq et le repli extractif sur deux garanties non
négociables : réponse traçable vers les documents approuvés, et **aucune
traduction automatique** — chaque langue garde ses fiches validées, changer de
langue signifie reposer la question dans ce corpus.

## Ce qui a changé

| Élément | Avant | Après |
| --- | --- | --- |
| Prompt système | consignes en un paragraphe, catalogue de statuts | 7 règles numérotées : source unique, langue, réponse absente, traçabilité, démonstration, santé, concision |
| Fiche absente dans la langue | recherche silencieuse dans les autres langues et restitution par le modèle | refus explicite dans la langue du message, invitation à reposer la question |
| Repli extractif | pouvait citer une ligne de titre, y compris un titre numéroté coupé par la ponctuation | les lignes de titre sont ignorées, le corps de section est cité |
| Tests | — | 5 cas dédiés (`tests/test_phase4_prompt.py`) |

### Prompt structuré

`SYSTEM_PROMPT` (dans `app/ai/groq.py`) impose, dans l'ordre :

1. **Source unique** : uniquement le contexte approuvé, aucune connaissance
   extérieure.
2. **Langue** : répondre dans la « Langue de réponse », jamais dans une autre.
3. **Réponse absente** : le dire clairement ; si la fiche n'existe que dans une
   autre langue, ne pas la traduire et proposer de reposer la question.
4. **Traçabilité** : appuyer chaque affirmation sur le contexte fourni, sans
   citer de document, de titre ni de source ; ne jamais inventer titre,
   source ni endpoint.
5. **Démonstration** : ne jamais présenter une fonctionnalité de démo ou non
   implémentée comme réelle.
6. **Santé** : jamais de diagnostic, prescription, dosage ni conseil de
   traitement.
7. **Forme** : 5 phrases maximum.

### Fin de la restitution inter-langues

`_retrieve` restituait autrefois un passage trouvé dans une autre langue et
laissait le modèle le reformuler en français : c'était une traduction
automatique d'une fiche non validée dans cette langue. Ce chemin est supprimé.

À la place, quand aucune fiche n'est trouvée dans la langue du message et que
l'intention est un sujet couvert par les quatre corpus (`limits`, `privacy`,
`pharmacies`, `portal_languages`, `portal_presentation`, alertes), la réponse
est déterministe, dans la langue du message :

- fr : « Cette fiche n'est pas disponible en français. Le portail publie la
  même information en arabe, en darija et en amazigh : reposez la question dans
  la langue de votre choix. »
- copies équivalentes en arabe, darija (arabe) et darija latine.

Le tamazight n'a pas de copie inventée : faute de texte vérifié, il reçoit le
refus générique existant. Le message ne prétend pas qu'une langue précise
contient la fiche ; il propose les langues publiées par le portail.

### Repli extractif : plus de titres cités

`_clean_passage` supprime désormais les lignes de titre entières. Un bug est
apparu en vérifiant : `_SENTENCE_RE` coupait sur la ponctuation, donc
`## 4. الصيدليات والأدوية` était scindé après « 4. » ; le fragment
`الصيدليات والأدوية` ne commençait plus par `#` et passait le filtre, produisant
une puce sans contenu. La sélection parcourt maintenant les lignes, écarte les
titres avant de découper les phrases, puis applique le filtre de sécurité
existant.

## Vérifications

- Suite de tests : **179 passés**, dont 5 nouveaux :
  - présence des règles clés dans le prompt ;
  - fiche absente → fournisseur `language-gap`, message en français, aucune
    source, et aucune recherche dans une autre langue (le store factice
    n'enregistre que `fr`) ;
  - question hors sujet → refus générique inchangé ;
  - titres simples et titres numérotés non cités par le repli.
- API relancée sur 8005 (fastembed E5, 13 documents, 91 chunks).
- Réponses observées (repli local, sans réseau) :
  - arabe « ما هي صفحة الصيدليات؟ » → commence par
    « صفحة الصيدليات تعرض حاليًا بحثًا تجريبيًا. » (plus de puce de titre) ;
  - darija « شنو كاين في صفحة الصيدليات؟ » → phrases de la fiche darija ;
  - français « À quoi sert la page Pharmacies ? » → fiche pharmacies ;
  - hors sujet « météo à Oslo » → `rag-refusal`, aucune source.

## Points d'attention

- Le prompt Groq n'est pas exercé en direct dans cette phase : les exécutions
  hermétiques utilisent `AI_PROVIDER=local-fallback` et aucune clé n'est
  exposée. La batterie live (repli Groq, 429, p95) relève de la Phase 7.
- Le message « fiche absente » suppose que les quatre corpus sont parallèles
  pour les sujets 1 à 7, ce qui est vrai par construction du manifeste. DOC-08
  reste incomplet et hors index : il ne doit pas servir à proposer une autre
  langue.
- Le repli extractif reste un assemblage de phrases sources, pas une
  reformulation : c'est voulu, il ne peut pas inventer.

## Reproduire

```bash
# tests de la phase
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe -m pytest tests/test_phase4_prompt.py -q

# suite complète
EMBEDDING_PROVIDER=hashing DATABASE_URL="" AI_PROVIDER=local-fallback GROQ_API_KEY= \
  .venv/Scripts/python.exe -m pytest -q
```
