import { APIRequestContext, expect, Page } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { createBoardAccount } from './support/boards';
import {
  addMember,
  api,
  boardConfig,
  BoardConfig,
  boardWithLists,
  cardModal,
  createCard,
  getCard,
  openCardByUrl,
  test,
} from './support/cards';
import { sentBody } from './support/t3';
import {
  afterSecondOf,
  attachmentText,
  commentArticle,
  CommentCreatedDto,
  deleteCommentButton,
  dropTextFile,
  editorUpload,
  mentionChip,
  openComposer,
  postComment,
  sendWithShortcut,
  storeFile,
  t4Action,
  textContent,
} from './support/t4';
import {
  readT4State,
  reloginT4,
  requireT4Dataset,
  requireT4Passes,
  T4Dataset,
  T4RollbackState,
  t4Snapshot,
  writeT4State,
} from './support/t4-rollback';

// SC-COMMENT-020 — retour arrière de T4 : relecture par Symfony, volet front (ordre de travail T4
// §7.2, phase-3-board-service.md §7.5, frontend.md §11.1 et §11.5). Un seul test, dont le corps
// dépend de la configuration, jouée dans l'ordre C1 → C5 → C4 → C3 → C2 → C0 sur la même pile :
//
// | Config | Amont T4 | Jeu « s » (écrit par Symfony)                   | Jeu « b » (écrit par board-service)                  |
// |--------|----------|-------------------------------------------------|------------------------------------------------------|
// | C1     | Symfony  | écrit (HTML, mention, texte non HTML, fichiers) | —                                                    |
// | C4     | board    | relu, puis un commentaire supprimé (cascade)    | écrit (à l'écran : mention « @ », fichier glissé)    |
// | C3     | Symfony  | relu                                            | relu, un commentaire supprimé, fichier lu et renommé |
// | C2     | Symfony  | relu                                            | relu                                                 |
// | C0     | Symfony  | relu                                            | relu                                                 |
//
// C4 → C3 est le retour de T4 seule (LIFO). Contenus non-ASCII et emoji ; tous portent
// « t4-secret- » (contrôle de fuite des journaux de board, frontend.md §11.4 point 5).

// Le titre est lu à la collecte, sans échouer : les autres suites tournent sans cette variable.
const label = process.env['E2E_BOARD_CONFIG'] ?? 'configuration non définie';

/** Texte non HTML (stocké tel quel par RichText::clean), non-ASCII et emoji. */
function plainComment(token: string): string {
  return `${token} texte brut **gras** été 🙂`;
}

/** Relecture à l'identique d'un jeu, puis empreinte inchangée. */
async function expectReread(
  page: Page,
  request: APIRequestContext,
  dataset: T4Dataset,
  current: BoardConfig,
): Promise<TestAccount> {
  const account = await reloginT4(request, dataset, current);
  expect(
    await t4Snapshot(page, request, account, dataset),
    `jeu écrit en ${dataset.writtenIn}, modifié en dernier en ${dataset.updatedIn}, relu en ${current}`,
  ).toEqual(dataset.snapshot);
  return account;
}

/** Suppression d'un commentaire par son auteur, à l'écran ; réponse de l'amont T4 de `current`. */
async function deleteOnScreen(
  page: Page,
  account: TestAccount,
  dataset: T4Dataset,
  commentId: number,
  fileName: string,
) {
  await openCardByUrl(page, account, dataset.boardId, dataset.cardId);
  const modal = cardModal(page);
  await expect(modal.locator('a.f-name').filter({ hasText: fileName })).toHaveCount(1);
  await t4Action(page, 'DELETE', `/api/comments/${commentId}`, 204, () =>
    deleteCommentButton(commentArticle(page, commentId)).click(),
  );
  await expect(commentArticle(page, commentId)).toHaveCount(0);
  await expect(modal.locator('a.f-name').filter({ hasText: fileName })).toHaveCount(0);
}

/** C1 : jeu « s » écrit par Symfony (T4 sur api:80), par l'API. */
async function writeS(page: Page, request: APIRequestContext): Promise<T4Dataset> {
  const alice = await createBoardAccount(request, 'SC-COMMENT-020-C1', 'Alice');
  const dan = await createBoardAccount(request, 'SC-COMMENT-020-C1', 'Dan');
  const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
  await addMember(request, alice, board.id, dan);
  const cardTitle = 'Commentée C1';
  const card = await createCard(request, alice, lists[0].id, cardTitle);
  const keep = await storeFile(request, alice, textContent('t4-s-garde.txt', 't4 garde Symfony'));
  const gone = await storeFile(request, alice, textContent('t4-s-retire.txt', 't4 retire Symfony'));

  const html = await postComment(
    request,
    alice,
    card.id,
    `<p>Revue t4-secret-s1 ${mentionChip({ id: dan.user.id, name: dan.name })} — été 東京 🚀</p>` +
      `<p><a href="${keep.url}">📎 t4-s-garde.txt</a></p>`,
  );
  expect(html.attachments.map((a) => [a.name, a.commentId])).toEqual([['t4-s-garde.txt', html.id]]);
  await afterSecondOf(html.createdAt);
  const plain = await postComment(request, alice, card.id, plainComment('t4-secret-s2'));
  expect(plain.content, 'texte non HTML stocké tel quel').toBe(plainComment('t4-secret-s2'));
  await afterSecondOf(plain.createdAt);
  const dropped = await postComment(
    request,
    alice,
    card.id,
    `<p>À retirer t4-secret-s3</p><p><a href="${gone.url}">📎 t4-s-retire.txt</a></p>`,
  );
  expect(dropped.attachments.map((a) => a.name)).toEqual(['t4-s-retire.txt']);

  const dataset = {
    boardId: board.id,
    cardId: card.id,
    cardTitle,
    email: alice.email,
    ids: {
      drop: dropped.id,
      dropFile: dropped.attachments[0].id,
      html: html.id,
      keepFile: html.attachments[0].id,
      plain: plain.id,
    },
    password: alice.password,
    texts: { dropFile: 't4-s-retire.txt', keepFile: 't4-s-garde.txt' },
  };
  const snapshot = await t4Snapshot(page, request, alice, dataset);
  expect(snapshot.api).toMatchObject({ attachmentCount: 2, commentCount: 3 });
  expect(snapshot.api.comments.map((c) => c.id)).toEqual([dropped.id, plain.id, html.id]);
  return { ...dataset, snapshot, updatedIn: 'C1', writtenIn: 'C1' };
}

/** C4 : board-service supprime le commentaire « à retirer » de « s » (et sa pièce jointe). */
async function modifyS(
  page: Page,
  request: APIRequestContext,
  alice: TestAccount,
  s: T4Dataset,
): Promise<T4Dataset> {
  await deleteOnScreen(page, alice, s, s.ids['drop'], s.texts['dropFile']);
  const detail = await getCard(request, alice, s.cardId);
  expect(detail.comments.map((c) => c.id)).toEqual([s.ids['plain'], s.ids['html']]);
  expect(detail.attachments.map((a) => [a.id, a.name])).toEqual([
    [s.ids['keepFile'], s.texts['keepFile']],
  ]);
  const snapshot = await t4Snapshot(page, request, alice, s);
  expect(snapshot.api).toMatchObject({ attachmentCount: 1, commentCount: 2 });
  return { ...s, snapshot, updatedIn: 'C4' };
}

/** C4 : jeu « b » écrit par board-service, à l'écran (mention « @ », fichier glissé) et par l'API. */
async function writeB(page: Page, request: APIRequestContext): Promise<T4Dataset> {
  const bea = await createBoardAccount(request, 'SC-COMMENT-020-C4', 'Bea');
  const eli = await createBoardAccount(request, 'SC-COMMENT-020-C4', 'Eli');
  const { board, lists } = await boardWithLists(request, bea, ['Jalons']);
  await addMember(request, bea, board.id, eli);
  const cardTitle = 'Commentée C4';
  const card = await createCard(request, bea, lists[0].id, cardTitle);

  await openCardByUrl(page, bea, board.id, card.id);
  const box = await openComposer(page);
  await box.pressSequentially('Revue t4-secret-b1 @Eli');
  const list = cardModal(page).getByRole('listbox', { name: 'Mentionner un membre' });
  await expect(list.getByRole('option')).toHaveCount(1);
  await expect(list.getByRole('option')).toContainText(eli.name);
  await box.press('Enter');
  await expect(box.locator('[data-type="mention"]')).toHaveText(`@${eli.name}`);
  await box.pressSequentially('— été 東京 🚀');
  const stored = await editorUpload(page, () =>
    dropTextFile(box, 't4-b-garde.txt', 't4 garde board'),
  );
  await expect(box.getByRole('link', { name: '📎 t4-b-garde.txt' })).toHaveAttribute(
    'href',
    stored.url,
  );
  const response = await sendWithShortcut(page, card.id);
  const sent = (sentBody(response) as { content: string }).content;
  expect(sent).toContain(`data-id="${eli.user.id}"`);
  expect(sent).toContain('>📎 t4-b-garde.txt</a>');
  const html = (await response.json()) as CommentCreatedDto;
  expect(html.attachments.map((a) => [a.name, a.url, a.commentId])).toEqual([
    ['t4-b-garde.txt', stored.url, html.id],
  ]);
  await expect(commentArticle(page, html.id)).toContainText('Revue t4-secret-b1');

  await afterSecondOf(html.createdAt);
  const plain = await postComment(request, bea, card.id, plainComment('t4-secret-b2'));
  expect(plain.content, 'texte non HTML stocké tel quel').toBe(plainComment('t4-secret-b2'));
  const gone = await storeFile(request, bea, textContent('t4-b-retire.txt', 't4 retire board'));
  await afterSecondOf(plain.createdAt);
  const dropped = await postComment(
    request,
    bea,
    card.id,
    `<p>À retirer t4-secret-b3 ✂️</p><p><a href="${gone.url}">📎 t4-b-retire.txt</a></p>`,
  );
  expect(dropped.attachments.map((a) => a.name)).toEqual(['t4-b-retire.txt']);

  const dataset = {
    boardId: board.id,
    cardId: card.id,
    cardTitle,
    email: bea.email,
    ids: {
      drop: dropped.id,
      dropFile: dropped.attachments[0].id,
      html: html.id,
      keepFile: html.attachments[0].id,
      plain: plain.id,
    },
    password: bea.password,
    texts: {
      dropFile: 't4-b-retire.txt',
      keepContent: 't4 garde board',
      keepFile: 't4-b-garde.txt',
    },
  };
  const snapshot = await t4Snapshot(page, request, bea, dataset);
  expect(snapshot.api).toMatchObject({ attachmentCount: 2, commentCount: 3 });
  return { ...dataset, snapshot, updatedIn: 'C4', writtenIn: 'C4' };
}

/**
 * C3 : Symfony supprime le commentaire « à retirer » de « b » (cascade), lit et renomme la pièce
 * jointe créée par board-service.
 */
async function modifyB(
  page: Page,
  request: APIRequestContext,
  bea: TestAccount,
  b: T4Dataset,
): Promise<T4Dataset> {
  await deleteOnScreen(page, bea, b, b.ids['drop'], b.texts['dropFile']);
  expect(await attachmentText(request, bea, b.ids['keepFile'])).toBe(b.texts['keepContent']);
  const renamed = await api<{ name: string }>(
    request,
    bea,
    'PATCH',
    `/api/attachments/${b.ids['keepFile']}`,
    200,
    { name: 't4-b-renomme' },
  );
  expect(renamed.name, 'extension conservée par Symfony').toBe('t4-b-renomme.txt');
  const detail = await getCard(request, bea, b.cardId);
  expect(detail.comments.map((c) => c.id)).toEqual([b.ids['plain'], b.ids['html']]);
  expect(detail.attachments.map((a) => [a.id, a.name, a.commentId])).toEqual([
    [b.ids['keepFile'], 't4-b-renomme.txt', b.ids['html']],
  ]);
  const snapshot = await t4Snapshot(page, request, bea, b);
  expect(snapshot.screen.attachments).toEqual(['t4-b-renomme.txt']);
  return { ...b, snapshot, texts: { ...b.texts, keepFile: 't4-b-renomme.txt' }, updatedIn: 'C3' };
}

test.describe('Retour arrière de T4', () => {
  test.use({ timezoneId: 'Europe/Paris' });

  test(
    `SC-COMMENT-020 — retour arrière de T4 : écritures de Symfony relues et supprimées par board-service, écritures de board-service relues, supprimées et renommées par Symfony, relecture complète [${label}]`,
    { tag: '@board' },
    async ({ page, request }) => {
      const config = boardConfig();
      if (config === 'C1') {
        // Ouverture du cycle : l'état d'une exécution antérieure est effacé.
        writeT4State({ passes: ['C1'] });
        const s = await writeS(page, request);
        writeT4State({ passes: ['C1'], s });
        return;
      }

      const state: T4RollbackState = readT4State();
      if (config === 'C5') {
        // Saut C1 → C5 (CI seulement, T2 à T5 sur board-service) : « s » relu sans modification,
        // puis la passe est enregistrée (frontend.md §12.1).
        requireT4Passes(state, ['C1'], config);
        const s = requireT4Dataset(state, 's', config);
        writeT4State({ passes: [...state.passes, 'C5'], s });
        await expectReread(page, request, s, config);
        return;
      }

      if (config === 'C4') {
        requireT4Passes(state, ['C1'], config);
        const s = requireT4Dataset(state, 's', config);
        // « b » sera réécrit : celui d'une exécution antérieure ne doit jamais être relu.
        const next: T4RollbackState = { passes: [...state.passes, 'C4'], s };
        writeT4State(next);
        const alice = await expectReread(page, request, s, config);
        next.s = await modifyS(page, request, alice, s);
        writeT4State(next);
        next.b = await writeB(page, request);
        writeT4State(next);
        return;
      }

      if (config === 'C3') {
        requireT4Passes(state, ['C1', 'C4'], config);
        const s = requireT4Dataset(state, 's', config);
        const b = requireT4Dataset(state, 'b', config);
        const next: T4RollbackState = { ...state, passes: [...state.passes, 'C3'] };
        writeT4State(next);
        await expectReread(page, request, s, config);
        const bea = await expectReread(page, request, b, config);
        next.b = await modifyB(page, request, bea, b);
        writeT4State(next);
        return;
      }

      // C2 (T3 et T4 sur Symfony) et C0 (tout sur Symfony) : relecture des deux jeux.
      requireT4Passes(
        state,
        config === 'C2' ? ['C1', 'C4', 'C3'] : ['C1', 'C4', 'C3', 'C2'],
        config,
      );
      const s = requireT4Dataset(state, 's', config);
      const b = requireT4Dataset(state, 'b', config);
      writeT4State({ ...state, passes: [...state.passes, config] });
      await expectReread(page, request, s, config);
      const bea = await expectReread(page, request, b, config);
      expect(await attachmentText(request, bea, b.ids['keepFile'])).toBe(b.texts['keepContent']);
    },
  );
});
