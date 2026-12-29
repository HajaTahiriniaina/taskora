import { APIRequestContext, expect, Locator, Page } from '@playwright/test';

import { TestAccount } from '../support/accounts';
import { base64Of } from '../support/attach';
import { createBoardAccount, expectToast, waitApi } from '../support/boards';
import { filePayload } from '../support/cards';
import { call } from '../support/notif-attach';
import { hasStoredToken, storeSession } from '../support/session';
import {
  expectServedBy,
  REFUSED_TRELLO_KEY,
  test,
  TRELLO_TOKEN,
  TrelloExport,
  trelloExport,
} from '../support/tranches';

// Import d'un export Trello (docs/specs/trello-import.md, SC-IMPORT-001, 003, 007). Export
// synthétique construit ici ; Trello est la doublure côté serveur.

const INVALID_JSON = 'JSON invalide.';
const NOT_AN_EXPORT = "Ce fichier n'est pas un export JSON de tableau Trello.";
const REJECTED =
  'Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.';

/** Ouvre la fenêtre d'import depuis l'accueil. */
async function openImport(page: Page, account: TestAccount): Promise<Locator> {
  await storeSession(page, account);
  await page.goto('/boards');
  await page.getByRole('button', { name: 'Importer depuis Trello' }).click();
  const dialog = page.getByRole('dialog', { name: 'Importer un tableau Trello' });
  await expect(dialog).toBeVisible();
  return dialog;
}

async function chooseFile(dialog: Locator, name: string, content: string): Promise<void> {
  await dialog
    .locator('input[type=file]')
    .setInputFiles(filePayload({ base64: base64Of(content), mimeType: 'application/json', name }));
  await expect(dialog.getByRole('button', { name: name })).toBeVisible();
}

function copyFilesBox(dialog: Locator): Locator {
  return dialog.getByRole('checkbox', { name: /Copier les pièces jointes dans Taskora/ });
}

async function boardCount(request: APIRequestContext, account: TestAccount): Promise<number> {
  return (await call<unknown[]>(request, account, 'GET', '/api/boards', 200)).length;
}

function sample(): TrelloExport {
  return trelloExport('Import 001', [
    { list: 0, title: 'Première carte' },
    { list: 0, title: 'Deuxième carte' },
    { list: 1, title: 'Troisième carte' },
  ]);
}

test(
  'SC-IMPORT-001 — importer un export Trello ouvre le tableau avec ses listes et ses cartes',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-IMPORT-001', 'Alice');
    const data = sample();
    const dialog = await openImport(page, alice);
    await copyFilesBox(dialog).uncheck();
    await chooseFile(dialog, 'export-001.json', data.json);

    const imported = waitApi(page, 'POST', '/api/import/trello');
    await dialog.getByRole('button', { exact: true, name: 'Importer' }).click();
    const response = await imported;
    expect(response.status(), 'POST /api/import/trello').toBe(201);
    expectServedBy(response, 'import');
    const { boardId } = (await response.json()) as { boardId: number };

    await expect(page).toHaveURL(new RegExp(`/boards/${boardId}$`));
    await expectToast(
      page,
      'Import terminé : 2 listes, 3 cartes (numéros conservés), 0 commentaires.',
    );
    await expect(page.getByRole('heading', { level: 1, name: data.title })).toBeVisible();
    const lists = page.locator('section.list');
    await expect(lists.getByRole('heading', { level: 2 })).toHaveText(data.lists);
    const cards = (index: number) => lists.nth(index).locator('tk-card-item h3');
    await expect(cards(0)).toHaveCount(2);
    await expect(cards(1)).toHaveCount(1);
    await expect(cards(0)).toContainText(['Première carte', 'Deuxième carte']);
    await expect(cards(1)).toContainText(['Troisième carte']);
  },
);

test(
  'SC-IMPORT-003 — JSON invalide puis JSON sans lists : refus avec le message exact, aucun tableau',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-IMPORT-003', 'Alice');
    const dialog = await openImport(page, alice);
    await copyFilesBox(dialog).uncheck();
    // Alerte de l'import, distincte de celle de tk-trello-access.
    const importError = dialog.getByTestId('import-error');

    for (const [name, content, message] of [
      ['illisible.json', 'ceci n’est pas du JSON', INVALID_JSON],
      ['sans-listes.json', JSON.stringify({ cards: [], name: 'Sans listes' }), NOT_AN_EXPORT],
    ]) {
      await chooseFile(dialog, name, content);
      await expect(importError, 'alerte effacée au choix d’un autre fichier').toHaveCount(0);
      const refused = waitApi(page, 'POST', '/api/import/trello');
      await dialog.getByRole('button', { exact: true, name: 'Importer' }).click();
      const response = await refused;
      expect(response.status(), name).toBe(400);
      expectServedBy(response, 'import');
      expect(((await response.json()) as { error: string }).error).toBe(message);
      await expectToast(page, message);
      await expect(dialog).toBeVisible();
      await expect(importError).toHaveRole('alert');
      await expect(importError).toHaveText(message);
      await expect(dialog.getByRole('button', { exact: true, name: 'Importer' })).toBeEnabled();
      await expect(page).toHaveURL(/\/boards$/);
    }
    await chooseFile(dialog, 'corrige.json', sample().json);
    await expect(importError).toHaveCount(0);
    expect(await boardCount(request, alice)).toBe(0);
  },
);

test(
  'SC-IMPORT-007 — identifiants refusés par Trello : 422, message affiché, toujours connecté, aucun tableau',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-IMPORT-007', 'Alice');
    const dialog = await openImport(page, alice);
    await expect(copyFilesBox(dialog)).toBeChecked();
    await chooseFile(dialog, 'export-007.json', sample().json);
    await dialog.getByPlaceholder('Clé d’API (32 caractères)').fill(REFUSED_TRELLO_KEY);
    await dialog.getByPlaceholder('Jeton (ATTA…)').fill(TRELLO_TOKEN);

    let imports = 0;
    page.on('request', (r) => {
      if (new URL(r.url()).pathname === '/api/import/trello') imports += 1;
    });
    const checked = waitApi(page, 'POST', '/api/import/trello/check');
    await dialog.getByRole('button', { exact: true, name: 'Importer' }).click();
    const response = await checked;
    expect(response.status(), 'POST /api/import/trello/check').toBe(422);
    expectServedBy(response, 'import');
    expect(((await response.json()) as { error: string }).error).toBe(REJECTED);

    await expect(dialog.getByRole('alert')).toHaveText(REJECTED);
    await expect(dialog.getByRole('button', { exact: true, name: 'Importer' })).toBeEnabled();
    await expect(page).toHaveURL(/\/boards$/);
    expect(await hasStoredToken(page)).toBe(true);
    expect(await boardCount(request, alice)).toBe(0);
    expect(imports, 'aucun import envoyé').toBe(0);
  },
);
