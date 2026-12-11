# Demo video: G4's services and the services around them

Six takes, filmed one at a time and cut together, with no narration. Each take has its own services and data, uses
3 to 4 GB (takes 3 and 5 about 4.5 GB; take 6 about 5 GB), and starts with one command. Other teams' code is built
unchanged. All accounts and data are throwaway. What each video shows, the accounts and what to do when something goes
wrong: [`README.md`](README.md).

## Before filming

- Docker Desktop running, and no other stack up (the `verify/` modes use the same ports).
- Everything below is run from `ms-mdp-clinique/demo/`.
- Use a recorder that captures the whole screen (OBS Studio, for example): Windows' Win+G records one window only.
- Open two terminals (**A** for commands, **B** for `python demo.py codes`, which prints each login code). Make A at
  least 120 characters wide, with large text, so the access log does not wrap.
- Restart B after every `up` (Ctrl+C, then the same command): left running, it misses the new codes.
- Open one private browser window. Takes 3, 4 and 6 need a second one, **in another browser** (below).
- Close every private window between takes: takes 1 and 3 serve different apps at `:5173`.
- Click through each take once by hand before recording it.
- The first `up` of each take builds images and takes several minutes. Do it the day before.
- Rehearse a take: `python demo.py up N`, then `node rehearse.mjs N` (clicks through it in a hidden Chrome and ends
  with `ALL PASSED`). Then `python demo.py up N` again: the rehearsal uses up the data.
- Start over at any point: `python demo.py up N`. Stop everything: `python demo.py down`.
- Times printed by the services are UTC.

| Address | What it is |
|---|---|
| http://localhost:8761 | G1's service registry |
| http://localhost:5173 | G1's space selector (take 1); G2's pharmacy (take 3) |
| http://localhost:5174 | Our patient portal |
| http://localhost:5175 | G4's governance screens, for S1 and S2 (takes 4, 5 and 6) |
| http://localhost:5176 | S3's UI (takes 2 and 6) |
| http://localhost:8081 | Our stored data (mongo-express) |

## Take 1: a patient and their dossier (G1)

`python demo.py up 1`, and `python demo.py codes` in terminal B.

| # | You do | The viewer sees |
|---|---|---|
| 1 | Open `:8761` | G1's registry listing `MS-MDP-CLINIQUE`, `API-GATEWAY`, `MS-IDENTITE-INS` |
| 2 | Open `:5173`, **Se connecter**, CIN `CD789012`, the code from B | G1's login, then one tile: **Mon dossier médical** |
| 3 | **Ouvrir** | Our portal opens in a new tab, already signed in (no second code) |
| 4 | Scroll to **Consultations**, **Télécharger**, open the file | The document, from our storage |
| 5 | **Consentement**, tick the box | The research consent on |
| 6 | Open `:8081/db/mdp/patients/%22pat-900%22`, scroll to `research_consent` | `granted: true`, `updated_by: 'patient'` |
| 7 | A: `python demo.py audit 8` | Her reads, the download and the consent change in our access log |
| 8 | Optional: **Déconnexion** in the portal, wait 15 s, reload the selector tab | The selector asks to sign in (G1's single logout) |

## Take 2: suspicious access (S3)

`python demo.py up 2`, and `python demo.py codes` in terminal B.

| # | You do | The viewer sees |
|---|---|---|
| 1 | A: `python demo.py reception` | A receptionist signs in and 52 patients scroll past |
| 2 | A: `python demo.py alerts` (about 1 minute) | Two alerts, queued then `SENT`; what we send holds no name and no INS |
| 3 | Open `:5176`, sign in with CIN `AN700002`, the code from B | S3's CERT analyst dashboard |
| 4 | **File des incidents**, open the incident, tab **Alertes regroupées** | Both alerts, from `ms-mdp-clinique`, grouped by S3 |
| 5 | **Qualifier l'incident**, type a justification, **Qualifier** | Status changes (required before investigating) |
| 6 | Tab **Enquête M4** (already filled in), **Lancer l'enquête** | 104 accesses, read live from our audit log through G1's gateway |
| 7 | A: `python demo.py audit 6` | `ms-macert-soc … forensic_search`: S3's reading is logged too |

The investigation's IP column shows the gateway's address, not the receptionist's computer: we record who connected to
us and do not trust forwarded headers yet (`conventions.md` §4).

## Take 3: hospital discharge, pharmacy and research (G5, G2, G3)

`python demo.py up 3`, and `python demo.py codes` in terminal B. The pharmacist needs a private window in **another
browser** than the patient's (Edge beside Chrome, for example): in the same one, G1's single sign-on signs the pharmacy
in as Salma. A second private window of the same browser is not enough, private windows share their sign-in.

| # | You do | The viewer sees |
|---|---|---|
| 1 | Open `:5174`, CIN `CD789012`, **Consentement**, tick the box. **Before step 3**, or nothing reaches G3 | Consent on |
| 2 | A: `python demo.py discharge` | The doctor's steps in G5's real service, each answered (no G5 screen in this stack, so a script calls its API) |
| 3 | A: `python demo.py departure` | Invoice, departure, then what we merged into the dossier |
| 4 | A: `python demo.py topic B`, then `python demo.py topic A` | G5's message to us, then ours for research |
| 5 | A: `python demo.py research` | G3 accepted it: a pseudonym in its Rabat region, her name and INS nowhere in its database |
| 6 | Reload the portal, scroll to **Consultations** | Stay finished, discharge report, two new prescriptions |
| 7 | Other browser: `:5173/pharmacien/dispensation`, **Se connecter**, CIN `PH700001`, the code from B | G2's pharmacy, signed in as Hind in Pharmacie Agdal |
| 8 | **CIN du patient** `CD789012`, **Chercher les prescriptions** | Her coverage (from G1) and her active prescriptions, read live from us |
| 9 | Pick **Paracétamol** (`pres-g5-…`), product `PARA-500`, quantity 15, 5 days, **Confirmer la remise** | « Remise enregistrée », « Délivrance transmise » |
| 10 | A: `python demo.py topic C` | The message G2's service published, on its private-pharmacy topic |
| 11 | Reload the portal | **Dispensé le …** under Paracétamol |
| 12 | A: `python demo.py audit 14` | The pharmacist's read and the recorded dispensation in our access log |
| 13 | A: `python demo.py topic A`, then `python demo.py research` | A second message, ingested by G3 too |

Do steps 8 and 9 within 10 minutes of each other: after that G2's pharmacy forgets the search, and step 8 has to be
done again.

Two things visible on screen come from G5's side: a section title reads « Compte rendu mÃ©dical validÃ© » (their
encoding), and « Validé par : » shows a user number.

## Take 4: declaring an AI and publishing it (S1)

`python demo.py up 4`, and `python demo.py codes` in terminal B. Use two private windows in **two different browsers**:
one for the researcher, one for the agency agent. Nobody signs out. Open only the addresses and menu entries given
here: S2 is not running in this take, so its pages show an error, and so does **Registre des IA** (below).

| # | You do | The viewer sees |
|---|---|---|
| 1 | Open `:8761` | G1's registry listing `MS-AI-GRC` |
| 2 | Browser 1: `:5175/ai-grc/my-ais`, **Connexion G1**, CIN `CH700001`, the code from B | The researcher's AI systems, none yet |
| 3 | **Nouvelle déclaration**: RadioScan, `2.0`, CHU Ibn Sina Rabat, **Public**, a line each for use and training data; clinical decision **Oui**, human oversight **Oui**, patient impact **Faible**; **Créer la déclaration** | « Déclaration complète », sent to the agency's queue |
| 4 | Browser 2: `:5175/ai-grc/review`, **Connexion G1**, CIN `AG700001`, the code from B | RadioScan waiting, pre-classified **Risque modéré** |
| 5 | **Examiner**, **Réclamer ce dossier** | The file is hers to classify |
| 6 | **Valider la classe** | The compliance requirements |
| 7 | Set the three requirements to **Conforme**, one after the other | Each one dated |
| 8 | **Publier au registre** | « Système d’IA publié au registre », **Enregistré** |
| 9 | Browser 1: **Fermer**, **Actualiser** | The same AI, **Enregistré**, with **Ouvrir dans S2** (do not click it) |
| 10 | **Notifications AI-GRC** | Published, and an invitation to ask S2 for certification |

The AI is **medium** risk on purpose. For a high-risk one, S1 refuses to publish until « Certification préalable » is
marked compliant, while S2 certifies only AIs that S1 has already published; so the impact analysis and the simulated
CNDP opinion, which exist only for high risk, are not in this take.

## Take 5: certifying the AI (S2, S1)

`python demo.py up 5`, and `python demo.py codes` in terminal B. The setup first registers RadioScan in S1 through its
own API (what take 4 shows), and writes the three files to upload into `ms-mdp-clinique/demo/files/`. One private
window for all three people. After each **Déconnexion**, wait until the public registry shows **Connexion G1** before
clicking it, or the same person is signed in again.

| # | You do | The viewer sees |
|---|---|---|
| 1 | `:5175/ai-grc/my-ais`, **Connexion G1**, CIN `CH700001`, the code from B | The researcher's RadioScan, **Enregistré** in S1 |
| 2 | **Ouvrir dans S2**, **Ouvrir le dossier** | A draft certification file; S2 read the name and risk class from S1 |
| 3 | **Documentation technique**, choose `documentation-technique.pdf`, **Ajouter la pièce**. Then **Résultats de tests internes**, `tests-internes.pdf`, **Ajouter la pièce** | Both required documents in the file |
| 4 | **Soumettre le dossier** | **Soumis**, handed to the agency |
| 5 | **Déconnexion**, **Connexion G1**, CIN `AG700001` | The agency evaluator |
| 6 | **Jeux de test scellés**: name it, number of samples `4`, choose `jeu-thorax.csv`, **Déposer le jeu scellé** | A sealed test set, only its description visible |
| 7 | **Dossiers à instruire**, **Instruire**, **Prendre en charge**, **Accepter pour évaluation**, **Ouvrir l'évaluation** | The file under evaluation |
| 8 | **Créer l'évaluation** (manual), **Enregistrer les résultats**, **Finaliser le rapport** | Each threshold **Conforme**, the report frozen |
| 9 | **Déconnexion**, **Connexion G1**, CIN `CM700001`; **Décisions**, **Examiner** | The committee member reads the frozen report |
| 10 | Keep **Accorder la certification**, a justification, **Enregistrer la décision** | Certificate `CERT-IA-…` |
| 11 | **Registre public** | RadioScan, its certificate, **Certifié** |

The evaluation is **manual**, with the values the form already holds: S2's automatic mode needs an AI to call, and
there is none. The upload field announces « PDF, CSV, JSON, TXT, MD », but S2 accepts PDF, DOCX, CSV, ZIP and JSON.

## Take 6: a serious incident on a certified AI (S3, S2, S1)

`python demo.py up 6`, and `python demo.py codes` in terminal B. The setup first registers RadioScan in S1 and has S2
certify it, through their own APIs, and prints those steps and RadioScan's identifier in A. Two browsers: **browser 1**
for the hospital and the CERT, **browser 2** for the certification committee.

| # | You do | The viewer sees |
|---|---|---|
| 1 | Show A, at the end of `up 6` | RadioScan declared and published in S1, then certified by S2, and its identifier |
| 2 | Browser 2: `:5175/certification/registry`, without signing in | The public registry: RadioScan, its certificate, **Certifié** |
| 3 | Browser 1: `:5176`, sign in with CIN `RS700001`, the code from B | The hospital security officer's space |
| 4 | **Déclarer un incident**, **Incident d’IA**, **Suivant**. Title, detection time, **Grave**, systems touched, description, and paste the identifier from A. **Suivant**, **Suivant**, tick the box, **Envoyer la déclaration** | « Votre incident a bien été déclaré », with its number |
| 5 | Close **every** private window of browser 1, open a new one: `:5176`, CIN `AN700002` | The CERT analyst's dashboard |
| 6 | **File des incidents**, open it, **Qualifier l’incident**, a justification, **Qualifier et notifier S2** | Qualified: this is what sends it to S2 |
| 7 | Tab **Notification M2** (allow 10 s) | Sent, acknowledged by S2 (`DOS-CERT-…`), « En examen par le comité » |
| 8 | Browser 2: **Connexion G1**, CIN `CM700001`; **Incidents et suspensions**, **Inspecter** | The case S3 opened, on a **Certifié** AI, with its certificate |
| 9 | Keep **CONFIRMED**, a justification, **Enregistrer la résolution**; after 10 s **Inspecter** again, scroll down | **Suspension confirmée**; both messages to S3 **Acquitté** |
| 10 | Back to browser 1, touch nothing | Within 10 s S3 adds « Certificat suspendu » with the committee's reason |
| 11 | Browser 2: **Registre public** | RadioScan, **Suspendu** |

## What connects to us

"Run" means seen working locally on 2026-12-10 (G2: 2026-12-11, its code as of `2b3e667c`). "Read" means checked in
their code only.

| Service | What goes which way | Works? | Known by | Take |
|---|---|---|---|---|
| G1 identity | Its tokens to us; we ask it for our own token | Yes | Run | 1, 2, 3 |
| G1 registry | We register | Yes | Run | 1, 2, 3 |
| G1 gateway | Calls to us pass through it | Yes | Run | 1, 2, 3 |
| G1 space selector | Links a patient to our portal | Yes | Run | 1 |
| S3 `ms-macert-soc` and its UI | Our alerts to S3; S3 reads our audit log | Yes | Run | 2 |
| G5 `ms-hospital-discharge` | It reads our dossier; its discharge reaches us on Topic B | Yes | Run | 3 |
| G5 `ms-health-data-exchange` | It would read our dossier and documents (its default is mock data) | Not known | Read | none |
| G5 `ms-medical-scribe` | Nothing: its publication to us is simulated. Its AI is an external service (Groq) | No link | Read | none |
| G2 `ms-pharmacy-sentinel` | It reads active prescriptions; dispensations to us on Topic C (two topics, one per sector) | Yes (private sector run; public by our tests only) | Run | 3 |
| G3 `ms-entrepot-omop` | Consumes Topic A (run); can call `/stats` (off by default, not run) | Yes for Topic A | Run | 3 |
| `ms-ia-fraude` | Would read dossiers; simulated by default | **No** | Read | none |

## To ask the other teams

- **G2:** nothing blocking. When convenient, remove the second `fhir` in `/fhir/v1/mdp/fhir/...`
  (`DispensationClients.FHIR_PATH`), so that we can drop our second route.
- **Whoever runs the Kafka broker:** add `g2.dispensation.private.completed` and `g4.dispensation.public.completed`
  to `scripts/create-kafka-topics.sh` (it creates only the old single topic).
- **S1 (`ms-ai-grc`):** the registry (`GET /api/v1/ai-grc/registry`) answers 500 whenever the search box is empty
  (`lower(bytea) does not exist`): in `AiSystemRepository.searchRegistry`, write `cast(:q as string)` for `:q`.
- **G5:** fix the mis-encoded title; make `eventId` unique; turn the publisher on for the deployment; close the stay
  at discharge.
- **Fraud service:** call `/fhir/v1/mdp/...`, and agree which token it uses.

## What differs from the deployment

Plain `localhost` addresses instead of the server's; login codes read from a log instead of e-mail; short waits for
the alerts (take 2) and short tokens (take 1, so that logout shows quickly); G5 on an in-memory database without its
Scribe; of G3, only its Kafka consumer and database. Of G2 (take 3): its pharmacy is not in G1's registry, and its
office, pharmacist assignment, catalogue and stock are rows `demo.py` writes into its database. G2 reads prescriptions
at a path with `fhir` twice, which we answer as well as our own. Take 4: S1 and the governance screens are built from
`ai-grc.Dockerfile` and `governance-ui.Dockerfile` here (their sources unchanged), and G1 is told to accept the screens'
sign-in at `:5175`. Takes 5 and 6: S1 as in take 4, and S2 with the file storage image of its own compose
(`scnd/minio-mirror`). Take 5: RadioScan is registered by `demo.py` and the uploaded files are made by it. Take 6: RadioScan is registered and certified by `demo.py` before filming; S2 sends its decisions to S3
every 5 s instead of 30 s.
