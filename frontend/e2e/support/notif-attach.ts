import { APIRequestContext, APIResponse, expect } from '@playwright/test';

import { TestAccount } from './accounts';
import { bearer } from './boards';

// Aides des e2e @notif (panneau 🔔) et @attachment (pièces jointes, /uploads) : données
// synthétiques créées par l'API dans chaque test, appels sans dépendance aux variables
// E2E_BOARD_* (aucun contrôle d'amont des routes de board). L'amont de notification-service et
// d'attachment-service est contrôlé, quand il est déclaré, par `expectBackend`.

export const ROUTING_MARKER = 'x-taskora-backend';

/**
 * Amont attendu d'une route, déclaré par une variable d'environnement (E2E_NOTIFICATION_T1_BACKEND,
 * E2E_ATTACHMENT_T1_BACKEND, E2E_ATTACHMENT_T2_BACKEND) : `symfony` → aucun marqueur ;
 * `notification` ou `attachment` → marqueur `X-Taskora-Backend` égal ; variable absente → aucun
 * contrôle (les scénarios ne dépendent pas de l'amont, seule la preuve de l'amont est facultative).
 */
export function expectBackend(
  response: { headers(): Record<string, string>; url(): string },
  variable: string,
  marker: 'attachment' | 'notification',
): void {
  const declared = process.env[variable];
  if (declared === undefined || declared === '') return;
  const actual = response.headers()[ROUTING_MARKER];
  const where = new URL(response.url(), 'http://e2e.invalid').pathname;
  if (declared === 'symfony') {
    expect(actual, `${where} servi par Symfony (aucun marqueur)`).toBeUndefined();
  } else {
    expect(actual, `${where} servi par ${marker}-service`).toBe(marker);
  }
}

export const expectNotificationBackend = (response: Parameters<typeof expectBackend>[0]) =>
  expectBackend(response, 'E2E_NOTIFICATION_T1_BACKEND', 'notification');
export const expectAttachmentT1Backend = (response: Parameters<typeof expectBackend>[0]) =>
  expectBackend(response, 'E2E_ATTACHMENT_T1_BACKEND', 'attachment');
export const expectAttachmentT2Backend = (response: Parameters<typeof expectBackend>[0]) =>
  expectBackend(response, 'E2E_ATTACHMENT_T2_BACKEND', 'attachment');

type Method = 'DELETE' | 'GET' | 'PATCH' | 'POST' | 'PUT';

/** Appel d'API par un compte, réponse brute. */
export function raw(
  request: APIRequestContext,
  account: TestAccount,
  method: Method,
  url: string,
  data?: unknown,
): Promise<APIResponse> {
  return request.fetch(url, { data, headers: bearer(account), method });
}

/** Même appel, statut exigé, corps JSON rendu. */
export async function call<T>(
  request: APIRequestContext,
  account: TestAccount,
  method: Method,
  url: string,
  status: number,
  data?: unknown,
): Promise<T> {
  const response = await raw(request, account, method, url, data);
  expect(response.status(), `${method} ${url}`).toBe(status);
  return (status === 204 ? undefined : await response.json()) as T;
}

export interface BoardRef {
  id: number;
  title: string;
}

export interface CardRef {
  id: number;
  title: string;
}

export interface SeededBoard {
  board: BoardRef;
  listId: number;
}

let counter = 0;

/** Suffixe unique (processus, horloge, compteur) pour les titres de test. */
export function unique(): string {
  counter += 1;
  return `${Date.now().toString(36)}${counter}${Math.random().toString(36).slice(2, 6)}`;
}

/** Tableau neuf (sans contenu par défaut) avec une liste. */
export async function seedBoard(
  request: APIRequestContext,
  owner: TestAccount,
  label: string,
): Promise<SeededBoard> {
  const title = `${label} ${unique()}`;
  const board = await call<BoardRef>(request, owner, 'POST', '/api/boards', 201, {
    title,
    withDefaults: false,
  });
  const list = await call<{ id: number }>(
    request,
    owner,
    'POST',
    `/api/boards/${board.id}/lists`,
    201,
    { title: 'À faire' },
  );
  return { board: { id: board.id, title }, listId: list.id };
}

/** Ajoute un compte existant comme membre : notifie le nouveau membre (board_invite). */
export async function join(
  request: APIRequestContext,
  owner: TestAccount,
  boardId: number,
  member: TestAccount,
  role: 'admin' | 'member' = 'member',
): Promise<void> {
  await call(request, owner, 'POST', `/api/boards/${boardId}/members`, 201, {
    email: member.email,
    role,
  });
}

export async function newCard(
  request: APIRequestContext,
  actor: TestAccount,
  listId: number,
  title: string,
): Promise<CardRef> {
  const card = await call<{ id: number }>(
    request,
    actor,
    'POST',
    `/api/lists/${listId}/cards`,
    201,
    { title },
  );
  return { id: card.id, title };
}

/** Crée une carte et l'assigne : notification `card_assigned` pour l'assigné. */
export async function assignedCard(
  request: APIRequestContext,
  actor: TestAccount,
  listId: number,
  assignee: TestAccount,
  title: string,
): Promise<CardRef> {
  const card = await newCard(request, actor, listId, title);
  await call(request, actor, 'POST', `/api/cards/${card.id}/assignees`, 200, {
    userId: assignee.user.id,
  });
  return card;
}

export interface NotificationDto {
  actor: null | { id: number; name: string };
  boardId: null | number;
  boardTitle: null | string;
  cardId: null | number;
  createdAt: string;
  id: number;
  message: string;
  read: boolean;
  type: string;
}

export interface NotificationList {
  items: NotificationDto[];
  unread: number;
}

/** GET /api/notifications du compte (route de notification, amont contrôlé si déclaré). */
export async function listNotifications(
  request: APIRequestContext,
  account: TestAccount,
): Promise<NotificationList> {
  const response = await raw(request, account, 'GET', '/api/notifications');
  expect(response.status(), 'GET /api/notifications').toBe(200);
  expectNotificationBackend(response);
  return (await response.json()) as NotificationList;
}

/** Attend (livraison asynchrone possible après migration) que le compteur de non lues atteigne n. */
export async function waitUnread(
  request: APIRequestContext,
  account: TestAccount,
  expected: number,
): Promise<void> {
  await expect
    .poll(
      async () => {
        const response = await raw(request, account, 'GET', '/api/notifications/unread-count');
        expect(response.status(), 'GET /api/notifications/unread-count').toBe(200);
        expectNotificationBackend(response);
        return ((await response.json()) as { unread: number }).unread;
      },
      { message: `${expected} notification(s) non lue(s)`, timeout: 30_000 },
    )
    .toBe(expected);
}

/** Id d'une notification de ce compte dont le message contient ce texte (attend sa livraison). */
export async function notificationWith(
  request: APIRequestContext,
  account: TestAccount,
  text: string,
): Promise<NotificationDto> {
  let found: NotificationDto | undefined;
  await expect
    .poll(
      async () => {
        found = (await listNotifications(request, account)).items.find((n) =>
          n.message.includes(text),
        );
        return found !== undefined;
      },
      { message: `notification contenant « ${text} »`, timeout: 30_000 },
    )
    .toBe(true);
  return found!;
}
