import { APIRequestContext, expect, Page } from '@playwright/test';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

import { apiLogin, PublicUser, TestAccount } from './accounts';
import {
  activities,
  api,
  BoardConfig,
  cardModal,
  cardTile,
  expectNoMarker,
  getBoard,
  getCard,
  openBoard,
  openCardFromBoard,
} from './cards';
import {
  checklistProgress,
  checklistRows,
  FieldDto,
  fieldInput,
  historyLines,
  OptionDto,
  tileChecklist,
  tileChips,
  tileLabels,
} from './t3';

// SC-CARD-051 — retour arrière de T3, volet front (ordre de travail T3 §7, frontend.md §10.4 et
// §11.1). Deux jeux de données traversent les configurations, dans l'ordre C1 → C5 → C4 → C3 → C2 → C0 :
// - « a » écrit par Symfony en C1, relu sans modification en C4 (T3 et T4 sur board-service), relu
//   et modifié par board-service en C3, relu en C2 et C0 ;
// - « b » écrit par board-service en C3, relu puis modifié par Symfony en C2, relu en C0.
// Chaque jeu garde l'« empreinte » relevée juste après sa dernière écriture : rendu (tuiles, fiche,
// historique) et champs T3 des réponses (pas les corps complets, D-F-T3-3). Toute relecture doit
// la retrouver à l'identique. L'état ne contient aucun jeton (comptes @exemple.test et mots de
// passe aléatoires seulement), mode 0600, jamais sous reports/.

const STATE_FILE = 'sc-card-051.json';

export type DatasetKey = 'a' | 'b';

export interface Snapshot {
  api: {
    cards: {
      checklist: [string, boolean, number][];
      checklistDone: number;
      checklistTotal: number;
      customValues: [string, unknown][];
      /** Entrées checklist_* et field_* de l'historique, de la plus ancienne à la plus récente. */
      history: [string, unknown][];
      labels: [string, string][];
      title: string;
    }[];
    fields: {
      name: string;
      options: OptionDto[];
      position: number;
      showOnCard: boolean;
      type: string;
    }[];
    /** Titres renvoyés par chaque filtre (cf[...], q), triés. */
    filters: Record<string, string[]>;
    labels: [string, string][];
  };
  screen: {
    detail: {
      checklist: [string, boolean][];
      fields: [string, string][];
      history: string[];
      labels: string[];
      progress: null | string;
      title: string;
    };
    tiles: Record<string, { checklist: string[]; chips: string[]; labels: string[] }>;
  };
}

export interface Dataset {
  boardId: number;
  cards: { id: number; title: string }[];
  /** Carte dont la fiche est relue à l'écran (la plus riche du jeu). */
  detailCardId: number;
  email: string;
  /** Paramètres de chaque filtre relu (hors `lists`). */
  filters: Record<string, Record<string, string>>;
  ids: Record<string, number | string>;
  listId: number;
  /** Mot de passe aléatoire du compte de test, nécessaire à la reconnexion. */
  password: string;
  snapshot: Snapshot;
  updatedIn: BoardConfig;
  writtenIn: 'C1' | 'C3';
}

export interface RollbackState {
  a?: Dataset;
  b?: Dataset;
  /** Configurations jouées depuis le début du cycle (C1), dans l'ordre. */
  passes: BoardConfig[];
}

function statePath(): string {
  const directory = process.env['E2E_BOARD_STATE_DIR'];
  if (!directory) {
    throw new Error(
      'E2E_BOARD_STATE_DIR (dossier conservé de C1 à C0, ordre C1 → C5 → C4 → C3 → C2 → C0) est ' +
        'obligatoire pour SC-CARD-051.',
    );
  }
  const absolute = resolve(directory);
  if (/\/reports(\/|$)/.test(absolute)) {
    throw new Error('E2E_BOARD_STATE_DIR doit être hors de reports/ (artefacts publiés).');
  }
  return join(absolute, STATE_FILE);
}

export function readState(): RollbackState {
  const path = statePath();
  if (!existsSync(path)) return { passes: [] };
  return JSON.parse(readFileSync(path, 'utf8')) as RollbackState;
}

export function writeState(state: RollbackState) {
  const path = statePath();
  const text = JSON.stringify(state, null, 2);
  // Contrôle de fuite (même motif que la CI) : jamais de jeton dans l'état.
  expect(/eyJ[\w-]+\.eyJ[\w-]+/.test(text), 'aucun jeton dans l’état de SC-CARD-051').toBe(false);
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, text, { mode: 0o600 });
  chmodSync(path, 0o600);
}

/** Jeu exigé pour cette configuration ; échec explicite s'il manque. */
export function requireDataset(
  state: RollbackState,
  key: DatasetKey,
  current: BoardConfig,
): Dataset {
  const dataset = state[key];
  if (!dataset) {
    const writer = key === 'a' ? 'C1' : 'C3';
    throw new Error(
      `SC-CARD-051 [${current}] : jeu écrit en ${writer} absent de E2E_BOARD_STATE_DIR/` +
        `${STATE_FILE}. Jouer C1 → C5 → C4 → C3 → C2 → C0 dans la même pile, sans sauter de ` +
        'configuration.',
    );
  }
  return dataset;
}

/** Les configurations exigées ont été jouées, dans cet ordre, depuis l'ouverture du cycle. */
export function requirePasses(state: RollbackState, expected: BoardConfig[], current: BoardConfig) {
  let index = 0;
  for (const pass of state.passes) if (pass === expected[index]) index++;
  if (index < expected.length) {
    throw new Error(
      `SC-CARD-051 [${current}] : à jouer avant ${current}, dans cet ordre : ${expected.join(' → ')} ` +
        `(passes enregistrées : ${state.passes.join(' → ') || 'aucune'}).`,
    );
  }
}

/** Reconnexion d'un compte d'une configuration précédente (route d'authentification, Symfony). */
export async function relogin(
  request: APIRequestContext,
  dataset: Dataset,
  current: BoardConfig,
): Promise<TestAccount> {
  const login = await apiLogin(request, dataset.email, dataset.password);
  expectNoMarker(login);
  expect(login.status(), `SC-CARD-051 [${current}] : reconnexion du compte du jeu`).toBe(200);
  const body = (await login.json()) as { token: string; user: PublicUser };
  return {
    email: dataset.email,
    name: body.user.name,
    password: dataset.password,
    token: body.token,
    user: body.user,
  };
}

const T3_ACTIVITY = /^(?:checklist|field)_/;
/** Taille de la première page d'historique chargée par la fiche (api.service.ts). */
const FEED_PAGE = 30;

/** Titres renvoyés par le chargement groupé filtré (route T2), triés. */
export async function filteredTitles(
  request: APIRequestContext,
  account: TestAccount,
  dataset: Pick<Dataset, 'boardId' | 'listId'>,
  query: Record<string, string>,
): Promise<string[]> {
  const params = new URLSearchParams({ lists: String(dataset.listId), ...query });
  const pages = await api<Record<string, { items: { title: string }[] }>>(
    request,
    account,
    'GET',
    `/api/boards/${dataset.boardId}/cards?${params}`,
    200,
  );
  return Object.values(pages)
    .flatMap((p) => p.items.map((c) => c.title))
    .sort();
}

/**
 * Empreinte d'un jeu : champs T3 des réponses (tableau, fiches, historique, filtres) puis rendu
 * (tuiles, fiche de `detailCardId` avec ses champs, sa checklist et son historique).
 */
export async function snapshot(
  page: Page,
  request: APIRequestContext,
  account: TestAccount,
  dataset: Omit<Dataset, 'snapshot' | 'updatedIn' | 'writtenIn'>,
): Promise<Snapshot> {
  const board = await getBoard(request, account, dataset.boardId);
  const fields = board.customFields as FieldDto[];
  const labelOf = new Map(board.labels.map((l) => [l.id, l]));
  const fieldName = new Map(fields.map((f) => [String(f.id), f.name]));

  const cards: Snapshot['api']['cards'] = [];
  const historyCount = new Map<number, number>();
  for (const { id, title } of dataset.cards) {
    const card = await getCard(request, account, id);
    const entries = await activities(request, account, id);
    historyCount.set(id, entries.length);
    cards.push({
      checklist: card.checklist.map((i) => [i.content, i.done, i.position]),
      checklistDone: card.checklistDone,
      checklistTotal: card.checklistTotal,
      customValues: Object.entries(card.customValues)
        .map(([key, value]): [string, unknown] => [fieldName.get(key) ?? `#${key}`, value])
        .sort(([x], [y]) => x.localeCompare(y)),
      history: entries
        .filter((a) => T3_ACTIVITY.test(a.type))
        .sort((x, y) => x.id - y.id)
        .map((a) => [a.type, a.data]),
      labels: card.labelIds.map((labelId) => {
        const label = labelOf.get(labelId);
        return [label?.name ?? `#${labelId}`, label?.color ?? ''];
      }),
      title,
    });
    expect(card.title).toBe(title);
  }

  const filters: Record<string, string[]> = {};
  for (const [name, query] of Object.entries(dataset.filters)) {
    filters[name] = await filteredTitles(request, account, dataset, query);
  }

  // Rendu : tuiles du tableau, puis fiche de la carte relue à l'écran.
  await openBoard(page, account, dataset.boardId);
  const tiles: Snapshot['screen']['tiles'] = {};
  for (const { title } of dataset.cards) {
    await expect(cardTile(page, title)).toBeVisible();
    // Tuile en `content-visibility: auto` : `innerText` reste vide tant qu'elle n'est pas rendue.
    await expect(cardTile(page, title).getByRole('heading', { level: 3 })).toContainText(title, {
      useInnerText: true,
    });
    const { checklistDone, checklistTotal } = cards.find((c) => c.title === title)!;
    if (checklistTotal > 0) {
      await expect(tileChecklist(page, title)).toHaveText(`${checklistDone}/${checklistTotal}`, {
        useInnerText: true,
      });
    }
    tiles[title] = {
      checklist: await tileChecklist(page, title).allInnerTexts(),
      chips: await tileChips(page, title).allInnerTexts(),
      labels: await tileLabels(page, title).allInnerTexts(),
    };
  }

  const detailCard = dataset.cards.find((c) => c.id === dataset.detailCardId)!;
  const detailApi = cards.find((c) => c.title === detailCard.title)!;
  await openCardFromBoard(page, detailCard.id, detailCard.title);
  const modal = cardModal(page);
  // Fiche chargée : la checklist et la première page d'historique sont affichées.
  await expect(checklistRows(page)).toHaveCount(detailApi.checklist.length);
  await expect(modal.locator('.feed .act')).toHaveCount(
    Math.min(historyCount.get(detailCard.id)!, FEED_PAGE),
  );
  const shownFields: [string, string][] = [];
  for (const field of fields) {
    const input = fieldInput(page, field.id);
    let shown: string;
    if (field.type === 'checkbox') shown = (await input.isChecked()) ? 'coché' : 'non coché';
    else if (field.type === 'select') {
      shown = await input.evaluate(
        (select: HTMLSelectElement) =>
          `${select.value} | ${select.selectedOptions[0]?.textContent?.trim() ?? ''}`,
      );
    } else shown = await input.inputValue();
    shownFields.push([field.name, shown]);
  }
  const detail: Snapshot['screen']['detail'] = {
    checklist: await checklistRows(page).evaluateAll((rows) =>
      rows.map((row): [string, boolean] => [
        row.querySelector('.grow')?.textContent?.trim() ?? '',
        (row.querySelector('input[type="checkbox"]') as HTMLInputElement | null)?.checked ?? false,
      ]),
    ),
    fields: shownFields,
    history: await historyLines(page).allInnerTexts(),
    labels: await modal.locator('span.label').allInnerTexts(),
    progress: (await checklistProgress(page).count())
      ? await checklistProgress(page).innerText()
      : null,
    title: await modal.getByRole('textbox', { name: 'Titre de la carte' }).inputValue(),
  };
  await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
  await expect(modal).toBeHidden();

  return {
    api: {
      cards,
      fields: fields.map((f) => ({
        name: f.name,
        options: f.options,
        position: f.position,
        showOnCard: f.showOnCard,
        type: f.type,
      })),
      filters,
      labels: board.labels.map((l) => [l.name, l.color]),
    },
    screen: { detail, tiles },
  };
}
