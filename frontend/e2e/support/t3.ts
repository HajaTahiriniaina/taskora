import { APIRequestContext, expect, Locator, Page, Response } from '@playwright/test';

import { TestAccount } from './accounts';
import { settingsDrawer, waitApi } from './boards';
import { api, CardDetailDto, cardModal, cardTile, expectT3Upstream } from './cards';

// e2e @board (phase 3, tranche T3) : étiquettes, champs personnalisés, checklists
// (docs/specs/cards.md SC-CARD-011 à 022, phase-3-board-workorder-t3.md §7). Données synthétiques
// créées par l'API dans chaque test ; chaque réponse T3 est contrôlée par expectT3Upstream.

export interface LabelDto {
  color: string;
  id: number;
  name: string;
}

export interface OptionDto {
  color: string;
  id: string;
  label: string;
}

export type FieldType = 'checkbox' | 'date' | 'number' | 'select' | 'text' | 'url';

export interface FieldDto {
  id: number;
  name: string;
  options: OptionDto[];
  position: number;
  showOnCard: boolean;
  type: FieldType;
}

export interface ChecklistItemDto {
  content: string;
  done: boolean;
  id: number;
  position: number;
}

export function createLabel(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  data: Record<string, unknown>,
): Promise<LabelDto> {
  return api(request, account, 'POST', `/api/boards/${boardId}/labels`, 201, data);
}

export function createField(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  data: Record<string, unknown>,
): Promise<FieldDto> {
  return api(request, account, 'POST', `/api/boards/${boardId}/custom-fields`, 201, data);
}

export function setValue(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  fieldId: number,
  value: unknown,
): Promise<CardDetailDto> {
  return api(request, account, 'PUT', `/api/cards/${cardId}/custom-fields/${fieldId}`, 200, {
    value,
  });
}

export function addItem(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  content: string,
): Promise<ChecklistItemDto> {
  return api(request, account, 'POST', `/api/cards/${cardId}/checklist`, 201, { content });
}

export function patchItem(
  request: APIRequestContext,
  account: TestAccount,
  itemId: number,
  data: Record<string, unknown>,
): Promise<ChecklistItemDto> {
  return api(request, account, 'PATCH', `/api/checklist/${itemId}`, 200, data);
}

/**
 * Action de l'interface qui déclenche une requête T3 : attend sa réponse, vérifie le statut et
 * l'amont (marqueur si et seulement si T3 est sur board).
 */
export async function t3Action(
  page: Page,
  method: string,
  path: RegExp | string,
  status: number,
  action: () => Promise<unknown>,
): Promise<Response> {
  const pending = waitApi(page, method, path);
  await action();
  const response = await pending;
  expect(response.status(), `${method} ${new URL(response.url()).pathname}`).toBe(status);
  expectT3Upstream(response);
  return response;
}

/** Ouvre le tiroir des paramètres sur un onglet (« Champs », « Étiquettes »…). */
export async function openSettingsTab(page: Page, tab: string): Promise<Locator> {
  await page.getByRole('button', { name: 'Paramètres du tableau' }).click();
  const drawer = settingsDrawer(page);
  await drawer.getByRole('button', { exact: true, name: tab }).click();
  return drawer;
}

/** Ligne d'une étiquette dans l'onglet Étiquettes (hors mode édition). */
export function labelRow(drawer: Locator, name: string): Locator {
  return drawer
    .getByRole('listitem')
    .filter({ has: drawer.page().getByText(name, { exact: true }) });
}

/** Bloc d'un champ existant dans l'onglet Champs, repéré par le libellé de son type. */
export function fieldBlock(drawer: Locator, typeLabel: string): Locator {
  return drawer.locator('.fitem').filter({ hasText: typeLabel });
}

/** Pastilles d'options affichées (création ou champ existant). */
export function optionChips(scope: Locator): Locator {
  return scope.locator('.opts .opt:not(.add)');
}

/**
 * Saisie d'une valeur dans la fiche. Le libellé de la case à cocher varie (Oui / Non) : l'élément
 * est repéré par son identifiant, dérivé de l'id du champ (`cf-<id>`, card-modal.component.html).
 */
export function fieldInput(page: Page, fieldId: number): Locator {
  return cardModal(page).locator(`#cf-${fieldId}`);
}

/** Case d'un élément de checklist de la fiche (libellé accessible = contenu). */
export function checklistBox(page: Page, content: string): Locator {
  return cardModal(page).getByRole('checkbox', { exact: true, name: content });
}

export function checklistRows(page: Page): Locator {
  return cardModal(page).locator('.items .item');
}

/** Pourcentage affiché au-dessus de la barre de progression de la checklist. */
export function checklistProgress(page: Page): Locator {
  return cardModal(page)
    .locator('.progress')
    .getByText(/^\d+%$/);
}

/** Compteur « n/m » de la checklist sur l'aperçu d'une carte. */
export function tileChecklist(page: Page, title: string): Locator {
  return cardTile(page, title)
    .locator('.meta .m')
    .filter({ hasText: /^\s*\d+\/\d+\s*$/ });
}

/** Puces des champs affichés sur l'aperçu (showOnCard). */
export function tileChips(page: Page, title: string): Locator {
  return cardTile(page, title).locator('.cf .cf-chip');
}

export function tileLabels(page: Page, title: string): Locator {
  return cardTile(page, title).locator('.labels .label');
}

/** Phrases de l'historique de la fiche (sans l'horodatage relatif). */
export function historyLines(page: Page): Locator {
  return cardModal(page).locator('.feed .act .act-main p');
}

/** Corps JSON envoyé par la page pour une requête observée. */
export function sentBody(response: Response): unknown {
  return response.request().postDataJSON();
}

/** Longueur en points de code (comme mb_strlen) : un emoji compte 1. */
export function codePoints(text: string): number {
  return Array.from(text).length;
}
