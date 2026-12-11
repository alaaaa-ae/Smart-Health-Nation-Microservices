# G4 demo videos

Four videos recorded on 2026-12-11, without narration, on throwaway accounts and data on one computer. They are cut from
six "takes", each with its own setup. Click-by-click steps: [`RUNBOOK.md`](RUNBOOK.md).

**S1** `ms-ai-grc` · **S2** `ms-certification-dm-ia` · **S3** `ms-macert-soc` · **S4** `ms-mdp-clinique`

## What each video shows

**1. Patient record (S4; takes 1 and 3).** `g4-1-patient-record.mp4`. A patient signs in at G1, opens her dossier, downloads a report and consents
to research. A hospital discharge from G5 then updates the dossier and is published for G3's research warehouse, and a
pharmacist records a dispensation in G2's pharmacy.

**2. AI declaration (S1; take 4).** `g4-2-ai-declaration.mp4`. A researcher declares RadioScan. An agency agent confirms its medium risk class,
checks the requirements and publishes it.

**3. AI certification (S2, reading S1; take 5).** `g4-3-ai-certification.mp4`. The researcher files RadioScan for certification, an evaluator records
a manual evaluation, and the committee grants the certificate shown in the public registry.

**4. Security (S3; takes 2 and 6).** `g4-4-security.mp4`. A receptionist's 52 dossier reads raise alerts that the CERT analyst investigates in
S4's access log. Then a serious incident on certified RadioScan goes to S2, whose committee suspends the certificate and
sends the decision back to S3.

Prepared by `demo.py` before filming: the accounts and starting data, and for takes 5 and 6 the earlier steps in S1 and
S2, through their own APIs. In takes 2 and 3 a script makes the reads and G5's discharge calls, in the terminal. Each
take starts empty, so RadioScan's identifier differs between videos.

## Questions a viewer might ask

| On screen | Why |
|---|---|
| The investigation shows the gateway's IP address | S4 does not trust forwarded headers yet |
| « mÃ©dical » and a user number after « Validé par » | G5's text encoding and data |
| People shown as numbers in S1's and S2's screens | The screens show the account number |
| No impact analysis or CNDP opinion | High risk only, and S1 will not publish a high-risk AI before S2 certifies it, which needs it published |
| Manual evaluation | S2's automatic mode needs an AI to call |

## Run a take

Needs Docker Desktop (3 to 5 GB of memory) and Python 3. The first start of a take takes several minutes and needs the
internet. From `ms-mdp-clinique/demo/`:

```bash
python demo.py up 5       # terminal A: start take 5 (1 to 6); prints its addresses and accounts
python demo.py codes      # terminal B: prints each login code
python demo.py down       # stop and drop the data
```

| Take | Extra commands in terminal A | Sign in with (CIN) |
|---|---|---|
| 1 | `audit` | `CD789012` patient |
| 2 | `reception`, `alerts`, `audit` | `AN700002` CERT analyst |
| 3 | `discharge`, `departure`, `topic A\|B\|C`, `research`, `audit` | `CD789012` patient, `PH700001` pharmacist |
| 4 | | `CH700001` researcher, `AG700001` agency |
| 5 | | `CH700001`, `AG700001`, `CM700001` committee |
| 6 | | `RS700001` hospital security, `AN700002`, `CM700001` |

Rehearsal (Node 22 and Chrome): `python demo.py up N`, then `node rehearse.mjs N` ends with `ALL PASSED`. Run `up N`
again afterwards.

| Problem | Fix |
|---|---|
| `ACTIVE_DOSSIER_EXISTS` or leftovers from an earlier try | `up N` again, restart terminal B, close the private windows |
| No login code appears | Restart `codes`: it was started before the last `up` |
| The wrong person is signed in | After **Déconnexion**, wait for **Connexion G1**; use another browser for a second person |
| A port is in use | Stop the other stack (`verify/` uses the same ports) |

## Scripts

| Script | What it does |
|---|---|
| [`demo.py`](demo.py) | Starts a take's services, loads its data and runs its commands |
| [`rehearse.mjs`](rehearse.mjs) | Clicks through a take in a hidden Chrome, waiting for each result on screen |
| [`../verify/`](../verify/README.md) | End-to-end checks of S4 against real services, apart from the videos |

A rehearsal that ends with `ALL PASSED` means the take's screens and services still work together; otherwise it names the
step that did not happen. It does not replace the service's tests.

Running S4 on its own and its tests: [`../README.md`](../README.md).
