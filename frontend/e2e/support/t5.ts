import { APIRequestContext, APIResponse, expect, Locator, Page, Response } from '@playwright/test';

import { TestAccount } from './accounts';
import {
  apiCreateBoard,
  BoardShell,
  confirmDialog,
  settingsDrawer,
  suffix,
  waitApi,
} from './boards';
import {
  api,
  attach,
  call,
  CardDto,
  createCard,
  createList,
  expectT2Upstream,
  expectT5Upstream,
  ListDto,
  t5Backend,
  textFile,
} from './cards';

// e2e @board (phase 3, tranche T5) : suppression définitive depuis la corbeille (ordre de travail
// T5 §7, frontend.md §12). Données synthétiques créées dans chaque test ; tout titre et tout nom
// de fichier porte le motif « t5-secret- » (contrôle de fuite des journaux de board et d'api,
// frontend.md §12.4 point 7). Chaque réponse d'une route T5 est contrôlée par expectT5Upstream
// (call, api et fixture `upstreams`).

export const NOT_IN_TRASH = 'Cet élément n’est pas dans la corbeille.';
export const BOARD_NOT_IN_TRASH = 'Ce tableau n’est pas dans la corbeille.';
export const BOARD_IN_TRASH = 'Ce tableau est dans la corbeille.';
export const MEMBER_FORBIDDEN =
  'Seuls les administrateurs du tableau peuvent supprimer définitivement.';
export const OWNER_ONLY = 'Seul le propriétaire du tableau peut le restaurer ou le supprimer.';
/** E12 : identifiant non numérique sur une route T5, répondu par board-service. */
export const NOT_FOUND = 'Ressource introuvable.';
export const PURGE_TITLE = 'Supprimer définitivement ?';
export const IRREVERSIBLE = 'Cette action est irréversible.';

/** Identifiant qui n'a jamais existé : référence des réponses « inexistant ». */
export const UNKNOWN_ID = 999_999_999;

/** Titre ou nom synthétique portant le motif de contrôle de fuite. */
export function secret(label: string): string {
  return `t5-secret-${label}-${suffix()}`;
}

/** Nom de fichier synthétique (motif de fuite compris). */
export function secretFile(label: string): string {
  return `${secret(label)}.txt`;
}

export type Kind = 'boards' | 'cards' | 'lists';

export function purgeUrl(kind: Kind, id: number): string {
  return `/api/trash/${kind}/${id}`;
}

/** DELETE /api/trash/{kind}/{id} par l'API ; l'amont T5 de la réponse est vérifié. */
export function purge(
  request: APIRequestContext,
  account: TestAccount,
  kind: Kind,
  id: number | string,
): Promise<APIResponse> {
  return call(request, account, 'DELETE', `/api/trash/${kind}/${id}`);
}

/** Purge réussie : 204 sans corps. */
export async function purged(
  request: APIRequestContext,
  account: TestAccount,
  kind: Kind,
  id: number,
) {
  const response = await purge(request, account, kind, id);
  expect(response.status(), `DELETE ${purgeUrl(kind, id)}`).toBe(204);
  expect(await response.text(), 'aucun corps').toBe('');
}

/** Marqueur attendu pour une route T5 : `board` si et seulement si T5 est sur board-service. */
export function expectedMarker(): 'board' | undefined {
  return t5Backend() === 'board' ? 'board' : undefined;
}

/** Statut, type de contenu et corps JSON d'une réponse d'erreur, comparables entre deux appels. */
export async function shape(response: APIResponse) {
  return {
    body: (await response.json()) as unknown,
    contentType: response.headers()['content-type'],
    status: response.status(),
  };
}

/** Tableau neuf sans contenu par défaut, avec les listes demandées (titres synthétiques). */
export async function t5Board(
  request: APIRequestContext,
  owner: TestAccount,
  listTitles: string[],
): Promise<{ board: BoardShell; lists: ListDto[] }> {
  const board = await apiCreateBoard(request, owner, {
    title: secret('tableau'),
    withDefaults: false,
  });
  const lists: ListDto[] = [];
  for (const title of listTitles) lists.push(await createList(request, owner, board.id, title));
  return { board, lists };
}

/** Carte créée (avec un fichier si demandé), puis mise à la corbeille par son auteur. */
export async function trashedCard(
  request: APIRequestContext,
  owner: TestAccount,
  listId: number,
  title: string,
  file?: string,
): Promise<CardDto> {
  const card = await createCard(request, owner, listId, title);
  if (file) await attach(request, owner, card.id, textFile(file));
  await api(request, owner, 'DELETE', `/api/cards/${card.id}`, 204);
  return card;
}

/** Ouvre le tiroir du tableau sur l'onglet Corbeille et attend son contenu (route T2). */
export async function openBoardTrash(page: Page, boardId: number) {
  await page.getByRole('button', { name: 'Paramètres du tableau' }).click();
  const trash = waitApi(page, 'GET', `/api/boards/${boardId}/trash`);
  await settingsDrawer(page).getByRole('button', { exact: true, name: 'Corbeille' }).click();
  const response = await trash;
  expect(response.status()).toBe(200);
  expectT2Upstream(response);
}

/** Ligne d'une carte ou d'une liste dans l'onglet Corbeille du tiroir. */
export function trashRow(page: Page, title: string): Locator {
  return settingsDrawer(page).getByRole('listitem').filter({ hasText: title });
}

/** Boîte « Supprimer définitivement ? » (SweetAlert2). */
export function purgeDialog(page: Page): Locator {
  return confirmDialog(page, PURGE_TITLE);
}

export function confirmPurgeButton(page: Page): Locator {
  return purgeDialog(page).getByRole('button', { exact: true, name: 'Supprimer définitivement' });
}

/**
 * Clique sur le bouton de purge d'une ligne, vérifie la boîte de confirmation (texte du titre de
 * l'élément et « irréversible »), la confirme et rend la réponse du DELETE (amont T5 contrôlé).
 */
export async function confirmPurge(
  page: Page,
  button: Locator,
  kind: Kind,
  id: number,
  mention: string,
): Promise<Response> {
  await button.click();
  const dialog = purgeDialog(page);
  await expect(dialog).toBeVisible();
  await expect(dialog).toContainText(IRREVERSIBLE);
  await expect(dialog).toContainText(mention);
  const deleted = waitApi(page, 'DELETE', purgeUrl(kind, id));
  await confirmPurgeButton(page).click();
  const response = await deleted;
  expectT5Upstream(response);
  return response;
}
