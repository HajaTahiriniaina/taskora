import {
  APIRequestContext,
  APIResponse,
  test as base,
  BrowserContext,
  expect,
  Locator,
  Page,
} from '@playwright/test';

import { TestAccount } from './accounts';
import {
  apiCreateBoard,
  AppNotification,
  bearer,
  BoardShell,
  expectT1Upstream,
  ROUTING_MARKER,
  suffix,
  waitApi,
} from './boards';
import { expectAttachmentT2Backend } from './notif-attach';
import { storeSession } from './session';

// e2e @board (phase 3, tranches T2, T3, T4 et T5) : listes, cartes, archives, corbeille douce,
// historique ; étiquettes, champs personnalisés, checklists ; commentaires ; suppression
// définitive. Chaque réponse est contrôlée par le marqueur du service Java qui la sert.

type WithHeaders = { headers(): Record<string, string>; url(): string };

/** La réponse d'une route T2 (listes, cartes, archives, historique) vient de board-service. */
export function expectT2Upstream(response: WithHeaders) {
  expectService(response, 'board');
}

/** La réponse d'une route T3 (étiquettes, champs, checklists) vient de board-service. */
export function expectT3Upstream(response: WithHeaders) {
  expectService(response, 'board');
}

/** La réponse d'une route T4 (commentaires) vient de board-service. */
export function expectT4Upstream(response: WithHeaders) {
  expectService(response, 'board');
}

/** La réponse d'une route T5 (suppressions définitives) vient de board-service. */
export function expectT5Upstream(response: WithHeaders) {
  expectService(response, 'board');
}

/** Services Java qui marquent leurs réponses. */
export type Service = 'attachment' | 'board' | 'import' | 'notification';

function expectService(response: WithHeaders, service: Service | undefined) {
  expect(
    response.headers()[ROUTING_MARKER],
    `${path(response.url())} servi par ${service ? `${service}-service` : 'un amont sans marqueur'}`,
  ).toBe(service);
}

function path(url: string): string {
  return new URL(url, 'http://e2e.invalid').pathname;
}

// Expressions reprises de frontend/nginx.conf (blocs T1, T2, T3, T4 et T5).
const T1_PATH =
  /^\/api\/(?:boards|boards\/[^/]+|boards\/[^/]+\/(?:favorite|members)|boards\/[^/]+\/members\/[^/]+|boards\/[^/]+\/invitations\/[^/]+|trash\/boards|trash\/boards\/[^/]+\/restore)$/;
const T2_PATH =
  /^\/api\/(?:boards\/[^/]+\/(?:lists|lists\/reorder|cards|archived|archived-lists|trash|snapshot)|lists\/[^/]+(?:\/(?:cards|archive|restore))?|cards\/[^/]+|cards\/[^/]+\/(?:move|archive|restore|assignees|activity)|trash\/(?:cards|lists)\/[^/]+\/restore)$/;

const T3_PATH =
  /^\/api\/(?:boards\/[^/]+\/(?:labels|custom-fields)|labels\/[^/]+|custom-fields\/[^/]+|cards\/[^/]+\/custom-fields\/[^/]+|cards\/[^/]+\/checklist|checklist\/[^/]+)$/;

const T4_PATH = /^\/api\/(?:cards\/[^/]+\/comments|comments\/[^/]+)$/;

const T5_PATH = /^\/api\/trash\/(?:cards|lists|boards)\/[^/]+$/;

// Hors board, expressions reprises des blocs d'attachment, de notification et d'import.
const ATTACHMENT_PATH =
  /^\/(?:uploads\/.*|api\/(?:attachments\/[^/]+(?:\/(?:content|preview))?|cards\/[^/]+\/attachments|uploads))$/;

const NOTIFICATION_PATH = /^\/api\/(?:notifications|push)(?:\/.*)?$/;

const IMPORT_PATH =
  /^\/api\/(?:import\/trello(?:\/check)?|boards\/[^/]+\/trello-files(?:\/(?:transfer|retry))?)$/;

export type Slice = 'other' | 't1' | 't2' | 't3' | 't4' | 't5';

export function sliceOf(url: string): Slice {
  const pathname = path(url);
  if (T1_PATH.test(pathname)) return 't1';
  if (T2_PATH.test(pathname)) return 't2';
  if (T3_PATH.test(pathname)) return 't3';
  if (T4_PATH.test(pathname)) return 't4';
  if (T5_PATH.test(pathname)) return 't5';
  return 'other';
}

/**
 * Service attendu d'après le chemin. Identity (/api/auth/, /api/me), la santé et les routes
 * inconnues : aucun marqueur.
 */
export function serviceOf(url: string): Service | undefined {
  if (sliceOf(url) !== 'other') return 'board';
  const pathname = path(url);
  if (ATTACHMENT_PATH.test(pathname)) return 'attachment';
  if (NOTIFICATION_PATH.test(pathname)) return 'notification';
  if (IMPORT_PATH.test(pathname)) return 'import';
  return undefined;
}

/** Vérifie l'amont d'une réponse d'après son chemin. */
export function expectUpstream(response: WithHeaders) {
  expectService(response, serviceOf(response.url()));
}

/** Journal des requêtes /api et /uploads émises par les pages d'un test, avec leur amont. */
export class UpstreamLog {
  readonly entries: { marker: string | undefined; method: string; url: URL }[] = [];

  /** Requêtes observées pour une méthode et un motif de chemin. */
  matching(method: string, pattern: RegExp): URL[] {
    return this.entries
      .filter((e) => e.method === method && pattern.test(e.url.pathname))
      .map((e) => e.url);
  }

  /** Requêtes dont l'amont n'est pas celui attendu. */
  violations(): string[] {
    return this.entries
      .filter((e) => e.marker !== serviceOf(e.url.href))
      .map((e) => `${e.method} ${e.url.pathname} → marqueur ${e.marker ?? 'absent'}`);
  }

  watch(context: BrowserContext) {
    context.on('response', (response) => {
      const url = new URL(response.url());
      if (!/^\/(?:api|uploads)\//.test(url.pathname)) return;
      this.entries.push({
        marker: response.headers()[ROUTING_MARKER],
        method: response.request().method(),
        url,
      });
    });
  }
}

/**
 * `test` des suites @board T2 à T5 : l'amont de **chaque** requête
 * /api émise par le navigateur est vérifié à la fin du test.
 */
export const test = base.extend<{ upstreams: UpstreamLog }>({
  upstreams: [
    async ({ context }, use) => {
      const log = new UpstreamLog();
      log.watch(context);
      await use(log);
      expect(log.violations(), 'amont de chaque requête du navigateur').toEqual([]);
    },
    { auto: true },
  ],
});

export interface UserRef {
  id: number;
  name: string;
}

export interface ListDto {
  archivedAt: null | string;
  cardCount: number;
  color: null | string;
  id: number;
  position: number;
  title: string;
}

export interface AttachmentDto {
  commentId: null | number;
  createdAt: string;
  id: number;
  image: boolean;
  name: string;
  thumbUrl: null | string;
  url: string;
}

export interface CardDto {
  archivedAt: null | string;
  assignees: UserRef[];
  attachmentCount: number;
  checklistDone: number;
  checklistTotal: number;
  commentCount: number;
  completed: boolean;
  cover: null | string;
  coverAttachmentId: null | number;
  coverImage: null | string;
  createdAt: string;
  customValues: Record<string, unknown>;
  description: null | string;
  dueDate: null | string;
  id: number;
  labelIds: number[];
  listId: number;
  number: number;
  position: number;
  priority: string;
  title: string;
}

export interface CardDetailDto extends CardDto {
  attachments: AttachmentDto[];
  checklist: { content: string; done: boolean; id: number; position: number }[];
  comments: { content: string; createdAt: string; id: number }[];
  createdBy: null | UserRef;
  listArchived: boolean;
  listTitle: string;
}

export interface CardPageDto {
  hasMore: boolean;
  items: CardDto[];
  offset: number;
  total: number;
}

export interface ActivityDto {
  actor: UserRef;
  createdAt: string;
  data: Record<string, unknown>;
  id: number;
  type: string;
}

export interface ActivityPageDto {
  hasMore: boolean;
  items: ActivityDto[];
}

export interface TrashDto {
  cards: {
    archived: boolean;
    deletedAt: string;
    deletedBy: null | string;
    id: number;
    listDeleted: boolean;
    purgeAt: string;
    title: string;
  }[];
  lists: (ListDto & { deletedAt: string; deletedBy: null | string; purgeAt: string })[];
  retentionDays: number;
}

type Method = 'DELETE' | 'GET' | 'PATCH' | 'POST' | 'PUT';

/** Appel d'API par un compte : l'amont de la réponse est toujours vérifié. */
export async function call(
  request: APIRequestContext,
  account: TestAccount,
  method: Method,
  url: string,
  data?: unknown,
): Promise<APIResponse> {
  const response = await request.fetch(url, { data, headers: bearer(account), method });
  expectUpstream(response);
  return response;
}

/** Même appel, statut exigé, corps JSON rendu. */
export async function api<T>(
  request: APIRequestContext,
  account: TestAccount,
  method: Method,
  url: string,
  status: number,
  data?: unknown,
): Promise<T> {
  const response = await call(request, account, method, url, data);
  expect(response.status(), `${method} ${url}`).toBe(status);
  return (status === 204 ? undefined : await response.json()) as T;
}

/** Statut et corps d'erreur exacts. */
export async function expectError(response: APIResponse, status: number, error: string) {
  expect(response.status(), path(response.url())).toBe(status);
  expect(await response.json(), path(response.url())).toEqual({ error });
}

export function createList(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  title: string,
): Promise<ListDto> {
  return api(request, account, 'POST', `/api/boards/${boardId}/lists`, 201, { title });
}

export function createCard(
  request: APIRequestContext,
  account: TestAccount,
  listId: number,
  title: string,
): Promise<CardDto> {
  return api(request, account, 'POST', `/api/lists/${listId}/cards`, 201, { title });
}

/** Cartes créées une par une (ordre et positions déterministes). */
export async function createCards(
  request: APIRequestContext,
  account: TestAccount,
  listId: number,
  titles: string[],
): Promise<CardDto[]> {
  const cards: CardDto[] = [];
  for (const title of titles) cards.push(await createCard(request, account, listId, title));
  return cards;
}

/** Tableau neuf sans contenu par défaut, avec les listes demandées. */
export async function boardWithLists(
  request: APIRequestContext,
  owner: TestAccount,
  titles: string[],
): Promise<{ board: BoardShell; lists: ListDto[] }> {
  const board = await apiCreateBoard(request, owner, {
    title: `E2E T2 ${suffix()}`,
    withDefaults: false,
  });
  const lists: ListDto[] = [];
  for (const title of titles) lists.push(await createList(request, owner, board.id, title));
  return { board, lists };
}

export async function addMember(
  request: APIRequestContext,
  owner: TestAccount,
  boardId: number,
  member: TestAccount,
) {
  await api(request, owner, 'POST', `/api/boards/${boardId}/members`, 201, {
    email: member.email,
    role: 'member',
  });
}

export function getBoard(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
): Promise<BoardShell> {
  return api(request, account, 'GET', `/api/boards/${boardId}`, 200);
}

export function getCard(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
): Promise<CardDetailDto> {
  return api(request, account, 'GET', `/api/cards/${cardId}`, 200);
}

export function patchCard(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  data: Record<string, unknown>,
): Promise<CardDetailDto> {
  return api(request, account, 'PATCH', `/api/cards/${cardId}`, 200, data);
}

export function listCards(
  request: APIRequestContext,
  account: TestAccount,
  listId: number,
  query = '',
): Promise<CardPageDto> {
  return api(request, account, 'GET', `/api/lists/${listId}/cards${query}`, 200);
}

/** Cartes ouvertes d'une liste : [titre, position], dans l'ordre renvoyé. */
export async function positions(
  request: APIRequestContext,
  account: TestAccount,
  listId: number,
): Promise<[string, number][]> {
  const page = await listCards(request, account, listId, '?limit=200');
  return page.items.map((c) => [c.title, c.position]);
}

/** Positions contiguës 0..n-1 dans l'ordre des titres donnés. */
export function contiguous(titles: string[]): [string, number][] {
  return titles.map((title, index) => [title, index]);
}

/** Historique d'une carte, du plus récent au plus ancien (100 entrées au plus). */
export async function activities(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
): Promise<ActivityDto[]> {
  const page = await api<ActivityPageDto>(
    request,
    account,
    'GET',
    `/api/cards/${cardId}/activity?limit=100`,
    200,
  );
  return page.items;
}

export async function activitiesOfType(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  type: string,
): Promise<Record<string, unknown>[]> {
  const items = await activities(request, account, cardId);
  return items.filter((a) => a.type === type).map((a) => a.data);
}

export function boardTrash(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
): Promise<TrashDto> {
  return api(request, account, 'GET', `/api/boards/${boardId}/trash`, 200);
}

type Notice = Pick<AppNotification, 'message' | 'type'>;

/** Notifications du tableau pour ce compte (notification-service). */
async function boardNotifications(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
): Promise<Notice[]> {
  const body = await api<{ items: AppNotification[] }>(
    request,
    account,
    'GET',
    '/api/notifications',
    200,
  );
  return body.items
    .filter((n) => n.boardId === boardId)
    .map((n) => ({ message: n.message, type: n.type }));
}

/** Attend qu'au moins `count` notifications du tableau soient arrivées (outbox asynchrone). */
export async function waitNotifications(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  count: number,
): Promise<Notice[]> {
  let items: Notice[] = [];
  await expect
    .poll(
      async () => {
        items = await boardNotifications(request, account, boardId);
        return items.length;
      },
      { message: `${count} notification(s) livrée(s)`, timeout: 30_000 },
    )
    .toBeGreaterThanOrEqual(count);
  return items;
}

/** Préfixe des cartes témoins : leurs notifications ne comptent jamais parmi les attendues. */
const SENTINEL = 'Témoin outbox';

/**
 * Affirme que le destinataire reçoit **exactement** les notifications attendues de ce type
 * (messages triés : ensemble avec multiplicités, l'ordre de livraison n'est pas supposé).
 *
 * L'outbox de board-service ne garantit pas l'ordre : livraison au moins une fois, rejeu après
 * 5 s sur un 5xx de notification-service, deux fils de livraison après commit et un relais en parallèle
 * (`SKIP LOCKED`). D'où deux temps :
 * 1. présence : attente (30 s au plus) que l'ensemble filtré soit égal à l'attendu — une
 *    notification manquante, en trop ou en double fait échouer l'attente ;
 * 2. absence : une carte témoin neuve est assignée au destinataire, puis, une fois sa
 *    notification arrivée, l'ensemble relu doit être encore exactement l'attendu. La témoin
 *    laisse aux livraisons en cours le temps d'un aller-retour complet par l'outbox ; elle ne
 *    prouve pas un ordre.
 * Les notifications des témoins (préfixe `SENTINEL`) sont exclues des deux comparaisons.
 */
export async function expectNotificationsExactly(
  request: APIRequestContext,
  sentinel: { actor: TestAccount; listId: number },
  recipient: TestAccount,
  boardId: number,
  type: string,
  expected: string[],
  label: string,
): Promise<void> {
  const wanted = [...expected].sort();
  const ofType = (items: Notice[]) =>
    items
      .filter((n) => n.type === type && !n.message.includes(`« ${SENTINEL} `))
      .map((n) => n.message)
      .sort();
  await expect
    .poll(async () => ofType(await boardNotifications(request, recipient, boardId)), {
      message: `${label} : notifications ${type} attendues`,
      timeout: 30_000,
    })
    .toEqual(wanted);

  const title = `${SENTINEL} ${suffix()}`;
  const card = await createCard(request, sentinel.actor, sentinel.listId, title);
  await api(request, sentinel.actor, 'POST', `/api/cards/${card.id}/assignees`, 200, {
    userId: recipient.user.id,
  });
  let items: Notice[] = [];
  await expect
    .poll(
      async () => {
        items = await boardNotifications(request, recipient, boardId);
        return items.some((n) => n.message.includes(`« ${title} »`));
      },
      { message: `${label} : notification témoin livrée`, timeout: 30_000 },
    )
    .toBe(true);
  expect(ofType(items), `${label} : rien de plus après la témoin`).toEqual(wanted);
}

/** Envoi d'un fichier par l'API (attachment-service). */
export async function uploadFile(
  request: APIRequestContext,
  account: TestAccount,
  url: string,
  file: { base64: string; mimeType: string; name: string },
): Promise<APIResponse> {
  const response = await request.post(url, {
    headers: bearer(account),
    multipart: { file: filePayload(file) },
  });
  expectAttachmentT2Backend(response);
  expect(response.status(), url).toBe(201);
  return response;
}

export function filePayload(file: { base64: string; mimeType: string; name: string }) {
  return { buffer: Buffer.from(file.base64, 'base64'), mimeType: file.mimeType, name: file.name };
}

export async function attach(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  file: { base64: string; mimeType: string; name: string },
): Promise<AttachmentDto> {
  const response = await uploadFile(request, account, `/api/cards/${cardId}/attachments`, file);
  return (await response.json()) as AttachmentDto;
}

/** Image PNG synthétique dessinée par le navigateur (aucun fichier de test dans le dépôt). */
export async function pngFile(page: Page, name: string, width = 1600, height = 1000) {
  const base64 = await page.evaluate(
    ([w, h]) => {
      const canvas = document.createElement('canvas');
      canvas.width = w;
      canvas.height = h;
      const context = canvas.getContext('2d')!;
      context.fillStyle = '#0ea5e9';
      context.fillRect(0, 0, w, h);
      context.fillStyle = '#ec4899';
      context.fillRect(w / 4, h / 4, w / 2, h / 2);
      return canvas.toDataURL('image/png').split(',')[1];
    },
    [width, height] as const,
  );
  return { base64, mimeType: 'image/png', name };
}

export function textFile(name: string, mimeType = 'text/plain') {
  return { base64: btoa('fichier de test'), mimeType, name };
}

// ---------- page Tableau ----------

/** Ouvre le tableau avec la session du compte et attend la coquille (T1) et les cartes (T2). */
export async function openBoard(
  page: Page,
  account: TestAccount,
  boardId: number,
  query = '',
): Promise<void> {
  await storeSession(page, account);
  await gotoBoard(page, boardId, query);
}

export async function gotoBoard(page: Page, boardId: number, query = ''): Promise<void> {
  const shell = waitApi(page, 'GET', `/api/boards/${boardId}`);
  const cards = waitApi(page, 'GET', `/api/boards/${boardId}/cards`);
  await page.goto(`/boards/${boardId}${query}`);
  expectT1Upstream(await shell);
  expectT2Upstream(await cards);
}

export async function reloadBoard(page: Page, boardId: number): Promise<void> {
  const shell = waitApi(page, 'GET', `/api/boards/${boardId}`);
  const cards = waitApi(page, 'GET', `/api/boards/${boardId}/cards`);
  await page.reload();
  expectT1Upstream(await shell);
  expectT2Upstream(await cards);
}

export function columns(page: Page): Locator {
  return page.locator('section.list');
}

export function column(page: Page, title: string): Locator {
  return columns(page).filter({
    has: page.getByRole('heading', { exact: true, level: 2, name: title }),
  });
}

export function columnTitles(page: Page): Locator {
  return columns(page).getByRole('heading', { level: 2 });
}

/** Aperçu d'une carte sur le tableau, par son titre. */
export function cardTile(scope: Locator | Page, title: string): Locator {
  return scope.locator('tk-card-item').filter({ hasText: title });
}

/** Titres affichés des cartes d'une colonne (« #n Titre »). */
export function cardHeadings(scope: Locator): Locator {
  return scope.locator('tk-card-item').getByRole('heading', { level: 3 });
}

export function headings(cards: { number: number; title: string }[]): string[] {
  return cards.map((c) => `#${c.number} ${c.title}`);
}

/** Fiche carte ouverte (dialogue modal). */
export function cardModal(page: Page): Locator {
  return page.locator('tk-card-modal').getByRole('dialog');
}

/** Ouvre la fiche en cliquant sur la carte ; attend la fiche et l'historique (T2). */
export async function openCardFromBoard(page: Page, cardId: number, title: string) {
  const detail = waitApi(page, 'GET', `/api/cards/${cardId}`);
  const history = waitApi(page, 'GET', `/api/cards/${cardId}/activity`);
  await cardTile(page, title).getByRole('heading', { level: 3 }).click();
  expectT2Upstream(await detail);
  expectT2Upstream(await history);
  await expect(cardModal(page)).toBeVisible();
}

/** Ouvre le tableau directement sur la fiche (?card=<id>). */
export async function openCardByUrl(
  page: Page,
  account: TestAccount,
  boardId: number,
  cardId: number,
) {
  await storeSession(page, account);
  await gotoCard(page, boardId, cardId);
}

export async function gotoCard(page: Page, boardId: number, cardId: number) {
  const detail = waitApi(page, 'GET', `/api/cards/${cardId}`);
  const history = waitApi(page, 'GET', `/api/cards/${cardId}/activity`);
  await page.goto(`/boards/${boardId}?card=${cardId}`);
  const response = await detail;
  expect(response.status(), `GET /api/cards/${cardId}`).toBe(200);
  expectT2Upstream(response);
  expectT2Upstream(await history);
  await expect(cardModal(page)).toBeVisible();
  return (await response.json()) as CardDetailDto;
}

/** Glisser-déposer à la souris (CDK : seuil de départ puis survol progressif de la cible). */
export async function dragAndDrop(
  page: Page,
  source: Locator,
  target: Locator,
  at: { x?: number; y?: number } = {},
) {
  await source.hover();
  const from = (await source.boundingBox())!;
  const startX = from.x + from.width / 2;
  const startY = from.y + from.height / 2;
  await page.mouse.move(startX, startY);
  await page.mouse.down();
  await page.mouse.move(startX + 12, startY + 12, { steps: 4 });
  const to = (await target.boundingBox())!;
  const endX = to.x + to.width * (at.x ?? 0.5);
  const endY = to.y + to.height * (at.y ?? 0.5);
  await page.mouse.move(endX, endY, { steps: 25 });
  await page.mouse.move(endX + 1, endY + 1, { steps: 2 });
  await page.mouse.up();
}

/** Deux images rendues : laisse les observateurs (IntersectionObserver) se déclencher. */
export function nextFrames(page: Page) {
  return page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
}
