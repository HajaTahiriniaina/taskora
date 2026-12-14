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
  boardBackend,
  BoardShell,
  expectT1Upstream,
  ROUTING_MARKER,
  suffix,
  waitApi,
} from './boards';
import { storeSession } from './session';

// e2e @board (phase 3, tranches T2, T3, T4 et T5) : listes, cartes, archives, corbeille douce,
// historique ; étiquettes, champs personnalisés, checklists ; commentaires ; suppression
// définitive. Ordres de travail T2 §6.1, T3 §7, T4 §7 et T5 §7 : six configurations d'amonts,
// vérifiées par le marqueur.

/**
 * Configuration d'amonts de la pile : C0 = T1 à T5 sur Symfony ; C1 = T1 sur board ; C2 = T1 et
 * T2 sur board ; C3 = T1, T2 et T3 sur board ; C4 = T1 à T4 sur board ; C5 = T1 à T5 sur board.
 * Ordre joué en CI : C1 → C5 → C4 → C3 → C2 → C0 (frontend.md §12.1 ; C5 → C4 est le retour de T5
 * seule). Retour arrière LIFO (ordres de travail T3 §1, T4 §1 et T5 §1) : « T1 sur Symfony, T2 sur
 * board », « T2 sur Symfony, T3 sur board », « T1 sur Symfony, T3 sur board », « T4 sur board avec
 * T1 ou T2 sur Symfony » et « T5 sur board avec T1 ou T2 sur Symfony » sont interdites. « T1, T2,
 * T4 sur board, T3 sur Symfony » et « T1, T2, T5 sur board, T3 et T4 sur Symfony » sont permises,
 * mais seul board-compat les joue (aucune configuration e2e).
 */
export type BoardConfig = 'C0' | 'C1' | 'C2' | 'C3' | 'C4' | 'C5';
export type Backend = 'board' | 'symfony';

const CONFIGS: Record<
  BoardConfig,
  { t1: Backend; t2: Backend; t3: Backend; t4: Backend; t5: Backend }
> = {
  C0: { t1: 'symfony', t2: 'symfony', t3: 'symfony', t4: 'symfony', t5: 'symfony' },
  C1: { t1: 'board', t2: 'symfony', t3: 'symfony', t4: 'symfony', t5: 'symfony' },
  C2: { t1: 'board', t2: 'board', t3: 'symfony', t4: 'symfony', t5: 'symfony' },
  C3: { t1: 'board', t2: 'board', t3: 'board', t4: 'symfony', t5: 'symfony' },
  C4: { t1: 'board', t2: 'board', t3: 'board', t4: 'board', t5: 'symfony' },
  C5: { t1: 'board', t2: 'board', t3: 'board', t4: 'board', t5: 'board' },
};

/**
 * Configuration jouée (E2E_BOARD_CONFIG), après contrôle de sa cohérence avec les amonts
 * déclarés par E2E_BOARD_BACKEND (T1), E2E_BOARD_T2_BACKEND (T2), E2E_BOARD_T3_BACKEND (T3),
 * E2E_BOARD_T4_BACKEND (T4) et E2E_BOARD_T5_BACKEND (T5).
 */
export function boardConfig(): BoardConfig {
  const value = process.env['E2E_BOARD_CONFIG'];
  if (
    value !== 'C0' &&
    value !== 'C1' &&
    value !== 'C2' &&
    value !== 'C3' &&
    value !== 'C4' &&
    value !== 'C5'
  ) {
    throw new Error(
      'E2E_BOARD_CONFIG doit valoir « C0 », « C1 », « C2 », « C3 », « C4 » ou « C5 » pour les ' +
        'e2e @board.',
    );
  }
  const t1 = boardBackend();
  const t2 = declaredT2Backend();
  const t3 = declaredT3Backend();
  const t4 = declaredT4Backend();
  const t5 = declaredT5Backend();
  if (t3 === 'board' && (t1 !== 'board' || t2 !== 'board')) {
    throw new Error(
      `Configuration interdite : E2E_BOARD_T3_BACKEND=board avec E2E_BOARD_BACKEND=${t1} et ` +
        `E2E_BOARD_T2_BACKEND=${t2}. « T2 sur Symfony, T3 sur board » et « T1 sur Symfony, T3 ` +
        'sur board » sont interdites (LIFO : T3 revient sur Symfony avant T2, et T2 avant T1).',
    );
  }
  if (t4 === 'board' && (t1 !== 'board' || t2 !== 'board')) {
    throw new Error(
      `Configuration interdite : E2E_BOARD_T4_BACKEND=board avec E2E_BOARD_BACKEND=${t1} et ` +
        `E2E_BOARD_T2_BACKEND=${t2}. « T4 sur board avec T1 ou T2 sur Symfony » est interdite ` +
        '(LIFO : T4 revient sur Symfony avant T2, et T2 avant T1).',
    );
  }
  if (t5 === 'board' && (t1 !== 'board' || t2 !== 'board')) {
    throw new Error(
      `Configuration interdite : E2E_BOARD_T5_BACKEND=board avec E2E_BOARD_BACKEND=${t1} et ` +
        `E2E_BOARD_T2_BACKEND=${t2}. « T5 sur board avec T1 ou T2 sur Symfony » est interdite ` +
        '(LIFO : T5 revient sur Symfony avant T2, et T2 avant T1).',
    );
  }
  const expected = CONFIGS[value];
  if (
    t1 !== expected.t1 ||
    t2 !== expected.t2 ||
    t3 !== expected.t3 ||
    t4 !== expected.t4 ||
    t5 !== expected.t5
  ) {
    throw new Error(
      `Configuration incohérente : E2E_BOARD_CONFIG=${value} impose E2E_BOARD_BACKEND=` +
        `${expected.t1}, E2E_BOARD_T2_BACKEND=${expected.t2}, E2E_BOARD_T3_BACKEND=` +
        `${expected.t3}, E2E_BOARD_T4_BACKEND=${expected.t4} et E2E_BOARD_T5_BACKEND=` +
        `${expected.t5} (reçu « ${t1} », « ${t2} », « ${t3} », « ${t4} » et « ${t5} »). ` +
        '« T1 sur Symfony, T2 sur board » est interdite (LIFO).',
    );
  }
  return value;
}

function declaredT2Backend(): Backend {
  const value = process.env['E2E_BOARD_T2_BACKEND'];
  if (value !== 'board' && value !== 'symfony') {
    throw new Error(
      'E2E_BOARD_T2_BACKEND doit valoir « symfony » ou « board » pour les e2e @board.',
    );
  }
  return value;
}

function declaredT3Backend(): Backend {
  const value = process.env['E2E_BOARD_T3_BACKEND'];
  if (value !== 'board' && value !== 'symfony') {
    throw new Error(
      'E2E_BOARD_T3_BACKEND doit valoir « symfony » ou « board » pour les e2e @board ' +
        '(variable obligatoire dans les cinq configurations, frontend.md §10.2 et §11.3).',
    );
  }
  return value;
}

function declaredT4Backend(): Backend {
  const value = process.env['E2E_BOARD_T4_BACKEND'];
  if (value !== 'board' && value !== 'symfony') {
    throw new Error(
      'E2E_BOARD_T4_BACKEND doit valoir « symfony » ou « board » pour les e2e @board ' +
        '(variable obligatoire dans les cinq configurations, frontend.md §11.3).',
    );
  }
  return value;
}

function declaredT5Backend(): Backend {
  const value = process.env['E2E_BOARD_T5_BACKEND'];
  if (value !== 'board' && value !== 'symfony') {
    throw new Error(
      'E2E_BOARD_T5_BACKEND doit valoir « symfony » ou « board » pour les e2e @board ' +
        '(variable obligatoire dans les six configurations, frontend.md §12.3).',
    );
  }
  return value;
}

/** Amont de la tranche T2 (BOARD_T2_UPSTREAM), cohérent avec la configuration. */
export function t2Backend(): Backend {
  boardConfig();
  return declaredT2Backend();
}

/** Amont de la tranche T3 (BOARD_T3_UPSTREAM), cohérent avec la configuration. */
export function t3Backend(): Backend {
  boardConfig();
  return declaredT3Backend();
}

/** Amont de la tranche T4 (BOARD_T4_UPSTREAM), cohérent avec la configuration. */
export function t4Backend(): Backend {
  boardConfig();
  return declaredT4Backend();
}

/** Attendu paramétré par l'amont T2 : réservé aux divergences voulues (ordre de travail §1.4). */
export function byT2<T>(expected: { board: T; symfony: T }): T {
  return expected[t2Backend()];
}

/**
 * Attendu paramétré par l'amont T3 : réservé aux divergences voulues de T3 visibles du front
 * (ordre de travail T3 §1.6 : E25, E26…). Chaque usage renvoie en commentaire à sa divergence.
 */
export function byT3<T>(expected: { board: T; symfony: T }): T {
  return expected[t3Backend()];
}

/**
 * Attendu paramétré par l'amont T4 : réservé aux divergences voulues de T4 visibles du front
 * (ordre de travail T4 §1.4 et §1.6 : E2 corrigé…). Chaque usage renvoie en commentaire à sa
 * divergence.
 */
export function byT4<T>(expected: { board: T; symfony: T }): T {
  return expected[t4Backend()];
}

/** Amont de la tranche T5 (BOARD_T5_UPSTREAM), cohérent avec la configuration. */
export function t5Backend(): Backend {
  boardConfig();
  return declaredT5Backend();
}

/**
 * Attendu paramétré par l'amont T5 : réservé aux divergences voulues de T5 visibles du front
 * (ordre de travail T5 §1.6 : E12…). Aucune n'est utilisée aujourd'hui : les statuts et messages
 * sont ceux de Symfony sur les deux amonts. Chaque usage devra renvoyer en commentaire à sa
 * divergence.
 */
export function byT5<T>(expected: { board: T; symfony: T }): T {
  return expected[t5Backend()];
}

type WithHeaders = { headers(): Record<string, string>; url(): string };

/** La réponse d'une route T2 vient de l'amont attendu (marqueur présent si et seulement si board). */
export function expectT2Upstream(response: WithHeaders) {
  const marker = response.headers()[ROUTING_MARKER];
  if (t2Backend() === 'board') {
    expect(marker, `route T2 servie par board-service : ${path(response.url())}`).toBe('board');
  } else {
    expect(marker, `route T2 servie par Symfony : ${path(response.url())}`).toBeUndefined();
  }
}

/** La réponse d'une route T3 vient de l'amont attendu (marqueur présent si et seulement si board). */
export function expectT3Upstream(response: WithHeaders) {
  const marker = response.headers()[ROUTING_MARKER];
  if (t3Backend() === 'board') {
    expect(marker, `route T3 servie par board-service : ${path(response.url())}`).toBe('board');
  } else {
    expect(marker, `route T3 servie par Symfony : ${path(response.url())}`).toBeUndefined();
  }
}

/** La réponse d'une route T4 vient de l'amont attendu (marqueur présent si et seulement si board). */
export function expectT4Upstream(response: WithHeaders) {
  const marker = response.headers()[ROUTING_MARKER];
  if (t4Backend() === 'board') {
    expect(marker, `route T4 servie par board-service : ${path(response.url())}`).toBe('board');
  } else {
    expect(marker, `route T4 servie par Symfony : ${path(response.url())}`).toBeUndefined();
  }
}

/** La réponse d'une route T5 vient de l'amont attendu (marqueur présent si et seulement si board). */
export function expectT5Upstream(response: WithHeaders) {
  const marker = response.headers()[ROUTING_MARKER];
  if (t5Backend() === 'board') {
    expect(marker, `route T5 servie par board-service : ${path(response.url())}`).toBe('board');
  } else {
    expect(marker, `route T5 servie par Symfony : ${path(response.url())}`).toBeUndefined();
  }
}

/** Routes hors T1 à T5 (pièces jointes, téléversements, notifications…) : jamais de marqueur. */
export function expectNoMarker(response: WithHeaders) {
  expect(
    response.headers()[ROUTING_MARKER],
    `route toujours servie par Symfony : ${path(response.url())}`,
  ).toBeUndefined();
}

function path(url: string): string {
  return new URL(url, 'http://e2e.invalid').pathname;
}

// Expressions reprises de frontend/nginx.conf (blocs T1, T2, T3, T4 et T5).
const T1_PATH =
  /^\/api\/(?:boards|boards\/[^/]+|boards\/[^/]+\/(?:favorite|members)|boards\/[^/]+\/members\/[^/]+|boards\/[^/]+\/invitations\/[^/]+|trash\/boards|trash\/boards\/[^/]+\/restore)$/;
const T2_PATH =
  /^\/api\/(?:boards\/[^/]+\/(?:lists|lists\/reorder|cards|archived|archived-lists|trash)|lists\/[^/]+(?:\/(?:cards|archive|restore))?|cards\/[^/]+|cards\/[^/]+\/(?:move|archive|restore|assignees|activity)|trash\/(?:cards|lists)\/[^/]+\/restore)$/;

const T3_PATH =
  /^\/api\/(?:boards\/[^/]+\/(?:labels|custom-fields)|labels\/[^/]+|custom-fields\/[^/]+|cards\/[^/]+\/custom-fields\/[^/]+|cards\/[^/]+\/checklist|checklist\/[^/]+)$/;

const T4_PATH = /^\/api\/(?:cards\/[^/]+\/comments|comments\/[^/]+)$/;

const T5_PATH = /^\/api\/trash\/(?:cards|lists|boards)\/[^/]+$/;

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

/** Vérifie l'amont d'une réponse d'après son chemin (T1 à T5 ou toujours Symfony). */
export function expectUpstream(response: WithHeaders) {
  const slice = sliceOf(response.url());
  if (slice === 't1') expectT1Upstream(response);
  else if (slice === 't2') expectT2Upstream(response);
  else if (slice === 't3') expectT3Upstream(response);
  else if (slice === 't4') expectT4Upstream(response);
  else if (slice === 't5') expectT5Upstream(response);
  else expectNoMarker(response);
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
    const expected: Record<Slice, string | undefined> = {
      other: undefined,
      t1: boardBackend() === 'board' ? 'board' : undefined,
      t2: t2Backend() === 'board' ? 'board' : undefined,
      t3: t3Backend() === 'board' ? 'board' : undefined,
      t4: t4Backend() === 'board' ? 'board' : undefined,
      t5: t5Backend() === 'board' ? 'board' : undefined,
    };
    return this.entries
      .filter((e) => e.marker !== expected[sliceOf(e.url.href)])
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
 * `test` des suites @board T2 à T5 : la configuration est exigée, et l'amont de **chaque** requête
 * /api émise par le navigateur est vérifié à la fin du test.
 */
export const test = base.extend<{ upstreams: UpstreamLog }>({
  upstreams: [
    async ({ context }, use) => {
      boardConfig();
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

/** Cartes créées une par une (ordre et positions déterministes sur les deux amonts). */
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

/** Notifications du tableau pour ce compte : route toujours Symfony, jamais marquée. */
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
 * 5 s sur un 5xx de Symfony, deux fils de livraison après commit et un relais en parallèle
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

/** Envoi d'un fichier par l'API (route toujours Symfony). */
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
  expectNoMarker(response);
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
