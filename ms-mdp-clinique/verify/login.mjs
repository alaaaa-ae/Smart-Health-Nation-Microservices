// Browser rehearsal of the real patient login against the g4-login stack (compose.login.yml).
// Node 22 or later, no dependencies: drives headless Chrome over the DevTools protocol.
//
//   node login.mjs                 one PASS/FAIL line per check, a to g
//   CHROME=/path/to/chrome node login.mjs
//
// Failures leave a screenshot and the network log in the folder printed at the end.
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import {
  HERE, check, claims, failures, openTab, send, sleep, stack, startChrome, waitFor,
} from './browser.mjs';

const { mongo, oneTimeCodes } = stack('compose.yml', 'compose.login.yml');
const PORTAL = 'http://portal.lan:5174';
const GATEWAY = 'http://gateway.lan:8080';
const GATEWAY_FROM_HERE = 'http://127.0.0.1:8080';
const INS = 'INS-MA-2026-77120345'; // the G1 identity check.py creates the account for
const CIN = 'CD789012';
const PDF = '%PDF-1.4 g4-verify test file\n';

const OUT = mkdtempSync(path.join(tmpdir(), 'g4-login-'));
const DOWNLOADS = path.join(OUT, 'downloads');

const storedConsent = () =>
  mongo("print(db.patients.findOne({_id:'pat-900'}).research_consent.granted)") === 'true';

// ------------------------------------------------------------------ what the checks look at

const tokenCalls = (tab, grant) => tab.log.filter((entry) => entry.method === 'POST'
  && entry.url === `${GATEWAY}/oauth2/token` && new URLSearchParams(entry.body).get('grant_type') === grant);

const onLoginPage = async (tab) => (await tab.url()).startsWith(`${GATEWAY}/login`) && (await tab.exists('#cin'));

const dossierShown = async (tab) => (await tab.url()) === `${PORTAL}/dossier`
  && (await tab.text()).includes('Dossier à jour');

/** Replays a refresh token from outside the browser, to see whether G1 still accepts it. */
async function replayRefresh(refreshToken) {
  const response = await fetch(`${GATEWAY_FROM_HERE}/oauth2/token`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ client_id: 'mdp-portal', grant_type: 'refresh_token', refresh_token: refreshToken }),
  });
  return { status: response.status, error: (await response.json().catch(() => ({}))).error };
}

// ------------------------------------------------------------------ the checks

const tabs = [];

async function run(label, tab, body) {
  try {
    await body();
  } catch (error) {
    check(label, false, error.message);
  }
  if (failures.some((failure) => failure.startsWith(label.slice(0, 2)))) {
    await tab.screenshot(path.join(OUT, `fail-${label[0]}.png`)).catch(() => undefined);
    console.log(`     at ${await tab.url().catch(() => '?')}`);
    console.log(`     page: ${JSON.stringify((await tab.text().catch(() => '')).slice(0, 300))}`);
    for (const entry of tab.log.slice(-8)) {
      console.log(`     ${entry.method} ${entry.url.slice(0, 120)} -> ${entry.failed ?? entry.status ?? '?'}`);
    }
  }
}

async function checks(tab) {
  await run('a.', tab, async () => {
    await tab.navigate(`${PORTAL}/`);
    await waitFor("G1's login page", () => onLoginPage(tab), 60);
    check("a. signed-out visitor lands on G1's login page", true, (await tab.url()).split('?')[0]);
  });

  await run('b.', tab, async () => {
    const before = oneTimeCodes().length;
    await tab.fill('#cin', CIN);
    await tab.clickButton('Recevoir un code par e-mail');
    await waitFor('the code page', () => tab.exists('#code'));
    const code = await waitFor('a one-time code in the identity log', () => {
      const codes = oneTimeCodes();
      return codes.length > before && codes.at(-1);
    });
    await tab.fill('#code', code);
    await tab.clickButton('Se connecter');
    await waitFor('the dossier', () => dossierShown(tab), 60);
    const text = await tab.text();
    const viaCallback = tab.log.some((entry) => entry.url.startsWith(`${PORTAL}/auth/callback?code=`));
    check('b. CIN + code returns through /auth/callback to /dossier', viaCallback);
    check("b. the dossier shows the patient's data", text.includes(INS) && text.includes('Salma')
      && text.includes('Télécharger'), text.match(/Nom complet\s*\n\s*(.+)/i)?.[1]);
    const context = await tab.evaluate('({secure: isSecureContext, subtle: !!globalThis.crypto.subtle})');
    check('b. (setup) plain-http, non-secure context: PKCE used our own SHA-256',
      context.secure === false && context.subtle === false, context);
  });

  await run('c.', tab, async () => {
    const token = claims((await tab.session()).accessToken);
    const seen = Object.fromEntries(['iss', 'aud', 'roles', 'ins', 'uid'].map((key) => [key, token[key]]));
    check('c. real token carries roles ["PATIENT"] and ins',
      JSON.stringify(token.roles) === '["PATIENT"]' && token.ins === INS, seen);
  });

  await run('d.', tab, async () => {
    await send('Browser.setDownloadBehavior', { behavior: 'allow', downloadPath: DOWNLOADS });
    await tab.clickButton('Télécharger');
    const file = path.join(DOWNLOADS, 'bilan-sanguin.pdf');
    await waitFor('the downloaded file', () => existsSync(file) && readFileSync(file, 'utf8') === PDF, 20);
    check('d. file download gives the stored bytes', true, `${PDF.length} bytes`);

    // Stored as true beforehand: the page must show it, not the unchecked default.
    mongo("db.patients.updateOne({_id:'pat-900'}, {$set:{'research_consent.granted':true}})");
    await tab.clickButton('Consentement');
    await waitFor('the consent page', async () => (await tab.text()).includes('Activé'));
    check('d. the consent page shows the stored value',
      await tab.evaluate("document.querySelector('.consent-toggle').checked"), 'stored true, toggle on');
    await tab.click('.consent-toggle');
    await waitFor('the save notice', async () => (await tab.text()).includes('Consentement retiré'));
    const put = tab.log.findLast((entry) => entry.method === 'PUT' && entry.url.endsWith('/research-consent'));
    check('d. the consent page saves a change', put?.status === 200 && storedConsent() === false,
      { put: put?.status, storedNow: storedConsent() });
  });

  await run('e.', tab, async () => {
    // The consent page stays open from here on, so its own copy of the token goes stale.
    const atStart = await tab.session();
    const seen = [atStart];
    const alreadyRefreshed = tokenCalls(tab, 'refresh_token').length;
    for (let renewal = 1; renewal <= 2; renewal += 1) {
      const next = await waitFor(`silent renewal ${renewal}`, async () => {
        const session = await tab.session();
        return session && session.accessToken !== seen.at(-1).accessToken && session;
      }, 45);
      seen.push(next);
    }
    const calls = tokenCalls(tab, 'refresh_token').slice(alreadyRefreshed);
    const rotated = new Set(seen.map((session) => session.refreshToken)).size === 3;
    check('e. two silent renewals in a row, each with a new refresh token',
      calls.length >= 2 && calls.every((entry) => entry.status === 200) && rotated,
      { refreshCalls: calls.map((entry) => entry.status), rotated });
    const replay = await replayRefresh(atStart.refreshToken);
    check('e. (rotation) a used refresh token is refused', replay.status === 400, replay);

    const current = (await tab.session()).accessToken;
    const puts = tab.log.filter((entry) => entry.method === 'PUT').length;
    await tab.click('.consent-toggle');
    await waitFor('the second save', async () => (await tab.text()).includes('Consentement activé'));
    const put = tab.log.filter((entry) => entry.method === 'PUT')[puts];
    const sent = put?.headers.Authorization?.replace('Bearer ', '');
    check('e. an action afterwards uses the new token',
      put?.status === 200 && sent !== atStart.accessToken && sent === current && storedConsent() === true,
      { put: put?.status, sentTheNewest: sent === current, storedNow: storedConsent() });
  });

  await run('f.', tab, async () => {
    const authorizations = () => tab.log.filter((entry) => entry.url.startsWith(`${GATEWAY}/oauth2/authorize`)).length;
    const before = authorizations();
    await tab.clickButton('Mon Dossier');
    await waitFor('the dossier', () => dossierShown(tab));
    await tab.evaluate('window.__beforeReload = true');
    await tab.reload();
    await waitFor('the reloaded dossier', async () =>
      !(await tab.evaluate('!!window.__beforeReload')) && (await dossierShown(tab)), 30);
    check('f. reloading the page keeps the session', authorizations() === before && (await tab.text()).includes(INS),
      { newAuthorizeRequests: authorizations() - before });
  });

  await run('g.', tab, async () => {
    // Control: while G1's session lives, a second tab (no tokens of its own) signs in with no CIN.
    const control = await openTab();
    tabs.push(control);
    await control.navigate(`${PORTAL}/`);
    await waitFor('the second tab to be signed in', () => dossierShown(control), 30);
    check("g. (control) before logout G1's session signs a new tab in without the CIN", true);
    await send('Target.closeTarget', { targetId: control.targetId });

    const before = await tab.session();
    await tab.clickButton('Déconnexion');
    await waitFor("G1's login page after logout", () => onLoginPage(tab), 30);
    const revoke = tab.log.findLast((entry) => entry.method === 'POST' && entry.url === `${GATEWAY}/oauth2/revoke`);
    const end = tab.log.findLast((entry) => entry.url.startsWith(`${GATEWAY}/connect/logout`));
    check('g. "Déconnexion" revokes the refresh token', revoke?.status === 200, { revoke: revoke?.status });
    check("g. G1 ends its session and sends the browser back to the portal",
      end?.status === 302 && end.location === `${PORTAL}/`, { status: end?.status, location: end?.location });
    const replay = await replayRefresh(before.refreshToken);
    check('g. (control) the refresh token no longer works', replay.status === 400, replay);

    await tab.navigate('about:blank');
    await waitFor('a blank page', async () => (await tab.url()) === 'about:blank');
    await tab.navigate(`${PORTAL}/`);
    await waitFor('the CIN form again', () => onLoginPage(tab), 30);
    check('g. the next visit asks for the CIN again', true);
  });
}

// ------------------------------------------------------------------ main

const setup = spawnSync('python', ['-I', path.join(HERE, 'check.py'), 'login-setup'], { stdio: 'inherit' });
if (setup.status !== 0) {
  console.log('FAILED: setup (is the g4-login stack up?)');
  process.exit(1);
}

const chrome = await startChrome({ out: OUT, hosts: ['portal.lan', 'gateway.lan'] });
try {
  const tab = await openTab();
  tabs.push(tab);
  await checks(tab);
} finally {
  await send('Browser.close').catch(() => undefined);
  chrome.kill();
}

console.log();
if (failures.length) {
  writeFileSync(path.join(OUT, 'network.json'), JSON.stringify(tabs.map((tab) => tab.log), null, 2));
  console.log(`FAILED: ${JSON.stringify(failures)}\nEvidence: ${OUT}`);
  process.exit(1);
}
console.log('ALL PASSED');
await sleep(1000); // let Chrome release its profile
rmSync(OUT, { recursive: true, force: true, maxRetries: 5, retryDelay: 500 });
process.exit(0);
