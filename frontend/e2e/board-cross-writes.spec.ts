import { APIRequestContext, expect, Page } from '@playwright/test';

import { apiLogin, PublicUser, TestAccount } from './support/accounts';
import {
  boardTile,
  createBoardAccount,
  expectT1Upstream,
  expectToast,
  suffix,
  waitApi,
} from './support/boards';
import {
  ActivityPageDto,
  api,
  boardConfig,
  CardDetailDto,
  CardDto,
  cardHeadings,
  cardModal,
  cardTile,
  column,
  expectNoMarker,
  expectT2Upstream,
  filePayload,
  getCard,
  gotoBoard,
  gotoCard,
  openCardFromBoard,
  test,
  textFile,
} from './support/cards';
import {
  appendEntry,
  CrossWritesEntry,
  discardEntries,
  latestEntries,
  updateEntry,
} from './support/cross-writes';
import { storeSession } from './support/session';

// SC-BOARD-023 — écritures croisées sur les tables partagées, parcours « accueil → tableau →
// carte » (ordre de travail T2 §8). Un seul test par exécution ; son corps dépend de la
// configuration : C1, C5, C4, C3 puis C2 écrivent, C0 (retour arrière) relit et poursuit.

// Le titre est lu à la collecte, sans échouer : les autres suites tournent sans cette variable.
const label = process.env['E2E_BOARD_CONFIG'] ?? 'configuration non définie';

const LIST = 'À faire';

async function expectHome(page: Page, title: string, cards: number) {
  await expect(boardTile(page, title)).toContainText(`4 listes · ${cards} cartes`);
}

/** Recharge l'accueil et vérifie le compteur servi par T1. */
async function reloadHome(page: Page, boardId: number, title: string, cards: number) {
  const home = waitApi(page, 'GET', '/api/boards');
  await page.reload();
  const response = await home;
  expect(response.status()).toBe(200);
  expectT1Upstream(response);
  const boards = (await response.json()) as { cardCount: number; id: number }[];
  expect(boards.find((b) => b.id === boardId)?.cardCount).toBe(cards);
  await expectHome(page, title, cards);
}

/** Ajoute une carte par la colonne « À faire » ; la réponse vient de l'amont T2. */
async function addCard(page: Page, title: string) {
  const target = column(page, LIST);
  await target.getByRole('button', { name: 'Ajouter une carte' }).click();
  await target.getByRole('textbox').fill(title);
  const created = waitApi(page, 'POST', /^\/api\/lists\/\d+\/cards$/);
  await target.getByRole('textbox').press('Enter');
  const response = await created;
  expect(response.status()).toBe(201);
  expectT2Upstream(response);
  await target.getByRole('button', { name: 'Annuler' }).click();
  return (await response.json()) as CardDto;
}

/** C1, C5, C4, C3 et C2 : accueil → nouveau tableau → carte, puis (C4, C3, C2) pièce jointe par Symfony. */
async function write(
  page: Page,
  request: APIRequestContext,
  config: 'C1' | 'C2' | 'C3' | 'C4' | 'C5',
) {
  discardEntries(config);
  const alice = await createBoardAccount(request, `SC-BOARD-023-${config}`, 'Alice');
  const boardTitle = `E2E Croisé ${config} ${suffix()}`;

  await storeSession(page, alice);
  await page.goto('/boards');
  await page.getByRole('button', { name: 'Nouveau tableau' }).click();
  await page.getByLabel('Titre du tableau').fill(boardTitle);
  const created = waitApi(page, 'POST', '/api/boards');
  const shell = waitApi(page, 'GET', /^\/api\/boards\/\d+$/);
  await page.getByRole('button', { name: 'Créer le tableau' }).click();
  const boardResponse = await created;
  expect(boardResponse.status()).toBe(201);
  expectT1Upstream(boardResponse);
  const board = (await boardResponse.json()) as { id: number };
  const shellResponse = await shell;
  expect(new URL(shellResponse.url()).pathname).toBe(`/api/boards/${board.id}`);
  expect(shellResponse.status()).toBe(200);
  expectT1Upstream(shellResponse);
  await expectToast(page, 'Tableau créé 🎉');

  const cardTitle = `Carte ${config}`;
  const card = await addCard(page, cardTitle);
  expect(card.number, 'première carte du tableau neuf').toBe(1);
  await expect(cardHeadings(column(page, LIST))).toHaveText([`#1 ${cardTitle}`]);

  await page.getByRole('link', { name: 'Retour aux tableaux' }).click();
  await expect(page).toHaveURL(/\/boards$/);
  await expectHome(page, boardTitle, 1);
  await reloadHome(page, board.id, boardTitle, 1);

  let attachment: null | string = null;
  if (config !== 'C1') {
    attachment = 'devis.txt';
    await gotoBoard(page, board.id);
    await openCardFromBoard(page, card.id, cardTitle);
    const modal = cardModal(page);
    const uploaded = waitApi(page, 'POST', `/api/cards/${card.id}/attachments`);
    const refreshed = page.waitForResponse(
      async (r) =>
        new URL(r.url()).pathname === `/api/cards/${card.id}/activity` &&
        ((await r.json()) as ActivityPageDto).items.some((a) => a.type === 'attachment'),
    );
    const chooser = page.waitForEvent('filechooser');
    await modal.getByRole('button', { name: 'Pièce jointe' }).click();
    await (await chooser).setFiles(filePayload(textFile(attachment)));
    const upload = await uploaded;
    expect(upload.status()).toBe(201);
    expectNoMarker(upload); // pièces jointes : toujours Symfony
    const history = await refreshed;
    expectT2Upstream(history);
    await expect(modal.getByRole('link', { exact: true, name: attachment })).toBeVisible();
    await expect(modal).toContainText(`a joint ${attachment} à cette carte`);

    // La fiche relue par board-service voit aussitôt l'écriture de Symfony (SC-ACTIVITY-008).
    const detail = await gotoCard(page, board.id, card.id);
    expect(detail.attachmentCount).toBe(1);
    expect(detail.attachments.map((a) => a.name)).toEqual([attachment]);
    await expect(modal.getByRole('link', { exact: true, name: attachment })).toBeVisible();
    await expect(modal).toContainText(`a joint ${attachment} à cette carte`);
    const entries = await api<ActivityPageDto>(
      request,
      alice,
      'GET',
      `/api/cards/${card.id}/activity`,
      200,
    );
    expect(entries.items.map((a) => [a.type, a.data, a.actor.id])).toEqual([
      ['attachment', { name: attachment }, alice.user.id],
      ['created', { list: LIST }, alice.user.id],
    ]);
    await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
    await expect(cardTile(page, cardTitle).getByTitle('Pièces jointes')).toHaveText('1');
  }

  appendEntry({
    attachment,
    boardId: board.id,
    boardTitle,
    cardId: card.id,
    cardTitle,
    config,
    email: alice.email,
    lastNumber: card.number,
    listId: card.listId,
    password: alice.password,
  });
}

/** C0 : tout sur Symfony après le retour arrière ; relire, modifier, poursuivre la numérotation. */
async function reread(page: Page, request: APIRequestContext, entry: CrossWritesEntry) {
  const login = await apiLogin(request, entry.email, entry.password);
  expectNoMarker(login);
  expect(login.status(), `reconnexion du compte de ${entry.config}`).toBe(200);
  const body = (await login.json()) as { token: string; user: PublicUser };
  const alice: TestAccount = {
    email: entry.email,
    name: body.user.name,
    password: entry.password,
    token: body.token,
    user: body.user,
  };

  await storeSession(page, alice);
  const home = waitApi(page, 'GET', '/api/boards');
  await page.goto('/boards');
  expectT1Upstream(await home);
  await expectHome(page, entry.boardTitle, entry.lastNumber);
  await gotoBoard(page, entry.boardId);
  await expect(cardTile(column(page, LIST), entry.cardTitle)).toBeVisible();
  await expect(cardHeadings(column(page, LIST))).toHaveCount(entry.lastNumber);

  await openCardFromBoard(page, entry.cardId, entry.cardTitle);
  const modal = cardModal(page);
  if (entry.attachment) {
    await expect(modal.getByRole('link', { exact: true, name: entry.attachment })).toBeVisible();
  }
  const renamed = `Carte ${entry.config} relue ${suffix()}`;
  const title = modal.getByRole('textbox', { name: 'Titre de la carte' });
  await title.fill(renamed);
  const patched = waitApi(page, 'PATCH', `/api/cards/${entry.cardId}`);
  await title.press('Enter');
  const response = await patched;
  expect(response.status()).toBe(200);
  expectT2Upstream(response);
  expect((await response.json()) as CardDetailDto).toMatchObject({
    attachmentCount: entry.attachment ? 1 : 0,
    number: 1,
    title: renamed,
  });
  await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();

  const added = await addCard(page, `Suite ${entry.config} ${suffix()}`);
  expect(added.number, 'numéro suivant, sans collision').toBe(entry.lastNumber + 1);
  expect(added.position).toBe(entry.lastNumber);
  // État enregistré dès l'écriture faite : une relance reste cohérente avec la base.
  updateEntry({ ...entry, cardTitle: renamed, lastNumber: added.number });
  expect((await getCard(request, alice, entry.cardId)).title).toBe(renamed);
  const page1 = await api<{ items: CardDto[] }>(
    request,
    alice,
    'GET',
    `/api/lists/${entry.listId}/cards?limit=200`,
    200,
  );
  expect(page1.items.map((c) => c.number)).toEqual(
    Array.from({ length: added.number }, (_, i) => i + 1),
  );
  await page.getByRole('link', { name: 'Retour aux tableaux' }).click();
  await expect(page).toHaveURL(/\/boards$/);
  await expectHome(page, entry.boardTitle, added.number);
  await reloadHome(page, entry.boardId, entry.boardTitle, added.number);
}

test.describe('Écritures croisées entre les deux backends', () => {
  test(
    `SC-BOARD-023 — écritures croisées « accueil → tableau → carte » [${label}]`,
    { tag: '@board' },
    async ({ page, request }) => {
      const config = boardConfig();
      if (config === 'C0') {
        for (const entry of latestEntries(config)) await reread(page, request, entry);
      } else {
        await write(page, request, config);
      }
    },
  );
});
