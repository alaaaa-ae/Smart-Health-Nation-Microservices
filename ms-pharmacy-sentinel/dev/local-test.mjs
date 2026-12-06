import { spawn, spawnSync } from 'node:child_process';
import { generateKeyPairSync, randomBytes, sign } from 'node:crypto';
import { createServer } from 'node:http';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const pharmacy = dirname(dirname(fileURLToPath(import.meta.url)));
const issuer = 'http://127.0.0.1:18011';
const api = 'http://127.0.0.1:18014';
const web = 'http://127.0.0.1:5181';
const databaseUrl = process.env.PHARMACY_DB_URL || 'jdbc:postgresql://127.0.0.1:5434/pharmacy';
const clientId = 'pharmacy-local-fixture';
const secret = randomBytes(24).toString('hex');
const basic = 'Basic ' + Buffer.from(clientId + ':' + secret).toString('base64');
const pharmacist = {
  compte: { id: 900000001, prenom: 'Nadia', nom: 'Démo locale', statut_compte: 'ACTIF' },
  inpe: 'INPE-DEMO-900000001',
};
const directoryPath = '/api/v1/ins/comptes/pharmaciens';

if (!process.env.PHARMACY_DB_PASSWORD) {
  console.error('Définissez PHARMACY_DB_PASSWORD avant de lancer le mode de test.');
  process.exit(1);
}

if (!/^jdbc:postgresql:\/\/(localhost|127\.0\.0\.1):\d+\/[\w-]+$/.test(databaseUrl)) {
  console.error('Utilisez une base PostgreSQL locale dédiée à Pharmacy pour ce mode.');
  process.exit(1);
}

const children = [];
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const jwk = { ...publicKey.export({ format: 'jwk' }), kid: randomBytes(8).toString('hex'), alg: 'RS256', use: 'sig' };
const encode = (object) => Buffer.from(JSON.stringify(object)).toString('base64url');

function jwt(uid, roles, extra = {}) {
  const iat = Math.floor(Date.now() / 1000);
  const unsigned = encode({ alg: 'RS256', kid: jwk.kid, typ: 'JWT' }) + '.' + encode({
    iss: issuer, aud: ['platform-api'], sub: uid, uid, roles, iat, exp: iat + 7200, ...extra,
  });
  return unsigned + '.' + sign('RSA-SHA256', Buffer.from(unsigned), privateKey).toString('base64url');
}

function json(res, status, value) {
  res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(value));
}

const directoryToken = randomBytes(24).toString('hex');
const server = createServer((req, res) => {
  const { pathname } = new URL(req.url, issuer);
  if (req.method === 'GET' && pathname === '/oauth2/jwks') return json(res, 200, { keys: [jwk] });
  if (req.method === 'POST' && pathname === '/oauth2/token') {
    req.resume();
    return req.headers.authorization === basic
      ? json(res, 200, { access_token: directoryToken, token_type: 'Bearer' })
      : json(res, 401, { error: 'invalid_client' });
  }
  if (req.method === 'GET' && (pathname === directoryPath || pathname.startsWith(directoryPath + '/'))) {
    if (req.headers.authorization !== 'Bearer ' + directoryToken) return json(res, 401, { error: 'invalid_token' });
    if (pathname === directoryPath) return json(res, 200, { content: [pharmacist], page: 0, total_pages: 1 });
    if (pathname === directoryPath + '/' + pharmacist.compte.id) return json(res, 200, pharmacist);
  }
  return json(res, 404, { error: 'not_found' });
});

let stopping = false;
function stop(code = 0) {
  if (stopping) return;
  stopping = true;
  for (const child of children) {
    if (!child.pid || child.exitCode !== null) continue;
    if (process.platform === 'win32') {
      spawnSync('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore' });
    } else {
      process.kill(-child.pid, 'SIGTERM');
    }
  }
  server.close();
  process.exitCode = code;
}

function start(command, cwd, env) {
  const child = spawn(command, { cwd, env, shell: true, stdio: ['ignore', 'inherit', 'inherit'],
    detached: process.platform !== 'win32' });
  children.push(child);
  child.on('error', (error) => { console.error(error.message); stop(1); });
  child.on('exit', () => { if (!stopping) stop(1); });
}

async function waitFor(url) {
  for (let attempt = 0; attempt < 100 && !stopping; attempt++) {
    try {
      const response = await fetch(url, { signal: AbortSignal.timeout(1500) });
      if (response.ok) return;
    } catch (error) {
      if (!(error instanceof TypeError) && error.name !== 'TimeoutError') throw error;
    }
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
  throw new Error('Le service ne répond pas : ' + url);
}

process.on('SIGINT', () => stop());
process.on('SIGTERM', () => stop());
server.on('error', (error) => { console.error(error.message); stop(1); });
server.listen(18011, '127.0.0.1', async () => {
  const mvn = process.platform === 'win32' ? 'mvn.cmd' : 'mvn';
  const npm = process.platform === 'win32' ? 'npm.cmd' : 'npm';
  start(mvn + ' -o spring-boot:run', pharmacy, {
    ...process.env,
    SERVER_ADDRESS: '127.0.0.1', SERVER_PORT: '18014', EUREKA_CLIENT_ENABLED: 'false',
    IDENTITY_ISSUER: issuer, IDENTITY_JWK_SET_URI: issuer + '/oauth2/jwks', JWT_AUDIENCE: 'platform-api',
    PHARMACY_IDENTITY_URL: issuer, PHARMACY_ASSIGNMENT_G1_CLIENT_ID: clientId,
    PHARMACY_ASSIGNMENT_G1_CLIENT_SECRET: secret,
    PHARMACY_DB_URL: databaseUrl,
    PHARMACY_DB_USER: process.env.PHARMACY_DB_USER || 'pharmacy',
  });
  const frontendEnv = { ...process.env, PHARMACY_API_TARGET: api };
  delete frontendEnv.PHARMACY_DB_PASSWORD;
  start(npm + ' run dev -- --host 127.0.0.1 --port 5181 --strictPort', join(pharmacy, 'frontend'), frontendEnv);
  try {
    await Promise.all([waitFor(api + '/actuator/health'), waitFor(web + '/admin/officines')]);
    console.log('\nAdmin officines : ' + web + '/admin/officines');
    console.log('Catalogue : ' + web + '/admin/medicaments');
    console.log('\nJeton ADMIN_PHARMACIE à coller une fois dans le navigateur (valide 2 heures) :\n'
      + jwt('pharmacy-admin-local', ['ADMIN_PHARMACIE']));
    console.log('\nJeton PHARMACIEN pour vérifier /api/v1/sentinel/me/pharmacies :\n'
      + jwt(String(pharmacist.compte.id), ['PHARMACIEN'], { inpe: pharmacist.inpe }));
    console.log('\nLaissez ce terminal ouvert pendant les tests. Ctrl+C arrête les services de test.');
  } catch (error) {
    if (!stopping) {
      console.error(error.message);
      stop(1);
    }
  }
});

