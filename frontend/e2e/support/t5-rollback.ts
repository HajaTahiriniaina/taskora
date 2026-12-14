import { APIRequestContext, expect, Page } from '@playwright/test';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

import { apiLogin, PublicUser, TestAccount } from './accounts';
import { apiBoards, createBoardAccount, waitApi } from './boards';
import {
  api,
  attach,
  BoardConfig,
  boardTrash,
  call,
  createCard,
  createList,
  expectError,
  expectNoMarker,
  openBoard,
  textFile,
} from './cards';
import { storeSession } from './session';
import {
  BOARD_IN_TRASH,
  BOARD_NOT_IN_TRASH,
  confirmPurge,
  NOT_IN_TRASH,
  openBoardTrash,
  purge,
  secret,
  secretFile,
  shape,
  trashRow,
  UNKNOWN_ID,
} from './t5';

// SC-BOARD-023, volet T5 : suppression définitive croisée entre les deux backends (ordre de travail
// T5 §7, frontend.md §12.1 : le volet est joué C1 → C5, C5 → C4 et C2 → C0 au lieu de « C2 → C5 »).
// Trois jeux de données traversent les configurations, dans l'ordre C1 → C5 → C4 → C3 → C2 → C0, sur
// la même pile :
// - « s » mis à la corbeille en C1 (liste et carte par Symfony, T2 ; tableau par T1, déjà sur
//   board-service en C1), relu, puis purgé à l'écran par board-service en C5 ;
// - « b » mis à la corbeille en C5 par board-service, relu, puis purgé à l'écran par Symfony en C4
//   (retour de T5 seule) ;
// - « c » mis à la corbeille en C2 par board-service (T2 ; T5 sur Symfony), relu, puis purgé à
//   l'écran par Symfony en C0.
// Chaque jeu comprend un tableau mis à la corbeille avec une carte à pièce jointe, et, dans un
// second tableau resté ouvert, une liste mise à la corbeille (avec sa carte), une carte mise à la
// corbeille seule (avec pièce jointe) et une carte ouverte témoin. Après sa purge, un jeu reste
// introuvable sur toutes ses routes et absent des corbeilles à chaque passe suivante. L'état ne
// contient aucun jeton (comptes @exemple.test et mots de passe aléatoires, identifiants et titres
// synthétiques « t5-secret- »), mode 0600, jamais sous reports/. La libération des fichiers n'est
// pas observable depuis Playwright (frontend.md §12.8 point 3).

const STATE_FILE = 'sc-board-023-t5.json';
const ORDER = 'C1 → C5 → C4 → C3 → C2 → C0';

export type T5DatasetKey = 'b' | 'c' | 's';

export interface T5Dataset {
  /** Carte à pièce jointe du tableau mis à la corbeille. */
  boardCardId: number;
  boardId: number;
  boardTitle: string;
  /** Carte mise à la corbeille seule, dans le tableau d'accueil. */
  cardId: number;
  cardTitle: string;
  email: string;
  /** Tableau resté ouvert, qui héberge la liste et les cartes. */
  hostId: number;
  hostTitle: string;
  /** Carte de la liste mise à la corbeille (elle-même jamais supprimée). */
  listCardId: number;
  listId: number;
  listTitle: string;
  /** Mot de passe aléatoire du compte de test, nécessaire à la reconnexion. */
  password: string;
  /** Carte ouverte du tableau d'accueil, témoin : jamais touchée. */
  witnessId: number;
  writtenIn: BoardConfig;
}

export interface T5State {
  b?: T5Dataset;
  c?: T5Dataset;
  /** Configurations jouées depuis le début du cycle (C1), dans l'ordre. */
  passes: BoardConfig[];
  s?: T5Dataset;
}

function statePath(): string {
  const directory = process.env['E2E_BOARD_STATE_DIR'];
  if (!directory) {
    throw new Error(
      `E2E_BOARD_STATE_DIR (dossier conservé de C1 à C0, ordre ${ORDER}) est obligatoire pour ` +
        'SC-BOARD-023 (T5).',
    );
  }
  const absolute = resolve(directory);
  if (/\/reports(\/|$)/.test(absolute)) {
    throw new Error('E2E_BOARD_STATE_DIR doit être hors de reports/ (artefacts publiés).');
  }
  return join(absolute, STATE_FILE);
}

export function readT5State(): T5State {
  const path = statePath();
  if (!existsSync(path)) return { passes: [] };
  return JSON.parse(readFileSync(path, 'utf8')) as T5State;
}

export function writeT5State(state: T5State) {
  const path = statePath();
  const text = JSON.stringify(state, null, 2);
  // Contrôle de fuite (même motif que la CI) : jamais de jeton dans l'état.
  expect(/eyJ[\w-]+\.eyJ[\w-]+/.test(text), 'aucun jeton dans l’état de SC-BOARD-023 (T5)').toBe(
    false,
  );
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, text, { mode: 0o600 });
  chmodSync(path, 0o600);
}

/** Jeu exigé pour cette configuration ; échec explicite s'il manque. */
export function requireT5Dataset(
  state: T5State,
  key: T5DatasetKey,
  current: BoardConfig,
): T5Dataset {
  const dataset = state[key];
  if (!dataset) {
    const writer = { b: 'C5', c: 'C2', s: 'C1' }[key];
    throw new Error(
      `SC-BOARD-023 (T5) [${current}] : jeu « ${key} » écrit en ${writer} absent de ` +
        `E2E_BOARD_STATE_DIR/${STATE_FILE}. Jouer ${ORDER} dans la même pile, sans sauter de ` +
        'configuration.',
    );
  }
  return dataset;
}

/** Les configurations exigées ont été jouées, dans cet ordre, depuis l'ouverture du cycle. */
export function requireT5Passes(state: T5State, expected: BoardConfig[], current: BoardConfig) {
  let index = 0;
  for (const pass of state.passes) if (pass === expected[index]) index++;
  if (index < expected.length) {
    throw new Error(
      `SC-BOARD-023 (T5) [${current}] : à jouer avant ${current}, dans cet ordre : ` +
        `${expected.join(' → ')} (passes enregistrées : ${state.passes.join(' → ') || 'aucune'}).`,
    );
  }
}

/** Reconnexion d'un compte d'une configuration précédente (route d'authentification, Symfony). */
export async function reloginT5(
  request: APIRequestContext,
  dataset: Pick<T5Dataset, 'email' | 'password'>,
  current: BoardConfig,
): Promise<TestAccount> {
  const login = await apiLogin(request, dataset.email, dataset.password);
  expectNoMarker(login);
  expect(login.status(), `SC-BOARD-023 (T5) [${current}] : reconnexion du compte du jeu`).toBe(200);
  const body = (await login.json()) as { token: string; user: PublicUser };
  return {
    email: dataset.email,
    name: body.user.name,
    password: dataset.password,
    token: body.token,
    user: body.user,
  };
}

/**
 * Écrit un jeu et le met à la corbeille avec l'amont de la configuration courante (`config`) :
 * carte, liste et tableau par l'API, routes T2 et T1 de cette configuration.
 */
export async function writeT5Dataset(
  request: APIRequestContext,
  config: BoardConfig,
): Promise<T5Dataset> {
  const alice = await createBoardAccount(request, `SC-BOARD-023-T5-${config}`, 'Alice');
  const create = async (title: string) => {
    const board = await api<{ id: number }>(request, alice, 'POST', '/api/boards', 201, {
      title,
      withDefaults: false,
    });
    return board.id;
  };

  const boardTitle = secret(`tableau-${config}`);
  const boardId = await create(boardTitle);
  const boardList = await createList(request, alice, boardId, secret(`liste-tableau-${config}`));
  const boardCard = await createCard(
    request,
    alice,
    boardList.id,
    secret(`carte-tableau-${config}`),
  );
  await attach(request, alice, boardCard.id, textFile(secretFile(`pj-tableau-${config}`)));

  const hostTitle = secret(`hote-${config}`);
  const hostId = await create(hostTitle);
  const open = await createList(request, alice, hostId, secret(`ouverte-${config}`));
  const listTitle = secret(`liste-${config}`);
  const list = await createList(request, alice, hostId, listTitle);
  const witness = await createCard(request, alice, open.id, secret(`temoin-${config}`));
  const cardTitle = secret(`carte-${config}`);
  const card = await createCard(request, alice, open.id, cardTitle);
  await attach(request, alice, card.id, textFile(secretFile(`pj-carte-${config}`)));
  const listCard = await createCard(request, alice, list.id, secret(`carte-liste-${config}`));
  await attach(request, alice, listCard.id, textFile(secretFile(`pj-liste-${config}`)));

  await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);
  await api(request, alice, 'DELETE', `/api/lists/${list.id}`, 204);
  await api(request, alice, 'DELETE', `/api/boards/${boardId}`, 204);

  return {
    boardCardId: boardCard.id,
    boardId,
    boardTitle,
    cardId: card.id,
    cardTitle,
    email: alice.email,
    hostId,
    hostTitle,
    listCardId: listCard.id,
    listId: list.id,
    listTitle,
    password: alice.password,
    witnessId: witness.id,
    writtenIn: config,
  };
}

/** Les trois éléments du jeu sont dans les corbeilles et introuvables partout ailleurs. */
export async function expectInTrash(
  request: APIRequestContext,
  account: TestAccount,
  dataset: T5Dataset,
  current: BoardConfig,
) {
  const label = `jeu écrit en ${dataset.writtenIn}, relu en ${current}`;
  const trash = await boardTrash(request, account, dataset.hostId);
  expect(
    trash.cards.map((c) => c.id),
    `${label} : carte dans la corbeille`,
  ).toEqual([dataset.cardId]);
  expect(
    trash.lists.map((l) => l.id),
    `${label} : liste dans la corbeille`,
  ).toEqual([dataset.listId]);
  const boards = await call(request, account, 'GET', '/api/trash/boards');
  expect(
    ((await boards.json()) as { id: number }[]).map((b) => b.id),
    `${label} : tableau dans la corbeille`,
  ).toEqual([dataset.boardId]);
  await expectError(
    await call(request, account, 'GET', `/api/cards/${dataset.cardId}`),
    404,
    'Cet élément est dans la corbeille.',
  );
  await expectError(
    await call(request, account, 'GET', `/api/cards/${dataset.listCardId}`),
    404,
    'Cet élément est dans la corbeille.',
  );
  await expectError(
    await call(request, account, 'GET', `/api/boards/${dataset.boardId}`),
    404,
    BOARD_IN_TRASH,
  );
  expect(
    (await call(request, account, 'GET', `/api/cards/${dataset.boardCardId}`)).status(),
    `${label} : carte d'un tableau dans la corbeille`,
  ).toBe(404);
  expect(
    (await call(request, account, 'GET', `/api/cards/${dataset.witnessId}`)).status(),
    `${label} : carte témoin ouverte`,
  ).toBe(200);
}

/** Les trois éléments du jeu ont disparu : introuvables partout, absents des corbeilles. */
export async function expectPurged(
  request: APIRequestContext,
  account: TestAccount,
  dataset: T5Dataset,
  current: BoardConfig,
) {
  const label = `jeu écrit en ${dataset.writtenIn}, relu en ${current}`;
  const missingCard = await shape(await call(request, account, 'GET', `/api/cards/${UNKNOWN_ID}`));
  const missingList = await shape(
    await call(request, account, 'GET', `/api/lists/${UNKNOWN_ID}/cards`),
  );
  const missingBoard = await shape(
    await call(request, account, 'GET', `/api/boards/${UNKNOWN_ID}`),
  );
  expect(missingCard.status).toBe(404);
  for (const id of [dataset.cardId, dataset.listCardId, dataset.boardCardId]) {
    expect(
      await shape(await call(request, account, 'GET', `/api/cards/${id}`)),
      `${label} : carte ${id}`,
    ).toEqual(missingCard);
  }
  expect(
    await shape(await call(request, account, 'GET', `/api/lists/${dataset.listId}/cards`)),
    `${label} : liste`,
  ).toEqual(missingList);
  expect(
    await shape(await call(request, account, 'GET', `/api/boards/${dataset.boardId}`)),
    `${label} : tableau`,
  ).toEqual(missingBoard);

  const trash = await boardTrash(request, account, dataset.hostId);
  expect(trash, `${label} : corbeille du tableau d'accueil`).toMatchObject({
    cards: [],
    lists: [],
  });
  const boards = await call(request, account, 'GET', '/api/trash/boards');
  expect(await boards.json(), `${label} : corbeille des tableaux`).toEqual([]);
  expect((await apiBoards(request, account)).map((b) => b.id)).not.toContain(dataset.boardId);

  await expectError(await purge(request, account, 'cards', dataset.cardId), 404, NOT_IN_TRASH);
  await expectError(await purge(request, account, 'lists', dataset.listId), 404, NOT_IN_TRASH);
  await expectError(
    await purge(request, account, 'boards', dataset.boardId),
    404,
    BOARD_NOT_IN_TRASH,
  );
  await expectError(
    await call(request, account, 'POST', `/api/trash/cards/${dataset.cardId}/restore`),
    404,
    NOT_IN_TRASH,
  );
  await expectError(
    await call(request, account, 'POST', `/api/trash/lists/${dataset.listId}/restore`),
    404,
    NOT_IN_TRASH,
  );
  await expectError(
    await call(request, account, 'POST', `/api/trash/boards/${dataset.boardId}/restore`),
    404,
    BOARD_NOT_IN_TRASH,
  );
  // Le tableau d'accueil et sa carte témoin sont intacts.
  expect(
    (await call(request, account, 'GET', `/api/cards/${dataset.witnessId}`)).status(),
    `${label} : carte témoin ouverte`,
  ).toBe(200);
  expect((await apiBoards(request, account)).map((b) => b.id)).toContain(dataset.hostId);
}

/**
 * Purge le jeu à l'écran, par le propriétaire : carte et liste depuis l'onglet Corbeille du tableau
 * d'accueil, tableau depuis la corbeille de l'accueil. Chaque DELETE est vérifié (204, amont T5).
 */
export async function purgeOnScreen(page: Page, account: TestAccount, dataset: T5Dataset) {
  await openBoard(page, account, dataset.hostId);
  await openBoardTrash(page, dataset.hostId);
  const cardRow = trashRow(page, dataset.cardTitle);
  const card = await confirmPurge(
    page,
    cardRow.getByRole('button', { name: 'Supprimer définitivement la carte' }),
    'cards',
    dataset.cardId,
    dataset.cardTitle,
  );
  expect(card.status(), 'carte purgée').toBe(204);
  await expect(cardRow).toHaveCount(0);

  const listRow = trashRow(page, dataset.listTitle);
  const list = await confirmPurge(
    page,
    listRow.getByRole('button', { name: 'Supprimer définitivement la liste' }),
    'lists',
    dataset.listId,
    dataset.listTitle,
  );
  expect(list.status(), 'liste purgée').toBe(204);
  await expect(listRow).toHaveCount(0);

  await storeSession(page, account);
  await page.goto('/boards');
  const trashed = waitApi(page, 'GET', '/api/trash/boards');
  await page.getByRole('button', { name: 'Corbeille' }).click();
  expect((await trashed).status()).toBe(200);
  const dialog = page.getByRole('dialog', { name: 'Corbeille' });
  const row = dialog.locator('.trash-row').filter({ hasText: dataset.boardTitle });
  const board = await confirmPurge(
    page,
    row.getByRole('button', { exact: true, name: 'Supprimer définitivement' }),
    'boards',
    dataset.boardId,
    dataset.boardTitle,
  );
  expect(board.status(), 'tableau purgé').toBe(204);
  await expect(row).toHaveCount(0);
}
