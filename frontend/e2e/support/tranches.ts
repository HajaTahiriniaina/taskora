import { test as base, expect, Page } from '@playwright/test';

import { base64Of, FileSpec } from './attach';

// Aides des e2e @tranches : pile de CI où toutes les tranches Spring sont routées, jouée avec la
// gateway en `legacy` puis active. Les services marquent leurs réponses (ATTACHMENT_ROUTING_MARKER,
// NOTIFICATION_ROUTING_MARKER, IMPORT_ROUTING_MARKER à « on ») : l'amont est exigé sans condition.
// Doublures, côté serveur seulement : service push fcm.googleapis.com et Trello.

/**
 * Polices de src/index.html (feuille de style de Google Fonts, présente sur tous les écrans) :
 * bloquées comme le reste, mais sans faire échouer le test. Seule exception à la garde.
 */
const FONT_HOSTS = ['fonts.googleapis.com', 'fonts.gstatic.com'];

/**
 * `test` avec la garde commune : toute requête du navigateur hors de la baseURL est bloquée et
 * fait échouer le test (seuls l'origine et le chemin sont rapportés, jamais la requête).
 */
export const test = base.extend<{ outsideGuard: void }>({
  outsideGuard: [
    async ({ baseURL, context }, use) => {
      const origin = new URL(baseURL!).origin;
      const outside: string[] = [];
      await context.route('**/*', async (route) => {
        const url = new URL(route.request().url());
        if (url.origin === origin) return route.fallback();
        if (!FONT_HOSTS.includes(url.hostname)) outside.push(`${url.origin}${url.pathname}`);
        return route.abort('blockedbyclient');
      });
      await use();
      expect(outside, 'requêtes du navigateur hors de la baseURL').toEqual([]);
    },
    { auto: true },
  ],
});

/** En-tête `X-Taskora-Backend` exigé : la réponse vient bien du service Spring de la tranche. */
export function expectServedBy(
  response: { headers(): Record<string, string>; url(): string },
  service: 'attachment' | 'import' | 'notification',
): void {
  const path = new URL(response.url(), 'http://e2e.invalid').pathname;
  expect(response.headers()['x-taskora-backend'], `${path} servi par ${service}-service`).toBe(
    service,
  );
}

export function randomHex(length: number): string {
  const bytes = new Uint8Array(length);
  globalThis.crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => (b % 16).toString(16)).join('');
}

// ---------- Web Push ----------

/** Endpoint du service push simulé ; préfixe `refuse` → 403, `parti` → 410, sinon 201. */
export function pushEndpoint(prefix: 'e2e' | 'refuse'): string {
  return `https://fcm.googleapis.com/fcm/send/${prefix}-${randomHex(32)}`;
}

/**
 * Simule `PushManager` (un vrai `subscribe` contacterait Google) et la permission de notification :
 * le Chromium headless de Playwright la laisse à « denied » malgré `permissions`. Ici « default »,
 * puis « granted » à la demande. Service worker, API et envoi chiffré restent réels ; les clés p256dh (point P-256) et auth sont de vraies clés WebCrypto.
 * L'abonnement vit le temps de la page. `window.__e2ePush` garde la clé serveur reçue et le nombre
 * de désabonnements.
 */
export async function simulatePushManager(page: Page, endpoint: string): Promise<void> {
  await page.addInitScript((url: string) => {
    const encode = (data: ArrayBuffer | Uint8Array): string =>
      btoa(String.fromCharCode(...new Uint8Array(data)))
        .replace(/\+/g, '-')
        .replace(/\//g, '_')
        .replace(/=+$/, '');
    let permission: NotificationPermission = 'default';
    Object.defineProperty(Notification, 'permission', { get: () => permission });
    Notification.requestPermission = async () => (permission = 'granted');
    const probe = { applicationServerKey: '', unsubscribed: 0 };
    Object.assign(window, { __e2ePush: probe });
    let current: null | PushSubscription = null;
    PushManager.prototype.getSubscription = async () => current;
    PushManager.prototype.subscribe = async (options?: PushSubscriptionOptionsInit) => {
      const serverKey = options?.applicationServerKey;
      if (!options?.userVisibleOnly || !serverKey || typeof serverKey === 'string') {
        throw new DOMException('options refusées', 'NotSupportedError');
      }
      probe.applicationServerKey = encode(new Uint8Array(serverKey as Uint8Array));
      const pair = await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, [
        'deriveBits',
      ]);
      const keys = {
        auth: encode(crypto.getRandomValues(new Uint8Array(16))),
        p256dh: encode(await crypto.subtle.exportKey('raw', pair.publicKey)),
      };
      current = {
        endpoint: url,
        expirationTime: null,
        toJSON: () => ({ endpoint: url, expirationTime: null, keys }),
        unsubscribe: async () => {
          current = null;
          probe.unsubscribed += 1;
          return true;
        },
      } as unknown as PushSubscription;
      return current;
    };
  }, endpoint);
}

export function pushProbe(
  page: Page,
): Promise<{ applicationServerKey: string; unsubscribed: number }> {
  return page.evaluate(
    () =>
      (window as unknown as { __e2ePush: { applicationServerKey: string; unsubscribed: number } })
        .__e2ePush,
  );
}

/** SHA-256 hexadécimal (`endpointHash` de GET /api/push). */
export async function sha256Hex(text: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, '0')).join('');
}

// ---------- Trello ----------

/** Seule clé admise par le faux Trello ; toute autre → 401. */
export const TRELLO_KEY = '0123456789abcdef0123456789abcdef';
export const REFUSED_TRELLO_KEY = 'ffffffffffffffffffffffffffffffff';
/** Jeton factice bien formé (le faux Trello les accepte tous). */
export const TRELLO_TOKEN = 'jetonFactice'.repeat(6);
export const TRELLO_ACCOUNT = 'Compte simulé';
/** Corps de tout fichier téléchargé sur le faux Trello. */
export const TRELLO_FILE_BODY = 'fichier-simule';

export interface TrelloCardSpec {
  /** Noms des fichiers déposés sur Trello ; `absent…` → 404 au téléchargement. */
  files?: string[];
  list: number;
  title: string;
}

export interface TrelloExport {
  cards: { files: { name: string; url: string }[]; title: string }[];
  json: string;
  lists: string[];
  title: string;
}

/** Petit export synthétique (champs lus par import-service, cf. sa fixture reference.json). */
export function trelloExport(label: string, specs: TrelloCardSpec[]): TrelloExport {
  const title = `${label} ${randomHex(8)}`;
  const lists = ['À trier', 'En cours'];
  const listIds = lists.map(() => randomHex(24));
  const date = '2026-12-01T09:00:00.000Z';
  const cards = specs.map((spec, index) => {
    const id = randomHex(24);
    const attachments = (spec.files ?? []).map((name) => {
      const attachmentId = randomHex(24);
      return {
        bytes: TRELLO_FILE_BODY.length,
        date,
        fileName: name,
        id: attachmentId,
        isMalicious: false,
        isUpload: true,
        name,
        url: `https://trello.com/1/cards/${id}/attachments/${attachmentId}/download/${name}`,
      };
    });
    return {
      attachments,
      badges: { comments: 0 },
      closed: false,
      desc: '',
      id,
      idLabels: [],
      idList: listIds[spec.list],
      idMembers: [],
      idShort: index + 1,
      name: spec.title,
      pos: (index + 1) * 1024,
    };
  });
  const json = JSON.stringify({
    actions: [],
    cards,
    checklists: [],
    closed: false,
    desc: 'Export synthétique',
    id: randomHex(24),
    labels: [],
    lists: lists.map((name, i) => ({ closed: false, id: listIds[i], name, pos: (i + 1) * 65536 })),
    members: [],
    name: title,
    prefs: { background: 'blue' },
  });
  return {
    cards: cards.map((c) => ({
      files: c.attachments.map((a) => ({ name: a.name, url: a.url })),
      title: c.name,
    })),
    json,
    lists,
    title,
  };
}

// ---------- document bureautique synthétique ----------

function crc32(data: Uint8Array): number {
  let crc = 0xffffffff;
  for (const byte of data) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit++) crc = (crc >>> 1) ^ (crc & 1 ? 0xedb88320 : 0);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

/** Archive ZIP sans compression (entrées ASCII). */
function storedZip(entries: [string, string][]): Uint8Array {
  const bytes: number[] = [];
  const directory: number[] = [];
  const le = (target: number[], value: number, size: number) => {
    for (let i = 0; i < size; i++) target.push((value >>> (8 * i)) & 0xff);
  };
  const append = (target: number[], data: Uint8Array) => {
    for (const byte of data) target.push(byte);
  };
  for (const [path, content] of entries) {
    const name = new TextEncoder().encode(path);
    const data = new TextEncoder().encode(content);
    const offset = bytes.length;
    // version, drapeaux, méthode (stockée), heure, date (1980-01-01), CRC, tailles, nom, extra
    const common: number[] = [];
    for (const [value, size] of [
      [20, 2],
      [0, 2],
      [0, 2],
      [0, 2],
      [33, 2],
      [crc32(data), 4],
      [data.length, 4],
      [data.length, 4],
      [name.length, 2],
      [0, 2],
    ]) {
      le(common, value, size);
    }
    le(bytes, 0x04034b50, 4);
    bytes.push(...common);
    append(bytes, name);
    append(bytes, data);
    le(directory, 0x02014b50, 4);
    le(directory, 20, 2);
    directory.push(...common);
    le(directory, 0, 2); // commentaire
    le(directory, 0, 2); // disque
    le(directory, 0, 2); // attributs internes
    le(directory, 0, 4); // attributs externes
    le(directory, offset, 4);
    append(directory, name);
  }
  const start = bytes.length;
  bytes.push(...directory);
  le(bytes, 0x06054b50, 4);
  le(bytes, 0, 4);
  le(bytes, entries.length, 2);
  le(bytes, entries.length, 2);
  le(bytes, directory.length, 4);
  le(bytes, start, 4);
  le(bytes, 0, 2);
  return Uint8Array.from(bytes);
}

export const DOCX_MIME = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document';

/** DOCX minimal (un paragraphe), construit dans le test. */
export function docxFile(name: string, text: string): FileSpec {
  const xml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>';
  const zip = storedZip([
    [
      '[Content_Types].xml',
      `${xml}<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">` +
        '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
        '<Default Extension="xml" ContentType="application/xml"/>' +
        `<Override PartName="/word/document.xml" ContentType="${DOCX_MIME}.main+xml"/></Types>`,
    ],
    [
      '_rels/.rels',
      `${xml}<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">` +
        '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>',
    ],
    [
      'word/document.xml',
      `${xml}<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">` +
        `<w:body><w:p><w:r><w:t>${text}</w:t></w:r></w:p></w:body></w:document>`,
    ],
  ]);
  return { base64: base64Of(zip), mimeType: DOCX_MIME, name };
}
