// What the browser checks share (login.mjs, selector-login.mjs): headless Chrome over the DevTools
// protocol, the compose stack and the PASS/FAIL lines. Node 22 or later, no dependencies.
import { spawn, spawnSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const HERE = path.dirname(fileURLToPath(import.meta.url));
const CHROME = process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';

export const failures = [];

export const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

export function check(label, ok, detail = '') {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${label}${detail ? `  -> ${typeof detail === 'string' ? detail : JSON.stringify(detail)}` : ''}`);
  if (!ok) failures.push(label);
}

export async function waitFor(what, probe, seconds = 30) {
  const deadline = Date.now() + seconds * 1000;
  let last;
  while (Date.now() < deadline) {
    try {
      const value = await probe();
      if (value) return value;
    } catch (error) {
      last = error; // the page may be between two documents
    }
    await sleep(250);
  }
  throw new Error(`timed out waiting for ${what}${last ? ` (${last.message})` : ''}`);
}

// ------------------------------------------------------------------ docker

/** The g4-login stack built from these compose files. */
export function stack(...files) {
  const compose = ['compose', '-p', 'g4-login', ...files.flatMap((file) => ['-f', path.join(HERE, file)])];
  const docker = (args, input) => {
    const result = spawnSync('docker', [...compose, ...args], { input, encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
    if (result.status !== 0) throw new Error(`docker ${args.join(' ')}\n${result.stdout}${result.stderr}`);
    return result.stdout;
  };
  return {
    mongo: (script) => docker(['exec', '-T', 'mongo', 'mongosh', 'mdp', '--quiet', '--eval', script]).trim(),
    oneTimeCodes: () =>
      [...docker(['logs', '--no-color', 'ms-identite-ins']).matchAll(/One-time password for \S+ \(account \d+\): (\d+)/g)]
        .map((match) => match[1]),
  };
}

// ------------------------------------------------------------------ Chrome over the DevTools protocol

let socket;
let nextId = 0;
const waiting = new Map();
const listeners = [];

export function send(method, params = {}, sessionId) {
  const id = ++nextId;
  socket.send(JSON.stringify({ id, method, params, sessionId }));
  return new Promise((resolve, reject) => {
    // Chrome sometimes never answers (a tab that went away): fail the check rather than hang the run.
    const timer = setTimeout(() => {
      waiting.delete(id);
      reject(new Error(`${method}: no answer from Chrome in 30 s`));
    }, 30_000);
    const settle = (done) => (value) => {
      clearTimeout(timer);
      done(value);
    };
    waiting.set(id, { resolve: settle(resolve), reject: settle(reject), method });
  });
}

/** @param hosts names that only this Chrome maps to 127.0.0.1: plain http away from localhost */
export async function startChrome({ out, hosts, headless = true }) {
  if (!existsSync(CHROME)) throw new Error(`Chrome not found at ${CHROME} (set CHROME)`);
  const profile = path.join(out, 'profile');
  const child = spawn(CHROME, [
    ...(headless ? ['--headless=new', '--disable-gpu'] : []),
    '--no-first-run', '--no-default-browser-check', '--no-proxy-server',
    '--disable-features=HttpsUpgrades,HttpsFirstBalancedModeAutoEnable',
    `--user-data-dir=${profile}`, '--remote-debugging-port=0',
    `--host-resolver-rules=${hosts.map((host) => `MAP ${host} 127.0.0.1`).join(', ')}`,
    'about:blank',
  ], { stdio: 'ignore' });
  const portFile = path.join(profile, 'DevToolsActivePort');
  const [port, wsPath] = await waitFor('Chrome to start', () =>
    existsSync(portFile) && readFileSync(portFile, 'utf8').trim().split('\n').length === 2
      && readFileSync(portFile, 'utf8').trim().split('\n'));
  socket = new WebSocket(`ws://127.0.0.1:${port}${wsPath}`);
  await new Promise((resolve, reject) => {
    socket.onopen = resolve;
    socket.onerror = () => reject(new Error('cannot connect to Chrome'));
  });
  socket.onmessage = (event) => {
    const message = JSON.parse(event.data);
    if (message.id) {
      const call = waiting.get(message.id);
      if (!call) return; // answered after its time limit
      waiting.delete(message.id);
      if (message.error) call.reject(new Error(`${call.method}: ${message.error.message}`));
      else call.resolve(message.result);
    } else {
      listeners.forEach((listener) => listener(message));
    }
  };
  return child;
}

/** Records the tab's requests and returns what the checks do with it. Enables the domains, resuming a paused tab. */
async function drive(targetId, sessionId, { paused = false } = {}) {
  const log = []; // every request the page made: {id, method, url, headers, body, status, location}
  listeners.push(({ method, params, sessionId: from }) => {
    if (from !== sessionId) return;
    if (method === 'Network.requestWillBeSent') {
      const previous = log.findLast((entry) => entry.id === params.requestId);
      if (previous && params.redirectResponse) {
        previous.status = params.redirectResponse.status;
        previous.location = params.redirectResponse.headers.Location ?? params.redirectResponse.headers.location;
      }
      const { method: verb, url, headers, postData } = params.request;
      log.push({ id: params.requestId, method: verb, url, headers, body: postData });
    } else if (method === 'Network.responseReceived') {
      const entry = log.findLast((e) => e.id === params.requestId);
      if (entry) entry.status = params.response.status;
    } else if (method === 'Network.loadingFailed') {
      const entry = log.findLast((e) => e.id === params.requestId);
      if (entry) entry.failed = params.blockedReason || params.corsErrorStatus?.corsError || params.errorText;
    }
  });
  // Sent before the resume and awaited after it: a paused tab may not answer until it runs.
  const enabled = [send('Page.enable', {}, sessionId), send('Network.enable', {}, sessionId)];
  if (paused) await send('Runtime.runIfWaitingForDebugger', {}, sessionId);
  await Promise.all(enabled);

  const evaluate = async (expression) => {
    const { result, exceptionDetails } = await send('Runtime.evaluate',
      { expression, returnByValue: true, awaitPromise: true }, sessionId);
    if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
    return result.value;
  };
  return {
    targetId,
    sessionId,
    log,
    evaluate,
    navigate: (url) => send('Page.navigate', { url }, sessionId),
    reload: () => send('Page.reload', {}, sessionId),
    url: () => evaluate('location.href'),
    text: () => evaluate('document.body ? document.body.innerText : ""'),
    exists: (selector) => evaluate(`!!document.querySelector(${JSON.stringify(selector)})`),
    click: (selector) => evaluate(`document.querySelector(${JSON.stringify(selector)}).click()`),
    clickButton: (label) => evaluate(
      `[...document.querySelectorAll('button, a')].find((e) => e.textContent.trim() === ${JSON.stringify(label)}).click()`),
    fill: (selector, value) => evaluate(
      `document.querySelector(${JSON.stringify(selector)}).value = ${JSON.stringify(value)}`),
    session: () => evaluate("JSON.parse(sessionStorage.getItem('mdp_oidc_session'))"),
    screenshot: async (file, { wholePage = false } = {}) => {
      await send('Page.bringToFront', {}, sessionId); // a tab behind another may never paint
      const { data } = await send('Page.captureScreenshot', { captureBeyondViewport: wholePage }, sessionId);
      writeFileSync(file, Buffer.from(data, 'base64'));
    },
  };
}

/** @param browserContextId its own cookies and storage, as another person's browser */
export async function openTab(browserContextId) {
  const { targetId } = await send('Target.createTarget', { url: 'about:blank', browserContextId });
  const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
  return drive(targetId, sessionId);
}

/** A real mouse click on a link that opens a new tab; returns that tab, recorded from its first request. */
export async function clickIntoNewTab(tab, selector) {
  const { targetInfos } = await send('Target.getTargets');
  const known = new Set(targetInfos.map((target) => target.targetId));
  let opened;
  const listener = ({ method, params }) => {
    if (method !== 'Target.attachedToTarget') return;
    if (!opened && params.targetInfo.type === 'page' && !known.has(params.targetInfo.targetId)) {
      opened = params;
    } else if (params.waitingForDebugger) {
      send('Runtime.runIfWaitingForDebugger', {}, params.sessionId).catch(() => undefined);
    }
  };
  listeners.push(listener);
  // Left on afterwards (turning it off would detach the new tab), only without pausing later tabs.
  const autoAttach = (pause) =>
    send('Target.setAutoAttach', { autoAttach: true, waitForDebuggerOnStart: pause, flatten: true });
  await autoAttach(true);
  try {
    await send('Page.bringToFront', {}, tab.sessionId);
    const point = await tab.evaluate(`(() => {
      const element = document.querySelector(${JSON.stringify(selector)});
      element.scrollIntoView({ block: 'center', behavior: 'instant' });
      const box = element.getBoundingClientRect();
      return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
    })()`);
    for (const type of ['mousePressed', 'mouseReleased']) {
      await send('Input.dispatchMouseEvent', { type, ...point, button: 'left', clickCount: 1 }, tab.sessionId);
    }
    await waitFor('a new tab', () => opened, 15);
    return await drive(opened.targetInfo.targetId, opened.sessionId, { paused: true });
  } finally {
    listeners.splice(listeners.indexOf(listener), 1);
    await autoAttach(false);
  }
}

export const claims = (token) => JSON.parse(Buffer.from(token.split('.')[1], 'base64url').toString('utf8'));
