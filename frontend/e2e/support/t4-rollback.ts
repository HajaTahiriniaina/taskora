import { APIRequestContext, expect, Page } from '@playwright/test';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

import { apiLogin, PublicUser, TestAccount } from './accounts';
import {
  activities,
  BoardConfig,
  CardDetailDto,
  cardModal,
  expectNoMarker,
  getCard,
  openCardByUrl,
} from './cards';
import { historyLines } from './t3';
import { attachmentNames, commentArticles, CommentDto } from './t4';

// SC-COMMENT-020 — retour arrière de T4, volet front (ordre de travail T4 §7.2, frontend.md §11.1
// et §11.5). Deux jeux de données traversent les configurations, dans l'ordre C1 → C4 → C3 → C2 →
// C0, sur la même pile :
// - « s » écrit par Symfony en C1, relu puis modifié (suppression d'un commentaire) par
//   board-service en C4, relu en C3, C2 et C0 ;
// - « b » écrit par board-service en C4, relu puis modifié (suppression d'un commentaire, nouveau
//   nom d'une pièce jointe) par Symfony en C3, relu en C2 et C0.
// Chaque jeu garde l'« empreinte » relevée juste après sa dernière écriture : corps de la fiche
// (`comments`, `attachments`, compteurs), entrées `attachment` de l'historique, et rendu de la
// fiche. Toute relecture doit la retrouver à l'identique. L'état ne contient aucun jeton (comptes
// @exemple.test et mots de passe aléatoires, identifiants, textes et noms de fichiers
// synthétiques), mode 0600, jamais sous reports/.

const STATE_FILE = 'sc-comment-020.json';

export type T4DatasetKey = 'b' | 's';

export interface T4Snapshot {
  api: {
    /** Entrées `attachment` de l'historique, de la plus ancienne à la plus récente. */
    activity: [string, unknown, number][];
    attachmentCount: number;
    attachments: CardDetailDto['attachments'];
    commentCount: number;
    comments: CommentDto[];
  };
  screen: {
    attachments: string[];
    /** Auteur et texte de chaque commentaire du fil, du plus récent au plus ancien. */
    comments: [string, string][];
    history: string[];
  };
}

export interface T4Dataset {
  boardId: number;
  cardId: number;
  cardTitle: string;
  email: string;
  /** Commentaires et pièces jointes du jeu, par rôle (« garde », « retire »…). */
  ids: Record<string, number>;
  /** Mot de passe aléatoire du compte de test, nécessaire à la reconnexion. */
  password: string;
  snapshot: T4Snapshot;
  /** Textes et noms attendus, synthétiques (contenus `t4-secret-…`, noms de fichiers). */
  texts: Record<string, string>;
  updatedIn: BoardConfig;
  writtenIn: 'C1' | 'C4';
}

export interface T4RollbackState {
  b?: T4Dataset;
  /** Configurations jouées depuis le début du cycle (C1), dans l'ordre. */
  passes: BoardConfig[];
  s?: T4Dataset;
}

function statePath(): string {
  const directory = process.env['E2E_BOARD_STATE_DIR'];
  if (!directory) {
    throw new Error(
      'E2E_BOARD_STATE_DIR (dossier conservé de C1 à C0, ordre C1 → C5 → C4 → C3 → C2 → C0) est ' +
        'obligatoire pour SC-COMMENT-020.',
    );
  }
  const absolute = resolve(directory);
  if (/\/reports(\/|$)/.test(absolute)) {
    throw new Error('E2E_BOARD_STATE_DIR doit être hors de reports/ (artefacts publiés).');
  }
  return join(absolute, STATE_FILE);
}

export function readT4State(): T4RollbackState {
  const path = statePath();
  if (!existsSync(path)) return { passes: [] };
  return JSON.parse(readFileSync(path, 'utf8')) as T4RollbackState;
}

export function writeT4State(state: T4RollbackState) {
  const path = statePath();
  const text = JSON.stringify(state, null, 2);
  // Contrôle de fuite (même motif que la CI) : jamais de jeton dans l'état.
  expect(/eyJ[\w-]+\.eyJ[\w-]+/.test(text), 'aucun jeton dans l’état de SC-COMMENT-020').toBe(
    false,
  );
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, text, { mode: 0o600 });
  chmodSync(path, 0o600);
}

/** Jeu exigé pour cette configuration ; échec explicite s'il manque. */
export function requireT4Dataset(
  state: T4RollbackState,
  key: T4DatasetKey,
  current: BoardConfig,
): T4Dataset {
  const dataset = state[key];
  if (!dataset) {
    const writer = key === 's' ? 'C1' : 'C4';
    throw new Error(
      `SC-COMMENT-020 [${current}] : jeu écrit en ${writer} absent de E2E_BOARD_STATE_DIR/` +
        `${STATE_FILE}. Jouer C1 → C5 → C4 → C3 → C2 → C0 dans la même pile, sans sauter de ` +
        'configuration.',
    );
  }
  return dataset;
}

/** Les configurations exigées ont été jouées, dans cet ordre, depuis l'ouverture du cycle. */
export function requireT4Passes(
  state: T4RollbackState,
  expected: BoardConfig[],
  current: BoardConfig,
) {
  let index = 0;
  for (const pass of state.passes) if (pass === expected[index]) index++;
  if (index < expected.length) {
    throw new Error(
      `SC-COMMENT-020 [${current}] : à jouer avant ${current}, dans cet ordre : ` +
        `${expected.join(' → ')} (passes enregistrées : ${state.passes.join(' → ') || 'aucune'}).`,
    );
  }
}

/** Reconnexion d'un compte d'une configuration précédente (route d'authentification, Symfony). */
export async function reloginT4(
  request: APIRequestContext,
  dataset: Pick<T4Dataset, 'email' | 'password'>,
  current: BoardConfig,
): Promise<TestAccount> {
  const login = await apiLogin(request, dataset.email, dataset.password);
  expectNoMarker(login);
  expect(login.status(), `SC-COMMENT-020 [${current}] : reconnexion du compte du jeu`).toBe(200);
  const body = (await login.json()) as { token: string; user: PublicUser };
  return {
    email: dataset.email,
    name: body.user.name,
    password: dataset.password,
    token: body.token,
    user: body.user,
  };
}

/** Taille de la première page d'historique chargée par la fiche (api.service.ts). */
const FEED_PAGE = 30;

/**
 * Empreinte d'un jeu : fiche (GET /api/cards/{id}, amont T2) et entrées `attachment` de
 * l'historique (amont T2), puis rendu de la fiche ouverte par son lien direct.
 */
export async function t4Snapshot(
  page: Page,
  request: APIRequestContext,
  account: TestAccount,
  dataset: Pick<T4Dataset, 'boardId' | 'cardId' | 'cardTitle'>,
): Promise<T4Snapshot> {
  const card = await getCard(request, account, dataset.cardId);
  expect(card.title).toBe(dataset.cardTitle);
  const entries = await activities(request, account, dataset.cardId);
  const detail = card as CardDetailDto & { comments: CommentDto[] };

  await openCardByUrl(page, account, dataset.boardId, dataset.cardId);
  const modal = cardModal(page);
  // Fiche chargée : commentaires, pièces jointes et première page d'historique affichés.
  await expect(commentArticles(page)).toHaveCount(detail.comments.length);
  await expect(attachmentNames(page)).toHaveCount(Math.min(detail.attachments.length, 6));
  await expect(modal.locator('.feed .act')).toHaveCount(Math.min(entries.length, FEED_PAGE));
  const comments = await commentArticles(page).evaluateAll((articles) =>
    articles.map((article): [string, string] => [
      article.querySelector('.c-head b')?.textContent?.trim() ?? '',
      (article.querySelector('.bubble') as HTMLElement | null)?.innerText.trim() ?? '',
    ]),
  );
  const screen: T4Snapshot['screen'] = {
    attachments: await attachmentNames(page).allInnerTexts(),
    comments,
    history: await historyLines(page).allInnerTexts(),
  };
  await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
  await expect(modal).toBeHidden();

  return {
    api: {
      activity: entries
        .filter((a) => a.type === 'attachment')
        .sort((x, y) => x.id - y.id)
        .map((a) => [a.type, a.data, a.actor.id]),
      attachmentCount: detail.attachmentCount,
      attachments: detail.attachments,
      commentCount: detail.commentCount,
      comments: detail.comments,
    },
    screen,
  };
}
