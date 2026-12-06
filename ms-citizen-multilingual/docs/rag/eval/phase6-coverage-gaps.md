# Phase 6 — Inventaire des lacunes de couverture multilingue

Date : 2026-12-05
Périmètre : `ms-citizen-multilingual` (branche locale `Infra-multilingual-citizen-layer`)
Statut initial : analyse seule, aucun contenu rédigé.
Mise à jour 2026-12-05 : P0 résolu par décision produit (retrait de la mention de provenance).

## Objectif

Mesurer ce que chaque langue publie réellement, repérer les écarts entre les
quatre corpus (fr, ar, darija arabe, darija latine, zgh) et proposer un plan de
rédaction. Le plan est soumis à validation : la phase 6 ne rédige rien.

## Méthode

- Source de vérité des sujets : `docs/rag/knowledge-manifest.json` (13 documents
  indexables, DOC-08 exclu).
- Les 7 documents français (`DOC-01-FR` à `DOC-07-FR`) ont été lus intégralement,
  ainsi que les 4 documents multilingues (`DOC-AR`, `DOC-DARIJA-AR`,
  `DOC-DARIJA-LATIN`, `DOC-ZGH`).
- Taille mesurée par section `##` (caractères), puis contrôle factuel des points
  clés : canaux, six provinces de démonstration, statuts ACTIVE /
  PENDING_VERIFICATION, désabonnement, 15 minutes, masquage des coordonnées,
  carte d'alerte simulée, provenance interne des traductions.

## Couverture par sujet

| Sujet | fr | ar | darija ar | darija latine | zgh |
| --- | --- | --- | --- | --- | --- |
| 1. Présentation | oui | oui | oui | oui | oui |
| 2. Choix de la langue | oui | oui | oui | oui | oui |
| 3. Alertes | oui | oui | oui | oui | oui |
| 4. Pharmacies | oui | oui | oui | oui | oui |
| 5. Abonnements | oui | oui | oui | oui | oui |
| 6. Données personnelles | oui | oui | oui | oui | oui |
| 7. Limites de l'assistant | oui | oui | oui | oui | oui |
| 8. Contacts et urgences | non | non | non | non | non |

Les sujets 1 à 7 sont présents partout : aucune question du périmètre publié ne
tombe dans un vide de langue. Le sujet 8 est absent des cinq variantes et reste
`INCOMPLETE` : c'est un blocage de contenu, pas une lacune de traduction.

## Profondeur par section (caractères)

| Sujet | fr (fichier) | ar | darija ar | darija latine | zgh |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1 | 1345 | 809 | 856 | 924 | 578 |
| 2 | 1432 | 533 | 746 | 896 | 629 |
| 3 | 1592 | 1122 | 1128 | 1302 | 927 |
| 4 | 1604 | 916 | 1205 | 1425 | 855 |
| 5 | 3608 | 2090 | 2147 | 2414 | 2001 |
| 6 | 1409 | 854 | 1006 | 1196 | 724 |
| 7 | 1202 | 804 | 1098 | 1329 | 924 |

Les colonnes ne sont pas strictement comparables : le français est découpé en 7
fichiers à sous-sections, les autres langues en un fichier unique à 7 sections.
Les quatre corpus traduits sont globalement plus denses que la somme française,
sauf le tamazight, systématiquement le plus court (sections 1, 2 et 6 les plus
minces).

## Points clés vérifiés

Présents dans les quatre langues :

- quatre langues et leur sens d'écriture ;
- l'assistant répond dans la langue de la question ;
- l'absence de compte, de dossier médical et de démarche administrative ;
- les quatre canaux, le statut ACTIVE pour le web, PENDING_VERIFICATION pour
  SMS/e-mail/push, et l'envoi simulé ;
- les six provinces de démonstration et leur statut de catalogue non officiel ;
- le désabonnement par « Mon abonnement » ou par l'API ;
- les 15 minutes d'inactivité et le masquage téléphone / e-mail / pièce
  d'identité avant envoi ;
- la carte « Démo — alerte simulée » ;
- l'absence de notification pour un abonnement en attente ou d'une autre zone.

Le détail supplémentaire des corpus arabe et darija — « un envoi SMS de
démonstration ne conserve pas le numéro utilisé » — est exact : la route
`/channels/sms` valide la destination sans la stocker
([app/notifications_router.py:125](file:///C:/Users/daurinia/Documents/Qoder/2026-12-03/853ea4b2/citizen-layer-work/ms-citizen-multilingual/app/notifications_router.py#L125)).

## Lacunes constatées

### L1 — Mention de traduction IA absente de trois langues — résolu par décision produit

Décision du 2026-12-05 : le chatbot est un guide du portail, pas une source de
conseil de santé ; la mention visible est disproportionnée et retirée de tout
le corpus. Fichiers touchés : `DOC-02-FR-v1.md` (section « Traductions des
documents » supprimée), `DOC-ZGH-v1.md` (§2, paragraphe retiré),
`knowledge-manifest.json` (champ `review` remplacé par `provenance`) et
`FICHES.md` (suivi interne). Les variantes arabe et darija n'avaient aucun
texte équivalent : la provenance est désormais portée par
`provenance: ai-assisted` dans le manifeste, jamais exposée dans les réponses
ni dans l'interface citoyen. Il n'y a donc plus d'écart de contenu à corriger
entre les langues.

### L2 — Granularité des citations

Chaque langue non française est un document unique. Une réponse cite donc
« وثائق البوابة — النسخة العربية » ou « Wathaeq l portail » au lieu du sujet
précis, alors qu'une réponse française cite « Pharmacies et médicaments » ou
« Abonnements et notifications ». La traçabilité existe, mais elle est moins
lisible. La section 5 dépasse 1200 caractères dans les quatre langues : elle est
découpée en plusieurs chunks, ce qui n'aggrave rien mais ne restitue pas le
sujet dans le titre de la source.

### L3 — Tamazight plus mince et lexique à relire

Le tamazight est le corpus le plus court. Sa section 7 énumère quatre
interdictions là où le français en énumère cinq (diagnostic, prescription,
posologie, changement de traitement, dossier médical) : la posologie semble
fondue dans une autre formulation. Le vocabulaire médical tamazight n'est attesté
que très partiellement (le garde-fou de sécurité ne connaît que deux formes) :
une relecture native doit confirmer les termes avant de conclure à une lacune.

### L4 — Relecture native non faite

Les quatre documents traduits portent `"provenance": "ai-assisted"` dans le
manifeste. Le repli extractif cite les phrases source telles quelles : une
tournure imparfaite arrive donc au citoyen sans reformulation. Ce n'est pas une
lacune de couverture : la relecture native reste planifiée comme travail de
qualité de formulation, pas comme mesure de sécurité. Au terme de la relecture,
le champ passe à `native-validated`.

### L5 — Questions rhétoriques dans les corpus darija

Les versions darija (arabe et latine) ajoutent des questions-réponses
rhétoriques (« Wach l portail kayn b l3arabiya? Iye… ») absentes du français.
Elles gonflent la similarité sur des formulations interrogatives et peuvent être
citées comme phrases sources. Risque faible, à arbitrer en relecture.

### L6 — Sujet 8 bloqué partout

Aucune langue ne contient de numéros d'urgence vérifiés. Les cinq variantes sont
`INCOMPLETE` et hors index. Tant que le groupe n'a pas validé les numéros, il
n'y a rien à traduire ni à écrire.

## Plan de rédaction proposé (à valider)

P0 a été exécuté le 2026-12-05 ; les autres actions restent à valider.

| Ordre | Action | Fichiers | Validation |
| --- | --- | --- | --- |
| P0 | **Résolu par décision produit (retrait de la mention), 2026-12-05.** Le paragraphe de provenance n'est pas ajouté aux trois autres langues ; la provenance passe en métadonnée interne `provenance` | `DOC-02-FR-v1.md`, `DOC-ZGH-v1.md`, `knowledge-manifest.json`, `FICHES.md` | décision produit |
| P1 | Relecture native des 7 sections, avec la liste des points clés ci-dessus ; objectif qualité de formulation (pas sécurité) ; au terme, passer `provenance` de `ai-assisted` à `native-validated` | 4 documents multilingues | un locuteur natif par variante |
| P2 | Confirmer ou corriger la liste des interdictions de la §7 tamazight (posologie incluse ?) et le lexique médical | DOC-ZGH §7, `app/ai/safety.py` | locuteur natif + responsable sécurité |
| P3 | Décider du découpage des corpus traduits en 7 fiches par sujet, pour des citations nommées et un chunking homogène | manifeste + 4 documents | décision produit avant toute réécriture |
| P4 | Après validation des numéros d'urgence, compléter les cinq DOC-08 et les indexer ensemble | 5 documents DOC-08 | groupe + relecture native |
| P5 | Après toute modification : réindexer, relancer la batterie de récupération (phases 0–3) et la suite complète | index PostgreSQL + tests | seuils de non-régression |

Contraintes du plan :

- aucune traduction automatique supplémentaire non relue ;
- le contenu reste aligné sur les faits du corpus français, seule source de
  vérité ;
- pas de réécriture P3 sans décision explicite : elle change les identifiants de
  sources et l'index ;
- DOC-08 reste hors index jusqu'à validation des numéros.

## Reproduire l'inventaire

```bash
# tailles par section (script ponctuel, aucun fichier écrit)
.venv/Scripts/python.exe - <<'PY'
from pathlib import Path
import re
base = Path("docs/rag/documents")
for name in ("DOC-AR-v1.md", "DOC-DARIJA-AR-v1.md",
             "DOC-DARIJA-LATIN-v1.md", "DOC-ZGH-v1.md"):
    text = (base / name).read_text(encoding="utf-8")
    parts = re.split(r"^##\s+(\d)\.\s+.*$", text, flags=re.M)
    print(name, {int(parts[i]): len(parts[i + 1].strip())
                 for i in range(1, len(parts) - 1, 2)})
PY
```
