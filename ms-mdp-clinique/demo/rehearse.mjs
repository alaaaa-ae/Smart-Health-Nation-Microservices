// Rehearses one take of RUNBOOK.md in headless Chrome: the same commands and the same clicks, with
// screenshots. Run it on the day of filming, then bring the take up again for fresh data.
//
//   python demo.py up 1 && node rehearse.mjs 1        (2 and 3 the same way)
//
// Node 22 or later, no dependencies. SHOTS=folder chooses where the screenshots go.
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { check, clickIntoNewTab, failures, openTab, send, sleep, startChrome, waitFor } from '../verify/browser.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const [SELECTOR, PORTAL, S3_UI, STORE, GATEWAY, REGISTRY] = ['5173', '5174', '5176', '8081', '8080', '8761']
  .map((port) => `http://localhost:${port}`);
const GOVERNANCE = 'http://localhost:5175';
const PHARMACY = SELECTOR; // take 3 has no selector: G2's web app uses its port, the one G1 allows it to return to
const OUT = mkdtempSync(path.join(tmpdir(), 'mdp-demo-'));
const SHOTS = process.env.SHOTS ? path.resolve(process.env.SHOTS) : OUT;
mkdirSync(SHOTS, { recursive: true });

const tabs = [];
const shot = (tab, name) => tab.screenshot(path.join(SHOTS, `${name}.png`));

function run(command, args, label) {
  const result = spawnSync(command, args, { cwd: HERE, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
  if (label) console.log(`\n----- ${label}\n${result.stdout}${result.stderr}`);
  return result;
}

function demo(...args) {
  const result = run('python', ['-X', 'utf8', 'demo.py', ...args], `demo.py ${args.join(' ')}`);
  check(`demo.py ${args.join(' ')}`, result.status === 0, result.status === 0 ? '' : `exit ${result.status}`);
  return result.stdout;
}

const docker = (...args) => run('docker', ['compose', '-p', 'mdp-demo', ...args]);
const oneTimeCodes = () =>
  [...docker('logs', '--no-color', 'ms-identite-ins').stdout.matchAll(/One-time password for \S+ \(account \d+\): (\d+)/g)]
    .map((match) => match[1]);
const mongo = (script) =>
  run('docker', ['exec', 'mdp-demo-mongo-1', 'mongosh', 'mdp', '--quiet', '--eval', script]).stdout.trim();

/** A tab with its own cookies, like a separate person's browser. */
async function newPerson() {
  const { browserContextId } = await send('Target.createBrowserContext');
  const tab = await openTab(browserContextId);
  await send('Emulation.setDeviceMetricsOverride',
    { width: 1366, height: 850, deviceScaleFactor: 1, mobile: false }, tab.sessionId);
  tabs.push(tab);
  return tab;
}

/** G1's two login pages: CIN, then the one-time code from the identity log. */
async function enterCinAndCode(tab, cin) {
  await waitFor("G1's login page", async () => (await tab.url()).startsWith(`${GATEWAY}/login`) && tab.exists('#cin'), 30);
  const before = oneTimeCodes().length;
  await tab.fill('#cin', cin);
  await tab.clickButton('Recevoir un code par e-mail');
  await waitFor('the code page', () => tab.exists('#code'));
  const code = await waitFor('a one-time code', () => {
    const codes = oneTimeCodes();
    return codes.length > before && codes.at(-1);
  });
  await tab.fill('#code', code);
  await tab.clickButton('Se connecter');
}

const has = (tab, ...words) => async () => {
  const text = await tab.text();
  return words.every((word) => text.toLowerCase().includes(word.toLowerCase()));
};

/** Clicks the first button or link whose text contains the label. */
const press = (tab, label) => waitFor(`« ${label} »`, () => tab.evaluate(`(() => {
  const found = [...document.querySelectorAll('button, a, [role=tab], tr')]
    .find((e) => !e.disabled && e.textContent.includes(${JSON.stringify(label)}));
  if (found) found.click();
  return !!found;
})()`), 30);

/** Types into a React field found by its label. */
const type = (tab, label, value) => tab.evaluate(`(() => {
  const field = [...document.querySelectorAll('label')].find((l) => l.textContent.includes(${JSON.stringify(label)}));
  const input = field.querySelector('input, textarea') ?? document.getElementById(field.htmlFor);
  const proto = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  Object.getOwnPropertyDescriptor(proto, 'value').set.call(input, ${JSON.stringify(value)});
  input.dispatchEvent(new Event('input', { bubbles: true }));
})()`);

async function storedData(tab, collection, id, name) {
  await tab.navigate(`${STORE}/db/mdp/${collection}/%22${id}%22`);
  await waitFor('the stored document', () => tab.exists('.CodeMirror-code'), 30);
  await sleep(1000);
  await shot(tab, name);
}

/** G1's registry page: our service must be listed there, since that is how the gateway finds it. */
async function registry(name) {
  const tab = await newPerson();
  await tab.navigate(`${REGISTRY}/`);
  await waitFor('ms-mdp-clinique in the registry', has(tab, 'MS-MDP-CLINIQUE', 'API-GATEWAY'), 60);
  await shot(tab, name);
  check("our service is registered in G1's registry", true);
}

// ------------------------------------------------------------------ take 1: citizen and access

async function take1() {
  await registry('1-00-registry');
  const selector = await newPerson();
  await selector.navigate(`${SELECTOR}/`);
  await waitFor('the sign-in button', () => selector.exists('.login-action'), 60);
  await shot(selector, '1-01-selector-signed-out');
  await selector.click('.login-action');
  await enterCinAndCode(selector, 'CD789012');
  await waitFor('the tiles', () => selector.exists('a.partner-card'), 60);
  await shot(selector, '1-02-selector-signed-in');

  const codes = oneTimeCodes().length;
  const portal = await clickIntoNewTab(selector, `a.partner-card[href="${PORTAL}/"]`);
  tabs.push(portal);
  await send('Emulation.setDeviceMetricsOverride',
    { width: 1366, height: 850, deviceScaleFactor: 1, mobile: false }, portal.sessionId);
  await waitFor('the dossier', has(portal, 'Salma', 'Benali'), 60);
  check('the tile opens the dossier with no second code', oneTimeCodes().length === codes);
  await shot(portal, '1-03-portal-dossier');

  await portal.evaluate("document.querySelector('.encounter-card button').scrollIntoView({block:'center'})");
  await shot(portal, '1-04-portal-visit');
  await portal.click('.encounter-card button');
  await waitFor('the download', () => portal.log.find((e) => e.url.includes('/files/') && e.status === 200), 30);
  check('a document downloads from our storage', true);

  await press(portal, 'Consentement');
  await waitFor('the toggle', () => portal.evaluate(
    "!!document.querySelector('input[type=checkbox]') && !document.querySelector('input[type=checkbox]').disabled"));
  await shot(portal, '1-05-consent-off');
  await portal.click('input[type=checkbox]');
  await waitFor('the stored consent', () =>
    mongo("print(db.patients.findOne({_id:'pat-900'}).research_consent.granted)") === 'true');
  await sleep(500);
  await shot(portal, '1-06-consent-on');
  check('the consent is stored', true);
  const store = await newPerson();
  await storedData(store, 'patients', 'pat-900', '1-07-stored-patient');
  demo('audit', '8');

  await press(portal, 'Déconnexion');
  await waitFor('the portal to be signed out', () => portal.url().then((url) => url.startsWith(`${GATEWAY}/login`) || url === `${PORTAL}/`), 30);
  await sleep(15000); // the selector renews its 70 s token about every 10 s
  await selector.reload();
  await waitFor('the selector to ask to sign in', () => selector.exists('.login-action'), 60);
  await shot(selector, '1-08-selector-after-portal-logout');
  check('logging out in the portal ends the selector session too (G1 single logout)', true);
}

// ------------------------------------------------------------------ take 2: security

async function take2() {
  demo('reception');
  demo('alerts');
  const analyst = await newPerson();
  await analyst.navigate(`${S3_UI}/`);
  await sleep(2000);
  await shot(analyst, '2-01-s3-signed-out');
  if (!(await analyst.url()).startsWith(GATEWAY)) await press(analyst, 'Se connecter');
  await enterCinAndCode(analyst, 'AN700002');
  await waitFor("the analyst's dashboard", has(analyst, 'File des incidents'), 60);
  await sleep(1500);
  await shot(analyst, '2-02-s3-dashboard');
  await press(analyst, 'File des incidents');
  await waitFor('the incident in the queue', has(analyst, 'INC-'), 30);
  await shot(analyst, '2-03-s3-queue');
  await press(analyst, 'INC-');
  await waitFor('the incident', has(analyst, 'Chronologie'), 30);
  await sleep(1000);
  await shot(analyst, '2-04-s3-incident');
  await press(analyst, 'Alertes regroupées');
  await sleep(1000);
  await shot(analyst, '2-05-s3-our-alerts');
  await press(analyst, 'Qualifier l’incident');
  await waitFor('the qualification window', has(analyst, 'Justification'), 20);
  await type(analyst, 'Justification', 'Un compte d’accueil a ouvert plus de 50 dossiers en quelques minutes.');
  await shot(analyst, '2-06-s3-qualify');
  await analyst.evaluate(`[...document.querySelectorAll('button')]
    .find((b) => ['Qualifier', 'Qualifier et notifier S2'].includes(b.textContent.trim())).click()`);
  await sleep(2500);
  await press(analyst, 'Enquête M4');
  await waitFor('the investigation form', has(analyst, 'Motif de l’enquête'), 20);
  await shot(analyst, '2-07-s3-investigation-form');
  await press(analyst, 'Lancer l’enquête');
  await waitFor('the result', has(analyst, 'AUD-'), 60);
  await sleep(1500);
  await analyst.evaluate("window.scrollTo(0, document.body.scrollHeight)");
  await shot(analyst, '2-08-s3-investigation-result');
  const total = Number((await analyst.text()).match(/sur (\d+)/)?.[1] ?? 0);
  check('S3 shows all the accesses it read from our log, more than one of our pages', total === 104, total);
  demo('audit', '6');
  const store = await newPerson();
  await store.navigate(`${STORE}/db/mdp/macert_alerts`);
  await waitFor('our alerts', has(store, 'ACCES_ANORMAL'), 30);
  await shot(store, '2-09-stored-alerts');
}

// ------------------------------------------------------------------ take 3: discharge and research

/** G3's real consumer must have accepted that many of our messages into its Rabat region. */
function researchIngested(messages) {
  const out = demo('research');
  const accepted = out.match(/kafka +P-[0-9A-F]{8} +accepte +region_rabat/g)?.length ?? 0;
  check(`G3 stored ${messages} of our message(s), pseudonymised`,
    accepted === messages && out.includes('none of them is there'), accepted);
}

/** G2's pharmacy, clicked as the pharmacist would: find her by CIN, pick the discharge's Paracétamol, hand it over. */
async function dispenseAtPharmacy() {
  // Its own browser: in Salma's, G1's single sign-on would sign the pharmacy in as her.
  const pharmacist = await newPerson();
  await pharmacist.navigate(`${PHARMACY}/pharmacien/dispensation`);
  await press(pharmacist, 'Se connecter');
  await enterCinAndCode(pharmacist, 'PH700001');
  await waitFor('the patient search', () => pharmacist.exists('#dispensation-cnie'), 60);
  await shot(pharmacist, '3-03-pharmacy-signed-in');
  await pharmacist.fill('#dispensation-cnie', 'CD789012');
  await press(pharmacist, 'Chercher les prescriptions');
  await waitFor('her prescriptions, read from us', has(pharmacist, 'Droits AMO ouverts', 'pres-g5-'), 60);
  await pharmacist.evaluate(`[...document.querySelectorAll('.dispensation-option')]
    .find((e) => e.textContent.includes('Paracétamol') && e.textContent.includes('pres-g5-'))
    .querySelector('input').click()`);
  await waitFor('the stock list', () => pharmacist.evaluate(
    "[...document.querySelectorAll('select[name=medicationId] option')].some((o) => o.textContent.includes('PARA-500'))"), 30);
  await pharmacist.evaluate(`(() => {
    const select = document.querySelector('select[name=medicationId]');
    const wanted = [...select.options].find((o) => o.textContent.includes('PARA-500')).value;
    Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set.call(select, wanted);
    select.dispatchEvent(new Event('change', { bubbles: true }));
  })()`);
  await type(pharmacist, 'Quantité remise', '15');
  await type(pharmacist, 'Jours de traitement', '5');
  await shot(pharmacist, '3-04-pharmacy-prescription');
  await press(pharmacist, 'Confirmer la remise');
  await waitFor('the pharmacy to send it', has(pharmacist, 'Remise enregistrée', 'Délivrance transmise'), 90);
  await shot(pharmacist, '3-05-pharmacy-done');
  check("G2's pharmacy read our prescription and sent its dispensation", true);
}

async function take3() {
  const patient = await newPerson();
  await patient.navigate(`${PORTAL}/`);
  await enterCinAndCode(patient, 'CD789012');
  await waitFor('the dossier', has(patient, 'Salma', 'Benali'), 60);
  await shot(patient, '3-01-portal-before');
  await press(patient, 'Consentement');
  await waitFor('the toggle', () => patient.evaluate(
    "!!document.querySelector('input[type=checkbox]') && !document.querySelector('input[type=checkbox]').disabled"));
  await patient.click('input[type=checkbox]');
  await waitFor('the stored consent', () =>
    mongo("print(db.patients.findOne({_id:'pat-900'}).research_consent.granted)") === 'true');

  demo('discharge');
  demo('departure');
  demo('topic', 'B');
  demo('topic', 'A');
  researchIngested(1);

  await patient.navigate(`${PORTAL}/dossier`);
  await waitFor('the discharge in the portal', has(patient, 'Ordonnance de sortie'), 60);
  await patient.evaluate(`[...document.querySelectorAll('.sub-block')]
    .find((e) => e.textContent.includes('Ordonnance de sortie')).scrollIntoView({block:'start'})`);
  await shot(patient, '3-02-portal-discharge-report');
  await dispenseAtPharmacy();
  const sent = demo('topic', 'C');
  check("the message on Topic C is G2's own", sent.includes('urn:healthnation:pharmacy:dispensation'));
  await patient.reload();
  await waitFor('the dispensation in the portal', has(patient, 'Dispensé le'), 60);
  await patient.evaluate(`[...document.querySelectorAll('li, p, span, div')]
    .find((e) => !e.children.length && e.textContent.includes('Dispensé le')).scrollIntoView({block:'center'})`);
  await shot(patient, '3-06-portal-dispensation');
  demo('topic', 'A');
  researchIngested(2);
  const log = demo('audit', '14');
  check('our access log shows the pharmacy read and the recorded dispensation',
    log.includes('pharmacy_read') && log.includes('dispensation_recorded'));
}

// ------------------------------------------------------------------ take 4: declare and publish an AI (S1)

/** Types or chooses in a React input, textarea or select found by its selector. */
const set = (tab, selector, value) => waitFor(selector, () => tab.evaluate(`(() => {
  const field = document.querySelector(${JSON.stringify(selector)});
  if (!field) return false;
  const proto = { TEXTAREA: HTMLTextAreaElement, SELECT: HTMLSelectElement }[field.tagName] ?? HTMLInputElement;
  Object.getOwnPropertyDescriptor(proto.prototype, 'value').set.call(field, ${JSON.stringify(value)});
  field.dispatchEvent(new Event(field.tagName === 'SELECT' ? 'change' : 'input', { bubbles: true }));
  return true;
})()`), 30);

/** Opens one of the screens and signs in there: G1 sends the person back to the same page. */
async function openAs(path, cin) {
  const tab = await newPerson();
  await tab.navigate(`${GOVERNANCE}${path}`);
  await press(tab, 'Connexion G1');
  await enterCinAndCode(tab, cin);
  await waitFor('the signed-in screen', has(tab, 'Déconnexion'), 60);
  return tab;
}

async function declareAi(tab) {
  await press(tab, 'Nouvelle déclaration');
  await set(tab, '#ai-name', 'RadioScan');
  await set(tab, '#ai-version', '2.0');
  await set(tab, '#ai-org', 'CHU Ibn Sina Rabat');
  await set(tab, '#ai-sector', 'true');
  await set(tab, '#ai-use', 'Aide à la lecture des radiographies du thorax.');
  await set(tab, '#ai-training', 'Radiographies anonymisées du CHU, 2022 à 2025.');
  await set(tab, '#ai-clinical', 'true');
  await set(tab, '#ai-oversight', 'true');
  await set(tab, '#ai-impact', 'LOW');
  await shot(tab, '4-01-declaration-form');
  await press(tab, 'Créer la déclaration');
  await waitFor('the declaration to be complete', has(tab, 'Déclaration complète'), 30);
  await shot(tab, '4-02-declared');
}

async function reviewAndPublish(tab) {
  await waitFor('the declaration in the queue', has(tab, 'RadioScan'), 30);
  await shot(tab, '4-03-agency-queue');
  // Not press(): the table row contains the same word and does nothing when clicked.
  await waitFor('the « Examiner » link', () => tab.exists('a[href^="/ai-grc/review/"]'), 30);
  await tab.click('a[href^="/ai-grc/review/"]');
  await press(tab, 'Réclamer ce dossier');
  await waitFor('the classification form', () => tab.exists('#validated-class'), 30);
  await shot(tab, '4-04-claimed');
  await press(tab, 'Valider la classe');
  await waitFor('the requirements', has(tab, 'Exigences de conformité'), 30);
  const count = await tab.evaluate("document.querySelectorAll('.ai-grc-requirement select').length");
  for (let i = 0; i < count; i += 1) {
    const done = () => tab.evaluate("[...document.querySelectorAll('.ai-grc-requirement select')]"
      + ".filter((s) => s.value === 'COMPLIANT').length");
    await tab.evaluate(`(() => {
      const select = [...document.querySelectorAll('.ai-grc-requirement select')][${i}];
      Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set.call(select, 'COMPLIANT');
      select.dispatchEvent(new Event('change', { bubbles: true }));
    })()`);
    await waitFor('the requirement to be saved', async () => (await done()) === i + 1, 30);
    await sleep(500);
  }
  await shot(tab, '4-05-requirements');
  await press(tab, 'Publier au registre');
  await waitFor('the publication', has(tab, 'publié au registre'), 30);
  await shot(tab, '4-06-published');
}

async function take4() {
  await registry('4-00-registry');
  // Two people, two browsers: nobody signs out, and S2's pages (not running in this take) are never opened.
  const researcher = await openAs('/ai-grc/my-ais', 'CH700001');
  await declareAi(researcher);
  const agent = await openAs('/ai-grc/review', 'AG700001');
  await reviewAndPublish(agent);
  await press(researcher, 'Fermer');
  await press(researcher, 'Actualiser');
  await waitFor('the AI to show as registered', has(researcher, 'Ouvrir dans S2'), 30);
  await shot(researcher, '4-07-researcher-registered');
  await press(researcher, 'Notifications AI-GRC');
  await waitFor("S1's notification", has(researcher, 'publiée dans le registre'), 30);
  await shot(researcher, '4-08-researcher-notified');
  check("S1's screens declare and publish an AI against the real service", true);
}

// ------------------------------------------------------------------ take 5: certify the AI (S2)

/** Chooses one of demo/files/ in a file input, as the file dialog would. */
const choose = (tab, selector, name) => tab.evaluate(`(() => {
  const input = document.querySelector(${JSON.stringify(selector)});
  const bytes = Uint8Array.from(atob('${readFileSync(path.join(HERE, 'files', name)).toString('base64')}'), (c) => c.charCodeAt(0));
  const files = new DataTransfer();
  files.items.add(new File([bytes], ${JSON.stringify(name)}));
  input.files = files.files;
  input.dispatchEvent(new Event('change', { bubbles: true }));
})()`);

/** One browser for the three people: S2 runs here, so « Déconnexion » lands on its public registry. */
async function nextPerson(tab, cin) {
  await press(tab, 'Déconnexion');
  await waitFor('G1 to send us back signed out', async () =>
    (await tab.url()) === `${GOVERNANCE}/certification/registry` && has(tab, 'Connexion G1')(), 60);
  await sleep(1500);
  await press(tab, 'Connexion G1');
  await enterCinAndCode(tab, cin);
  await waitFor('the signed-in screen', has(tab, 'Déconnexion'), 60);
}

async function follow(tab, selector) {
  await waitFor(selector, () => tab.exists(selector), 30);
  await tab.click(selector);
}

async function take5() {
  const tab = await openAs('/ai-grc/my-ais', 'CH700001');
  await waitFor('RadioScan, registered in S1', has(tab, 'RadioScan', 'Ouvrir dans S2'), 30);
  await shot(tab, '5-01-registered-in-s1');
  await follow(tab, 'a[href^="/certification/dossiers/mine?aiId="]');
  await waitFor('the AI identifier filled in', () => tab.evaluate("!!document.querySelector('#open-ai-id')?.value"), 30);
  await press(tab, 'Ouvrir le dossier');
  await waitFor('the new file', () => tab.exists('#doc-file-input'), 30);
  await shot(tab, '5-02-file-opened');
  await choose(tab, '#doc-file-input', 'documentation-technique.pdf');
  await press(tab, 'Ajouter la pièce');
  await waitFor('the first document', has(tab, 'documentation-technique.pdf', 'ajoutée au dossier'), 30);
  await set(tab, '#doc-type-select', 'INTERNAL_TEST_RESULTS');
  await choose(tab, '#doc-file-input', 'tests-internes.pdf');
  await press(tab, 'Ajouter la pièce');
  await waitFor('the second document', has(tab, 'tests-internes.pdf'), 30);
  await shot(tab, '5-03-documents');
  await press(tab, 'Soumettre le dossier');
  await waitFor('the submission', has(tab, 'Dossier soumis'), 30);
  await shot(tab, '5-04-submitted');

  await nextPerson(tab, 'AG700001');
  await press(tab, 'Jeux de test scellés');
  await waitFor('the test set form', () => tab.exists('#ts-file'), 30);
  await set(tab, '#ts-name', 'Radiographies du thorax');
  await set(tab, '#ts-count', '4');
  await choose(tab, '#ts-file', 'jeu-thorax.csv');
  await press(tab, 'Déposer le jeu scellé');
  await waitFor('the sealed test set', has(tab, 'Catalogue des jeux de test (1)'), 30);
  await shot(tab, '5-05-test-set');
  await press(tab, 'Dossiers à instruire');
  await follow(tab, 'table a[href^="/certification/dossiers/"]');
  await press(tab, 'Prendre en charge');
  await press(tab, 'Accepter pour évaluation');
  await follow(tab, 'a[href$="/evaluation"]');
  await waitFor('the sealed set, already chosen', () => tab.evaluate("!!document.querySelector('#eval-testset')?.value"), 30);
  await press(tab, 'Créer l\'évaluation');
  await waitFor('the results form', has(tab, 'Saisie manuelle des résultats'), 30);
  await shot(tab, '5-06-manual-results');
  await press(tab, 'Enregistrer les résultats');
  await press(tab, 'Finaliser le rapport');
  await waitFor('the final report', has(tab, 'Finalisée le', 'Seuils atteints'), 30);
  await shot(tab, '5-07-finalized');

  await nextPerson(tab, 'CM700001');
  await press(tab, 'Décisions');
  await waitFor('the file waiting for a decision', has(tab, 'RadioScan', 'Examiner'), 30);
  await press(tab, 'Examiner');
  await waitFor('the decision form', () => tab.exists('#decision-justification'), 30);
  await shot(tab, '5-08-committee');
  await set(tab, '#decision-justification', 'Seuils atteints pour la classe de risque.');
  await press(tab, 'Enregistrer la décision');
  await waitFor('the certificate', has(tab, 'CERT-IA-'), 30);
  await shot(tab, '5-09-decided');
  await press(tab, 'Registre public');
  await waitFor('RadioScan in the public registry', has(tab, 'RadioScan', 'Certifié', 'CERT-IA-'), 30);
  await shot(tab, '5-10-public-registry');
  check("S2's screens certify the AI that S1 registered", true);
}

// ------------------------------------------------------------------ take 6: a serious incident on a certified AI (S3, S2)

/** Signs in on S3's front, as take 2 does. */
async function s3As(cin, landing) {
  const tab = await newPerson();
  await tab.navigate(`${S3_UI}/`);
  await sleep(2000);
  if (!(await tab.url()).startsWith(GATEWAY)) await press(tab, 'Se connecter');
  await enterCinAndCode(tab, cin);
  await waitFor('the signed-in S3 screen', has(tab, landing), 60);
  await sleep(1000);
  return tab;
}

async function declareIncident(rssi, aiId) {
  await press(rssi, 'Déclarer un incident');
  await press(rssi, 'Incident d’IA');
  await press(rssi, 'Suivant');
  await waitFor('the description step', has(rssi, 'Date et heure de détection'), 20);
  const now = new Date(Date.now() - 10 * 60000);
  const local = new Date(now.getTime() - now.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
  await type(rssi, 'Titre', 'RadioScan manque des lésions visibles');
  await type(rssi, 'Date et heure de détection', local);
  await press(rssi, 'Grave');
  await type(rssi, 'Systèmes ou services touchés', 'Imagerie thoracique des urgences');
  await type(rssi, 'Description factuelle', 'Trois radiographies avec une lésion visible ont été classées normales.');
  await type(rssi, 'Identifiant de l’IA', aiId);
  await shot(rssi, '6-02-declaration');
  await press(rssi, 'Suivant');
  await press(rssi, 'Suivant');
  await waitFor('the summary', () => rssi.exists('.privacy-line input'), 20);
  await rssi.click('.privacy-line input');
  await shot(rssi, '6-03-summary');
  check("S3's summary names the AI that was entered", await has(rssi, 'IA concernée', aiId)());
  await press(rssi, 'Envoyer la déclaration');
  await waitFor('the incident number', has(rssi, 'Votre incident a bien été déclaré', 'INC-'), 30);
  await shot(rssi, '6-04-declared');
}

async function take6() {
  const aiId = JSON.parse(readFileSync(path.join(HERE, '.state.json'), 'utf8')).ai;
  const committee = await newPerson();
  await committee.navigate(`${GOVERNANCE}/certification/registry`);
  await waitFor('RadioScan certified in the public registry', has(committee, 'RadioScan', 'Certifié'), 60);
  await shot(committee, '6-01-public-registry-certified');

  const rssi = await s3As('RS700001', 'Déclarer un incident');
  await declareIncident(rssi, aiId);

  const analyst = await s3As('AN700002', 'File des incidents');
  await press(analyst, 'File des incidents');
  await waitFor('the incident in the queue', has(analyst, 'INC-'), 30);
  await press(analyst, 'INC-');
  await waitFor('the incident', has(analyst, 'Chronologie'), 30);
  await shot(analyst, '6-05-analyst-incident');
  await press(analyst, 'Qualifier l’incident');
  await waitFor('the qualification window', has(analyst, 'Justification'), 20);
  await type(analyst, 'Justification', 'Défaillance répétée d’une IA certifiée, avec un risque pour les patients.');
  await shot(analyst, '6-06-qualify');
  await press(analyst, 'Qualifier et notifier S2');
  await sleep(2000);
  await press(analyst, 'Notification M2');
  await waitFor("S2's acknowledgement", has(analyst, 'DOS-CERT-', 'En examen par le comité'), 90);
  await shot(analyst, '6-07-m2-acknowledged');

  await press(committee, 'Connexion G1');
  await enterCinAndCode(committee, 'CM700001');
  await waitFor('the committee signed in', has(committee, 'Déconnexion'), 60);
  await press(committee, 'Incidents et suspensions');
  await waitFor("S3's incident at the committee", has(committee, 'INC-', 'Inspecter'), 30);
  await press(committee, 'Inspecter');
  await waitFor('the resolution form', () => committee.exists('#susp-justif'), 30);
  await shot(committee, '6-08-committee-case');
  check("S2 labels the AI's risk class as such", await has(committee, 'Classe de risque (S1)')());
  await set(committee, '#susp-justif', 'Les faits signalés remettent en cause la sensibilité certifiée.');
  await press(committee, 'Enregistrer la résolution');
  await waitFor('the resolution', has(committee, 'résolu (CONFIRMED)'), 30);
  await sleep(8000); // S2 sends its decision to S3 every 5 s here
  await press(committee, 'Inspecter');
  await sleep(1500);
  await committee.evaluate('window.scrollTo(0, document.body.scrollHeight)');
  await shot(committee, '6-09-decision-sent');

  // No click: S3 reads an open incident again every 10 s, once its window is visible.
  await send('Page.bringToFront', {}, analyst.sessionId);
  await waitFor("S2's decision in S3", has(analyst, 'Suspendu'), 40);
  await shot(analyst, '6-10-s3-decision-received');
  check("S3's badge shows the latest decision", await analyst.evaluate(`[...document.querySelectorAll('.section-head')]
    .find((e) => e.textContent.includes('Décision de S2')).textContent.includes('Certificat suspendu')`));
  check('S3 does not call the certified AI uncertified', !(await has(analyst, 'non certifiée')()));

  await press(committee, 'Registre public');
  await waitFor('RadioScan suspended in the public registry', has(committee, 'RadioScan', 'Suspendu'), 30);
  await shot(committee, '6-11-public-registry-suspended');
  check('S3 notified S2, S2 suspended the certificate and told S3, and the public registry shows it', true);
}

// ------------------------------------------------------------------ main

const take = { 1: take1, 2: take2, 3: take3, 4: take4, 5: take5, 6: take6 }[process.argv[2]];
if (!take) {
  console.log('node rehearse.mjs 1..6');
  process.exit(1);
}
const chrome = await startChrome({ out: OUT, hosts: [] });
try {
  await take();
} catch (error) {
  check(`take ${process.argv[2]} ran to the end`, false, error.message);
  const tab = tabs.at(-1);
  if (tab) {
    await shot(tab, 'failure').catch(() => undefined);
    console.log(`last tab at ${await tab.url().catch(() => '?')}`);
    console.log((await tab.text().catch(() => '')).slice(0, 600));
  }
} finally {
  await send('Browser.close').catch(() => undefined);
  chrome.kill();
}
console.log(`\nScreenshots: ${SHOTS}`);
console.log(failures.length ? `FAILED: ${failures.join(' | ')}` : 'ALL PASSED');
process.exit(failures.length ? 1 : 0);
