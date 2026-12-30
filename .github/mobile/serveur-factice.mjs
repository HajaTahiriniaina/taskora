// Serveur factice du parcours Maestro SC-MOB-005 en CI (job mobile-e2e) : connexion et compte, rien d'autre.
// Les en-têtes CORS reproduisent ceux de la gateway (MobileCorsFilter, G-ADR-17) pour https://localhost : un
// écart ferait passer en CI une application que la gateway refuserait.
// Identifiants synthétiques lus dans l'environnement. Journal sur la sortie standard : ni mot de passe ni jeton.
import { randomBytes } from 'node:crypto';
import { createServer } from 'node:http';

const { TASKORA_EMAIL: email, TASKORA_NAME: name, TASKORA_PASSWORD: password } = process.env;
if (!email || !name || !password) {
  console.error('TASKORA_EMAIL, TASKORA_NAME et TASKORA_PASSWORD sont obligatoires.');
  process.exit(2);
}

const ALLOWED_ORIGINS = ['https://localhost', 'capacitor://localhost'];
const ALLOWED_METHODS = 'GET, HEAD, POST, PUT, PATCH, DELETE';
const ALLOWED_HEADERS = 'Authorization, Content-Type, Idempotency-Key, If-Match, If-None-Match';
const EXPOSED_HEADERS = 'ETag, Retry-After';

const user = { avatarColor: '#0f766e', email, id: 1, name };
// Forme d'un JWT avec « exp » : l'application écarte un jeton illisible ou expiré au redémarrage.
const encode = (value) => Buffer.from(JSON.stringify(value)).toString('base64url');
const token = [
  encode({ alg: 'RS256', typ: 'JWT' }),
  encode({ exp: Math.floor(Date.now() / 1000) + 3600 }),
  randomBytes(32).toString('base64url'),
].join('.');

function send(response, status, body) {
  response.writeHead(status, { 'Content-Type': 'application/json' });
  response.end(body === undefined ? undefined : JSON.stringify(body));
}

async function readJson(request) {
  let raw = '';
  for await (const chunk of request) {
    raw += chunk;
  }
  try {
    return JSON.parse(raw);
  } catch {
    return {};
  }
}

createServer(async (request, response) => {
  const path = (request.url ?? '').split('?')[0];
  const origin = request.headers.origin;
  response.on('finish', () => {
    console.log(`${request.method} ${path} ${response.statusCode} origine=${origin ?? '-'}`);
  });

  if (path.startsWith('/api/') && ALLOWED_ORIGINS.includes(origin)) {
    response.setHeader('Access-Control-Allow-Origin', origin);
    response.setHeader('Access-Control-Expose-Headers', EXPOSED_HEADERS);
    response.setHeader('Vary', 'Origin');
    if (request.method === 'OPTIONS' && request.headers['access-control-request-method']) {
      response.writeHead(204, {
        'Access-Control-Allow-Headers': ALLOWED_HEADERS,
        'Access-Control-Allow-Methods': ALLOWED_METHODS,
      });
      response.end();
      return;
    }
  }

  if (request.method === 'POST' && path === '/api/auth/login') {
    const body = await readJson(request);
    if (body.email === email && body.password === password) {
      send(response, 200, { token, user });
    } else {
      send(response, 401, { error: 'Identifiants invalides.' });
    }
  } else if (request.method === 'GET' && path === '/api/me') {
    if (request.headers.authorization === `Bearer ${token}`) {
      send(response, 200, user);
    } else {
      send(response, 401, { error: 'Non authentifié.' });
    }
  } else if (request.method === 'GET' && path === '/api/health') {
    send(response, 200, { status: 'ok' });
  } else {
    send(response, 404, { error: 'Ressource introuvable.' });
  }
}).listen(Number(process.env.PORT ?? 8080), '127.0.0.1', function listening() {
  console.log(`serveur factice sur 127.0.0.1:${this.address().port}`);
});
