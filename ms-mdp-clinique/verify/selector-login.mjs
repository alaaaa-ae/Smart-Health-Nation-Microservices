// From G1's space selector to our patient portal, on the g4-login stack with compose.selector.yml.
// Node 22 or later, no dependencies.
//
//   node selector-login.mjs            PASS/FAIL lines, and SEEN lines for behaviour that is G1's to decide
//   node selector-login.mjs --browse   the same stack in a visible Chrome, to click through by hand
//   SHOTS=folder node selector-login.mjs   also keeps screenshots of the visit report and the empty states
//
// Failures leave screenshots and the network log in the folder printed at the end.
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import {
  HERE, check, claims, clickIntoNewTab, failures, openTab, send, sleep, stack, startChrome, waitFor,
} from './browser.mjs';

const { mongo, oneTimeCodes } = stack('compose.yml', 'compose.login.yml', 'compose.selector.yml');
const SELECTOR = 'http://selector.lan:5173';
const PORTAL = 'http://portal.lan:5174';
const GATEWAY = 'http://gateway.lan:8080';
const HOSTS = ['selector.lan', 'portal.lan', 'gateway.lan'];
const SALMA = { cin: 'CD789012', ins: 'INS-MA-2026-77120345' }; // her dossier is ours (pat-900)
const YOUSSEF = { cin: 'AB123456', ins: 'INS-MA-2026-88492014' }; // a G1 patient with no dossier with us
const DOCTOR = { cin: 'MD700001' };
const TILE = `a.partner-card[href="${PORTAL}/"]`;

const OUT = mkdtempSync(path.join(tmpdir(), 'g4-selector-'));
const SHOTS = process.env.SHOTS ? path.resolve(process.env.SHOTS) : OUT;
mkdirSync(SHOTS, { recursive: true });

const seen = (label, detail) => console.log(`SEEN ${label}  -> ${typeof detail === 'string' ? detail : JSON.stringify(detail)}`);
const shot = (tab, name, options) => tab.screenshot(path.join(SHOTS, `${name}.png`), options);

// ------------------------------------------------------------------ what a person does

const tabs = [];

/** Another person's browser: no cookie or storage shared with the others. */
async function newPerson() {
  const { browserContextId } = await send('Target.createBrowserContext');
  const tab = await openTab(browserContextId);
  tabs.push(tab);
  return { tab, browserContextId };
}

const onLoginPage = async (tab) => (await tab.url()).startsWith(`${GATEWAY}/login`) && (await tab.exists('#cin'));

const partnerTiles = (tab) => tab.evaluate(
  "[...document.querySelectorAll('a.partner-card')].map((a) => ({title: a.querySelector('.space-title').textContent, href: a.href}))");

/** CIN + one-time code, starting from the selector's own « Se connecter ». */
async function signInOnSelector(tab, cin) {
  await tab.navigate(`${SELECTOR}/`);
  await waitFor("the selector's sign-in button", () => tab.exists('.login-action'), 60);
  await tab.click('.login-action');
  await waitFor("G1's login page", () => onLoginPage(tab), 30);
  const before = oneTimeCodes().length;
  await tab.fill('#cin', cin);
  await tab.clickButton('Recevoir un code par e-mail');
  await waitFor('the code page', () => tab.exists('#code'));
  const code = await waitFor('a one-time code in the identity log', () => {
    const codes = oneTimeCodes();
    return codes.length > before && codes.at(-1);
  });
  await tab.fill('#code', code);
  await tab.clickButton('Se connecter');
  await waitFor('the selector with its tiles', async () =>
    (await tab.url()) === `${SELECTOR}/` && (await tab.exists('a.partner-card')), 60);
}

/** Clicks « Mon dossier médical » and checks that nothing is asked for again on the way. */
async function openPortalFromSelector(selector, label) {
  const codes = oneTimeCodes().length;
  const portal = await clickIntoNewTab(selector, TILE);
  tabs.push(portal);
  await waitFor('the portal dossier page', async () =>
    (await portal.url()) === `${PORTAL}/dossier` && !(await portal.text()).includes('Chargement'), 60);
  const authorize = portal.log.find((entry) => entry.url.startsWith(`${GATEWAY}/oauth2/authorize?`));
  const query = authorize && new URL(authorize.url).searchParams;
  const asked = portal.log.filter((entry) => entry.url.startsWith(`${GATEWAY}/login`)).length;
  check(`${label} the tile opens the portal in a new tab`,
    (await selector.url()) === `${SELECTOR}/` && portal.targetId !== selector.targetId
      && (await portal.evaluate('window.opener === null')));
  check(`${label} no CIN and no code again`,
    asked === 0 && oneTimeCodes().length === codes && query?.get('client_id') === 'mdp-portal'
      && authorize.location?.startsWith(`${PORTAL}/auth/callback?code=`),
    { loginPages: asked, newCodes: oneTimeCodes().length - codes, client: query?.get('client_id') });
  return portal;
}

/** Waits for the tab's next silent renewal (about 10 s here) and says how it ended. */
async function nextRenewal(tab, read) {
  const before = await tab.evaluate(read);
  if (!before) return 'no token left';
  const after = await waitFor('a renewal', async () => {
    const now = await tab.evaluate(read);
    return now !== before && { now };
  }, 45).catch(() => null);
  if (!after) return 'no renewal within 45 s';
  return after.now ? 'renewed: still signed in' : 'refused: session dropped';
}

const SELECTOR_TOKEN = "sessionStorage.getItem('token')";
const PORTAL_TOKEN = "(JSON.parse(sessionStorage.getItem('mdp_oidc_session')) || {}).accessToken || null";

// ------------------------------------------------------------------ the checks

async function run(label, body) {
  try {
    await body();
  } catch (error) {
    check(label, false, error.message);
  }
  if (failures.some((failure) => failure.startsWith(label.slice(0, 2)))) {
    for (const [index, tab] of tabs.slice(-2).entries()) {
      await tab.screenshot(path.join(OUT, `fail-${label[0]}-${index}.png`)).catch(() => undefined);
      console.log(`     tab at ${await tab.url().catch(() => '?')}`);
      console.log(`     page: ${JSON.stringify((await tab.text().catch(() => '')).slice(0, 300))}`);
      for (const entry of tab.log.slice(-6)) {
        console.log(`     ${entry.method} ${entry.url.slice(0, 120)} -> ${entry.failed ?? entry.status ?? '?'}`);
      }
    }
  }
}

/** The visit report as the page lays it out, section by section. */
const REPORT = `(() => {
  const block = [...document.querySelectorAll('.encounter-card > .sub-block')]
    .find((element) => element.textContent.includes('Ordonnance de sortie'));
  if (!block) return null;
  const sections = [...block.children].slice(1).map((row) => ({
    title: row.querySelector('strong').textContent.replace(/ :$/, ''),
    text: row.querySelector('span').innerText,
  }));
  return { sections, overflows: block.scrollWidth > block.clientWidth + 1 };
})()`;

async function checks() {
  const salma = await newPerson();
  let portal;

  await run('a.', async () => {
    await signInOnSelector(salma.tab, SALMA.cin);
    const tiles = await partnerTiles(salma.tab);
    check('a. a PATIENT signs in on the selector and sees only « Mon dossier médical »',
      tiles.length === 1 && tiles[0].title === 'Mon dossier médical' && tiles[0].href === `${PORTAL}/`, tiles);
  });

  await run('b.', async () => {
    portal = await openPortalFromSelector(salma.tab, 'b.');
    const text = await portal.text();
    const token = claims((await portal.session()).accessToken);
    check("b. it is the signed-in patient's dossier", text.includes(SALMA.ins) && text.includes('Salma')
      && text.includes('Dossier à jour') && token.ins === SALMA.ins && JSON.stringify(token.roles) === '["PATIENT"]',
    { ins: token.ins, roles: token.roles, name: text.match(/Nom complet\s*\n\s*(.+)/i)?.[1] });
  });

  await run('c.', async () => {
    const stored = JSON.parse(mongo(
      "print(JSON.stringify(db.consultations.findOne({_id:'cons-900'}).compte_rendu.sections))"));
    for (const [name, width] of [['report-desktop', 1280], ['report-phone', 390]]) {
      await send('Emulation.setDeviceMetricsOverride',
        { width, height: 900, deviceScaleFactor: 1, mobile: false }, portal.sessionId);
      const report = await portal.evaluate(REPORT);
      const lines = (text) => text.split('\n').map((line) => line.trimEnd()).join('\n');
      check(`c. (${width} px) the report keeps each section's lines and fits its box`,
        report && !report.overflows && report.sections.length === stored.length
          && stored.every((section, i) => report.sections[i].title === section.title
            && lines(report.sections[i].text) === lines(section.text)),
        report && { sections: report.sections.length, overflows: report.overflows });
      await shot(portal, name, { wholePage: true });
    }
    await send('Emulation.clearDeviceMetricsOverride', {}, portal.sessionId);
  });

  await run('d.', async () => {
    const authorizations = () => portal.log.filter((entry) => entry.url.startsWith(`${GATEWAY}/oauth2/authorize`)).length;
    const before = authorizations();
    await portal.evaluate('window.__beforeReload = true');
    await portal.reload();
    await waitFor('the reloaded dossier', async () => !(await portal.evaluate('!!window.__beforeReload'))
      && (await portal.text()).includes('Dossier à jour'), 30);
    check('d. reloading the portal keeps the session', authorizations() === before
      && (await portal.text()).includes(SALMA.ins), { newAuthorizeRequests: authorizations() - before });
  });

  await run('e.', async () => {
    // Log out in the portal: what is left of the selector?
    await portal.clickButton('Déconnexion');
    await waitFor("G1's login page after the portal logout", () => onLoginPage(portal), 30);
    check('e. logout in the portal ends at the login page', true);
    seen('e. the selector tab, at its next renewal', await nextRenewal(salma.tab, SELECTOR_TOKEN));
    await salma.tab.reload();
    await sleep(2000);
    await waitFor('the selector after reload', async () =>
      (await salma.tab.exists('a.partner-card')) || (await salma.tab.exists('.login-action')), 30);
    seen('e. the selector tab, reloaded', (await salma.tab.exists('a.partner-card'))
      ? 'still shows the tiles (signed in)' : 'asks to sign in');
    if (await salma.tab.exists(TILE)) {
      const again = await clickIntoNewTab(salma.tab, TILE);
      tabs.push(again);
      await waitFor('where the tile leads now', async () => (await onLoginPage(again))
        || (await again.text()).includes('Dossier à jour'), 30);
      seen('e. the tile, clicked again',
        (await onLoginPage(again)) ? 'asks for the CIN again' : 'opens the dossier without the CIN');
    }
  });

  await run('f.', async () => {
    // Log out on the selector: what is left of the portal?
    const person = await newPerson();
    await signInOnSelector(person.tab, SALMA.cin);
    const open = await openPortalFromSelector(person.tab, 'f.');
    await send('Page.bringToFront', {}, person.tab.sessionId);
    await person.tab.click('.profile-trigger');
    await waitFor('the account menu', () => person.tab.exists('.logout-action'));
    await person.tab.click('.logout-action');
    await waitFor('the selector signed out', async () =>
      (await person.tab.url()) === `${SELECTOR}/` && (await person.tab.exists('.login-action')), 30);
    check('f. logout on the selector signs the selector out', true);
    seen('f. the portal tab, at its next renewal', await nextRenewal(open, PORTAL_TOKEN));
    await open.reload();
    await sleep(2000);
    await waitFor('the portal after reload', async () => (await onLoginPage(open))
      || (await open.text()).includes('Dossier à jour'), 30);
    seen('f. the portal tab, reloaded',
      (await onLoginPage(open)) ? 'asks for the CIN' : 'still shows the dossier');
    const fresh = await openTab(person.browserContextId);
    tabs.push(fresh);
    await fresh.navigate(`${PORTAL}/`);
    await waitFor('where a new portal tab leads', async () => (await onLoginPage(fresh))
      || (await fresh.text()).includes('Dossier à jour'), 30);
    seen('f. the portal address in a new tab',
      (await onLoginPage(fresh)) ? 'asks for the CIN' : 'opens the dossier without the CIN');
  });

  await run('g.', async () => {
    const youssef = await newPerson();
    await signInOnSelector(youssef.tab, YOUSSEF.cin);
    const open = await openPortalFromSelector(youssef.tab, 'g.');
    await waitFor('the empty state', async () => (await open.text()).includes('Aucune donnée disponible.'), 30);
    const text = await open.text();
    const token = claims((await open.session()).accessToken);
    check("g. a patient with no dossier with us gets an empty page, nobody else's data",
      token.ins === YOUSSEF.ins && text.includes('Indisponible') && !text.includes(SALMA.ins) && !text.includes('Salma'),
      { ins: token.ins });
    seen('g. the message shown', await open.evaluate("document.querySelector('.alert-error')?.textContent ?? '(none)'"));
    await shot(open, 'no-dossier', { wholePage: true });
  });

  await run('h.', async () => {
    const doctor = await newPerson();
    await signInOnSelector(doctor.tab, DOCTOR.cin);
    const tiles = await partnerTiles(doctor.tab);
    check("h. a MEDECIN is sent to G5's portal and is not offered ours",
      tiles.length === 1 && tiles[0].title === 'Portail hospitalier' && !tiles[0].href.startsWith(PORTAL), tiles);
    // Not offered a link, but the address can still be typed.
    const typed = await openTab(doctor.browserContextId);
    tabs.push(typed);
    await typed.navigate(`${PORTAL}/`);
    await waitFor('the portal for a doctor', async () =>
      (await typed.text()).includes('Aucune donnée disponible.') && !(await typed.text()).includes('Chargement'), 30);
    const text = await typed.text();
    check('h. our address typed by a doctor shows no dossier', text.includes('Indisponible')
      && !text.includes(SALMA.ins) && !text.includes('Salma'));
    seen('h. the message shown', await typed.evaluate("document.querySelector('.alert-error')?.textContent ?? '(none)'"));
    await shot(typed, 'doctor', { wholePage: true });
  });
}

// ------------------------------------------------------------------ by hand

/** A visible Chrome that knows the stack's names; prints each one-time code until the window is closed. */
async function browse(chrome) {
  const tab = (await send('Target.getTargets')).targetInfos.find((target) => target.type === 'page');
  const { sessionId } = await send('Target.attachToTarget', { targetId: tab.targetId, flatten: true });
  await send('Page.navigate', { url: `${SELECTOR}/` }, sessionId);
  console.log(`\nChrome is open on ${SELECTOR}/ . Sign in with CIN ${SALMA.cin} (Salma, with a dossier),`
    + ` ${YOUSSEF.cin} (no dossier) or ${DOCTOR.cin} (doctor).\nClose the Chrome window to finish.\n`);
  let printed = oneTimeCodes().length;
  while (chrome.exitCode === null) {
    const codes = oneTimeCodes();
    if (codes.length > printed) console.log(`one-time code: ${codes.at(-1)}`);
    printed = codes.length;
    await sleep(1500);
  }
}

// ------------------------------------------------------------------ main

const setup = spawnSync('python', ['-I', '-X', 'utf8', path.join(HERE, 'check.py'), 'selector-setup'], { stdio: 'inherit' });
if (setup.status !== 0) {
  console.log('FAILED: setup (is the g4-login stack up, with compose.selector.yml?)');
  process.exit(1);
}

const byHand = process.argv.includes('--browse');
const chrome = await startChrome({ out: OUT, hosts: HOSTS, headless: !byHand });
try {
  if (byHand) await browse(chrome);
  else await checks();
} finally {
  if (chrome.exitCode === null) {
    await send('Browser.close').catch(() => undefined);
    chrome.kill();
  }
}

console.log();
if (failures.length) {
  writeFileSync(path.join(OUT, 'network.json'), JSON.stringify(tabs.map((tab) => tab.log), null, 2));
  console.log(`FAILED: ${JSON.stringify(failures)}\nEvidence: ${OUT}`);
  process.exit(1);
}
if (!byHand) console.log('ALL PASSED');
await sleep(1000); // let Chrome release its profile
rmSync(OUT, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 });
process.exit(0);
