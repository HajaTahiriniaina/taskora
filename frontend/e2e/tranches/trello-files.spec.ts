import { APIRequestContext, expect, Locator, Page } from '@playwright/test';

import { TestAccount } from '../support/accounts';
import { base64Of } from '../support/attach';
import { createBoardAccount, expectToast, waitApi } from '../support/boards';
import { cardModal, filePayload } from '../support/cards';
import { raw } from '../support/notif-attach';
import { storeSession } from '../support/session';
import {
  expectServedBy,
  test,
  TRELLO_ACCOUNT,
  TRELLO_FILE_BODY,
  TRELLO_KEY,
  TRELLO_TOKEN,
  TrelloCardSpec,
  TrelloExport,
  trelloExport,
} from '../support/tranches';

// Copie des fichiers d'un tableau importé (docs/specs/trello-import.md, SC-IMPORT-009, 010, 014).
// Trello est la doublure côté serveur.

const MISSING = 'Introuvable sur Trello (supprimé ?)';

/** Importe par l'UI sans copier les fichiers ; le tableau ouvert affiche la bannière de copie. */
async function importBoard(
  page: Page,
  request: APIRequestContext,
  scenario: string,
  cards: TrelloCardSpec[],
): Promise<{ account: TestAccount; boardId: number; data: TrelloExport }> {
  const account = await createBoardAccount(request, scenario, 'Alice');
  const data = trelloExport(scenario, cards);
  await storeSession(page, account);
  await page.goto('/boards');
  await page.getByRole('button', { name: 'Importer depuis Trello' }).click();
  const dialog = page.getByRole('dialog', { name: 'Importer un tableau Trello' });
  await dialog.getByRole('checkbox', { name: /Copier les pièces jointes/ }).uncheck();
  await dialog.locator('input[type=file]').setInputFiles(
    filePayload({
      base64: base64Of(data.json),
      mimeType: 'application/json',
      name: 'export.json',
    }),
  );
  const imported = waitApi(page, 'POST', '/api/import/trello');
  const state = waitApi(page, 'GET', /^\/api\/boards\/\d+\/trello-files$/);
  await dialog.getByRole('button', { exact: true, name: 'Importer' }).click();
  const response = await imported;
  expect(response.status(), 'POST /api/import/trello').toBe(201);
  expectServedBy(response, 'import');
  const { boardId } = (await response.json()) as { boardId: number };
  const loaded = await state;
  expect(loaded.status(), 'GET trello-files').toBe(200);
  expectServedBy(loaded, 'import');
  await expect(page).toHaveURL(new RegExp(`/boards/${boardId}$`));
  return { account, boardId, data };
}

function banner(page: Page): Locator {
  return page.locator('.trello-banner');
}

/** « Copier maintenant », accès Trello, « Lancer la copie » ; rend la première tranche. */
async function startCopy(page: Page, boardId: number) {
  await banner(page).getByRole('button', { name: 'Copier maintenant' }).click();
  const access = page.getByRole('dialog', { name: 'Accès à Trello' });
  await access.getByPlaceholder('Clé d’API (32 caractères)').fill(TRELLO_KEY);
  await access.getByPlaceholder('Jeton (ATTA…)').fill(TRELLO_TOKEN);
  const checked = waitApi(page, 'POST', '/api/import/trello/check');
  const transfer = waitApi(page, 'POST', `/api/boards/${boardId}/trello-files/transfer`);
  await access.getByRole('button', { name: 'Lancer la copie' }).click();
  const check = await checked;
  expect(check.status(), 'POST /api/import/trello/check').toBe(200);
  expectServedBy(check, 'import');
  expect(((await check.json()) as { fullName: string }).fullName).toBe(TRELLO_ACCOUNT);
  const first = await transfer;
  expect(first.status(), 'POST trello-files/transfer').toBe(200);
  expectServedBy(first, 'import');
  await expect(access).toHaveCount(0);
}

async function filesState(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
): Promise<{ done: number; failed: number; pending: number }> {
  const response = await raw(request, account, 'GET', `/api/boards/${boardId}/trello-files`);
  expect(response.status(), 'GET trello-files').toBe(200);
  expectServedBy(response, 'import');
  const { done, failed, pending } = (await response.json()) as {
    done: number;
    failed: number;
    pending: number;
  };
  return { done, failed, pending };
}

async function openCard(page: Page, title: string): Promise<Locator> {
  await page.locator('tk-card-item').filter({ hasText: title }).getByRole('heading').click();
  const modal = cardModal(page);
  await expect(modal).toBeVisible();
  return modal;
}

async function closeCard(page: Page): Promise<void> {
  await page.keyboard.press('Escape');
  await expect(cardModal(page)).toHaveCount(0);
}

/** La fiche porte la pièce jointe, et son URL rend le contenu téléchargé sur Trello. */
async function expectCopied(
  page: Page,
  request: APIRequestContext,
  card: string,
  name: string,
): Promise<void> {
  const modal = await openCard(page, card);
  const link = modal.getByRole('link', { exact: true, name });
  await expect(link).toBeVisible();
  const url = await link.getAttribute('href');
  expect(url).toMatch(/^\/uploads\//);
  const served = await request.get(url!);
  expect(served.status(), `GET ${name}`).toBe(200);
  expect(await served.text()).toBe(TRELLO_FILE_BODY);
  await closeCard(page);
}

/** « Laisser sur Trello » puis confirmation : bannière disparue, file vide. */
async function abandon(
  page: Page,
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
): Promise<void> {
  await banner(page).getByRole('button', { name: 'Laisser sur Trello' }).click();
  const confirm = page.getByRole('dialog', { name: 'Laisser les fichiers sur Trello ?' });
  const removed = waitApi(page, 'DELETE', `/api/boards/${boardId}/trello-files`);
  await confirm.getByRole('button', { name: 'Laisser sur Trello' }).click();
  const response = await removed;
  expect(response.status(), 'DELETE trello-files').toBe(200);
  expectServedBy(response, 'import');
  await expect(banner(page)).toHaveCount(0);
  expect(await filesState(request, account, boardId)).toMatchObject({ failed: 0, pending: 0 });
}

/** La description de la fiche porte le lien vers le fichier resté sur Trello. */
async function expectLink(
  page: Page,
  data: TrelloExport,
  card: number,
  file: number,
): Promise<void> {
  const { files, title } = data.cards[card];
  const modal = await openCard(page, title);
  await expect(
    modal.locator('.desc').getByRole('link', { exact: true, name: files[file].name }),
  ).toHaveAttribute('href', files[file].url);
  await closeCard(page);
}

test(
  'SC-IMPORT-009 — « Copier maintenant » transfère les fichiers : pièces jointes sur les cartes, bannière disparue',
  { tag: '@tranches' },
  async ({ page, request }) => {
    test.slow(); // une seule place de téléchargement, partagée entre les tests parallèles
    const { account, boardId, data } = await importBoard(page, request, 'SC-IMPORT-009', [
      { files: ['notes-009.txt'], list: 0, title: 'Carte notes' },
      { files: ['releve-009.csv'], list: 1, title: 'Carte relevé' },
    ]);
    await expect(banner(page)).toContainText('2 pièce(s) jointe(s) Trello à copier');
    await startCopy(page, boardId);
    await expectToast(page, 'Toutes les pièces jointes Trello (2) sont copiées dans Taskora.');
    await expect(banner(page)).toHaveCount(0);
    expect(await filesState(request, account, boardId)).toEqual({
      done: 2,
      failed: 0,
      pending: 0,
    });
    for (const card of data.cards) {
      await expectCopied(page, request, card.title, card.files[0].name);
    }
    const persisted = await page.evaluate(
      (token) =>
        JSON.stringify([{ ...localStorage }, { ...sessionStorage }, document.cookie]).includes(
          token,
        ),
      TRELLO_TOKEN,
    );
    expect(persisted, 'jeton Trello persisté dans le navigateur').toBe(false);
  },
);

test(
  'SC-IMPORT-010 SC-IMPORT-014 — premier fichier introuvable signalé, le suivant copié ; réessayer puis laisser sur Trello',
  { tag: '@tranches' },
  async ({ page, request }) => {
    test.slow();
    const { account, boardId, data } = await importBoard(page, request, 'SC-IMPORT-010', [
      { files: ['absent-010.txt', 'present-010.txt'], list: 0, title: 'Carte mixte' },
    ]);
    // File par ordre de l'export : un transfert arrêté au premier échec ne copierait rien.
    const [absent, present] = data.cards[0].files;
    await startCopy(page, boardId);
    const partial = 'Pièces jointes Trello copiées : 1 sur 2. 1 n’ont pas pu l’être.';
    await expectToast(page, partial);
    const failure = banner(page).getByText('1 fichier(s) non copié(s)');
    await expect(failure).toHaveAttribute('title', `${absent.name} : ${MISSING}`);
    expect(await filesState(request, account, boardId)).toEqual({
      done: 1,
      failed: 1,
      pending: 0,
    });
    await expectCopied(page, request, 'Carte mixte', present.name);

    const retried = waitApi(page, 'POST', `/api/boards/${boardId}/trello-files/retry`);
    // La place de transfert est partagée : une passe qui la trouve prise n'a rien traité
    // (`errors` vide, `retryAfter`), et l'interface en relance une. On attend la passe utile.
    const again = page.waitForResponse(async (r) => {
      if (r.request().method() !== 'POST') return false;
      if (new URL(r.url()).pathname !== `/api/boards/${boardId}/trello-files/transfer`) {
        return false;
      }
      if (r.status() !== 200) return true;
      const { errors, retryAfter } = (await r.json()) as {
        errors: unknown[];
        retryAfter: null | number;
      };
      return errors.length > 0 || retryAfter === null;
    });
    await banner(page).getByRole('button', { name: 'Réessayer' }).click();
    const retry = await retried;
    expect(retry.status(), 'POST trello-files/retry').toBe(200);
    expectServedBy(retry, 'import');
    expect(((await retry.json()) as { pending: number }).pending).toBe(1);
    const transfer = await again;
    expect(transfer.status(), 'POST trello-files/transfer').toBe(200);
    expect(((await transfer.json()) as { errors: { error: string }[] }).errors).toMatchObject([
      { error: MISSING },
    ]);
    // État final : copie terminée, plus rien en attente, l'échec toujours signalé.
    await expect(banner(page).getByText(/Copie des pièces jointes Trello…/)).toHaveCount(0);
    await expect(banner(page)).not.toContainText('à copier');
    await expect(failure).toHaveAttribute('title', `${absent.name} : ${MISSING}`);
    await expect(banner(page).getByRole('button', { name: 'Réessayer' })).toBeVisible();
    expect(await filesState(request, account, boardId)).toEqual({
      done: 1,
      failed: 1,
      pending: 0,
    });

    await abandon(page, request, account, boardId);
    await expectLink(page, data, 0, 0);
  },
);

test(
  'SC-IMPORT-014 — « Laisser sur Trello » sans copier : liens dans les descriptions, file vide',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const { account, boardId, data } = await importBoard(page, request, 'SC-IMPORT-014', [
      { files: ['plan-014.pdf'], list: 0, title: 'Carte plan' },
      { files: ['devis-014.txt'], list: 1, title: 'Carte devis' },
    ]);
    await expect(banner(page)).toContainText('2 pièce(s) jointe(s) Trello à copier');
    await abandon(page, request, account, boardId);
    await expectLink(page, data, 0, 0);
    await expectLink(page, data, 1, 0);
  },
);
