// Proxy of `ng serve`: /api and /uploads go to the `web` container (nginx) published by docker compose,
// which relays each path to its service. The target follows WEB_PORT (and WEB_BIND) from the
// environment or from the root .env file, so changing the published port in .env is enough.
// Only WEB_BIND and WEB_PORT are read; no value is printed.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

function fromDotEnv(key) {
  const file = resolve(dirname(fileURLToPath(import.meta.url)), '../.env');
  if (!existsSync(file)) return undefined;
  const line = readFileSync(file, 'utf8')
    .split(/\r?\n/)
    .find((l) => l.startsWith(`${key}=`));
  return (
    line
      ?.slice(key.length + 1)
      .trim()
      .replace(/^(['"])(.*)\1$/, '$2') || undefined
  );
}

const setting = (key, fallback) => process.env[key] ?? fromDotEnv(key) ?? fallback;
const loopback = (bind) => (bind === '0.0.0.0' ? '127.0.0.1' : bind);
const target = `http://${loopback(setting('WEB_BIND', '127.0.0.1'))}:${setting('WEB_PORT', '8080')}`;

const route = { changeOrigin: true, secure: false, target };

export default { '/api': route, '/uploads': route };
