import { expect, Page } from '@playwright/test';

import {
  apiAddExistingMember,
  apiAllNotifications,
  createBoardAccount,
  expectToast,
  suffix,
} from './support/boards';
import {
  activities,
  activitiesOfType,
  addMember,
  api,
  attach,
  boardWithLists,
  byT4,
  call,
  cardModal,
  cardTile,
  createCard,
  expectError,
  expectNotificationsExactly,
  getCard,
  gotoCard,
  openBoard,
  openCardByUrl,
  pngFile,
  test,
  textFile,
} from './support/cards';
import { sentBody } from './support/t3';
import {
  absentUploadUrl,
  afterSecondOf,
  attachmentNames,
  attachmentText,
  commentArticle,
  commentArticles,
  CommentCreatedDto,
  commentMessage,
  composer,
  composerBox,
  DELETE_FORBIDDEN,
  deleteComment,
  deleteCommentButton,
  dropTextFile,
  editorUpload,
  IN_TRASH,
  mentionChip,
  NOT_FOUND,
  openComposer,
  pasteImage,
  postComment,
  sendWithShortcut,
  storeFile,
  t4Action,
  textContent,
} from './support/t4';

// Commentaires, mentions et fichiers postés dans un commentaire (docs/specs/comments-mentions.md),
// tranche T4 (ordre de travail T4 §7.2) : chaque réponse T4 vient de l'amont attendu (marqueur si
// et seulement si T4 est sur board, C4), vérifié par api(), t4Action et la fixture `upstreams`.
// Correction du compositeur D-T4-6 (§7.1) : jouée par une vraie mise à la corbeille, sans
// interception de requête.

/** Le compositeur est replié (bouton « Écrivez un commentaire… »). */
async function expectComposerClosed(page: Page) {
  await expect(
    composer(page).getByRole('button', { name: 'Écrivez un commentaire…' }),
  ).toBeVisible();
  await expect(composerBox(page)).toHaveCount(0);
}

test.describe('Commentaires et mentions', () => {
  test(
    'SC-COMMENT-001 — commenter une carte au clavier (⌘/Ctrl + Entrée) : commentaire en tête du fil, notification aux assignés et au créateur, jamais à l’auteur ; carte sans assigné créée par l’auteur : aucune notification',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-001', 'Alice');
      const bob = await createBoardAccount(request, 'SC-COMMENT-001', 'Bob');
      const carla = await createBoardAccount(request, 'SC-COMMENT-001', 'Carla');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      await addMember(request, alice, board.id, bob);
      await addMember(request, alice, board.id, carla);
      const title = `Revue ${suffix()}`;
      const card = await createCard(request, carla, lists[0].id, title);
      for (const assignee of [bob, alice]) {
        await api(request, carla, 'POST', `/api/cards/${card.id}/assignees`, 200, {
          userId: assignee.user.id,
        });
      }
      const older = await postComment(request, bob, card.id, '<p>Premier avis t4-secret-001a</p>');
      // Limite : carte créée par l'auteur, sans assigné → aucun destinataire.
      const alone = await createCard(request, alice, lists[0].id, `Seule ${suffix()}`);
      const lonely = await postComment(request, alice, alone.id, '<p>Note t4-secret-001b</p>');
      await afterSecondOf(older.createdAt);

      await openCardByUrl(page, alice, board.id, card.id);
      await expect(commentArticles(page)).toHaveCount(1);
      const box = await openComposer(page);
      await box.pressSequentially('Revue faite t4-secret-001');
      const response = await sendWithShortcut(page, card.id);
      expect(sentBody(response)).toEqual({ content: '<p>Revue faite t4-secret-001</p>' });
      const created = (await response.json()) as CommentCreatedDto;
      expect(created).toMatchObject({
        attachments: [],
        author: { id: alice.user.id, name: alice.name },
        content: '<p>Revue faite t4-secret-001</p>',
      });

      await expectComposerClosed(page);
      await expect(commentArticles(page)).toHaveCount(2);
      await expect(commentArticles(page).first()).toHaveAttribute('id', `comment-${created.id}`);
      await expect(commentArticles(page).first()).toContainText(alice.name);
      await expect(commentArticles(page).first()).toContainText('Revue faite t4-secret-001');

      // Relu après rechargement, toujours en tête ; aucune activité pour un commentaire.
      const detail = await gotoCard(page, board.id, card.id);
      expect(detail.commentCount).toBe(2);
      expect(detail.comments.map((c) => c.id)).toEqual([created.id, older.id]);
      await expect(commentArticles(page).first()).toHaveAttribute('id', `comment-${created.id}`);
      expect((await activities(request, alice, card.id)).map((a) => a.type)).not.toContain(
        'comment',
      );

      const fromAlice = commentMessage(alice.name, title, created.content);
      const fromBob = commentMessage(bob.name, title, older.content);
      const comments = (
        actor: typeof alice,
        recipient: typeof alice,
        expected: string[],
        label: string,
      ) =>
        expectNotificationsExactly(
          request,
          { actor, listId: lists[0].id },
          recipient,
          board.id,
          'card_comment',
          expected,
          label,
        );
      await comments(alice, bob, [fromAlice], 'Bob (assigné, auteur du premier)');
      await comments(alice, carla, [fromAlice, fromBob], 'Carla (créatrice)');
      await comments(carla, alice, [fromBob], 'Alice (assignée, jamais pour elle-même)');
      expect(lonely.content).toBe('<p>Note t4-secret-001b</p>');
    },
  );

  test(
    'SC-COMMENT-003 — liste « @ » : membres du tableau seulement (ni moi ni un non-membre), puce insérée, mentionné notifié une fois par commentaire ; puce d’un non-membre ignorée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-003', 'Alice');
      const bob = await createBoardAccount(request, 'SC-COMMENT-003', 'Bob');
      const dan = await createBoardAccount(request, 'SC-COMMENT-003', 'Dan');
      const eve = await createBoardAccount(request, 'SC-COMMENT-003', 'Eve');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      await addMember(request, alice, board.id, bob);
      await addMember(request, alice, board.id, dan);
      const title = `Mention ${suffix()}`;
      const card = await createCard(request, alice, lists[0].id, title);

      await openCardByUrl(page, alice, board.id, card.id);
      const box = await openComposer(page);
      await box.pressSequentially('Merci t4-secret-003 @');
      const list = cardModal(page).getByRole('listbox', { name: 'Mentionner un membre' });
      await expect(list.getByRole('option')).toHaveCount(2);
      await expect(list.getByRole('option').filter({ hasText: bob.name })).toHaveCount(1);
      await expect(list.getByRole('option').filter({ hasText: dan.name })).toHaveCount(1);
      await expect(list).not.toContainText(alice.name);
      await expect(list).not.toContainText(eve.name);
      await box.pressSequentially('Dan');
      await list.getByRole('option').filter({ hasText: dan.name }).click();
      await expect(list).toBeHidden();
      await expect(box.locator('[data-type="mention"]')).toHaveText(`@${dan.name}`);
      await box.pressSequentially('pour la relecture');
      const response = await sendWithShortcut(page, card.id);
      const sent = (sentBody(response) as { content: string }).content;
      expect(sent).toContain('data-type="mention"');
      expect(sent).toContain(`data-id="${dan.user.id}"`);
      const first = (await response.json()) as CommentCreatedDto;
      await expect(commentArticle(page, first.id)).toContainText(`@${dan.name}`);
      await expectComposerClosed(page);

      // Par l'API : puce d'une non-membre, puce de Dan répétée (data-id avant data-type).
      await afterSecondOf(first.createdAt);
      const second = await postComment(
        request,
        alice,
        card.id,
        `<p>t4-secret-003b ${mentionChip({ id: eve.user.id, name: eve.name })} ` +
          `${mentionChip({ id: dan.user.id, name: dan.name }, true)} ` +
          `${mentionChip({ id: dan.user.id, name: dan.name })}</p>`,
      );

      await expectNotificationsExactly(
        request,
        { actor: alice, listId: lists[0].id },
        dan,
        board.id,
        'card_comment',
        [
          commentMessage(alice.name, title, first.content),
          commentMessage(alice.name, title, second.content),
        ],
        'Dan : une notification par commentaire',
      );
      await expectNotificationsExactly(
        request,
        { actor: alice, listId: lists[0].id },
        bob,
        board.id,
        'card_comment',
        [],
        'Bob : ni assigné ni mentionné',
      );
      expect(await apiAllNotifications(request, eve), 'Eve : non-membre, rien').toEqual([]);
    },
  );

  test(
    'SC-COMMENT-007 a — fichiers d’un commentaire par l’API : nouvelle image et lien absolu du même hôte retenus, fichier déjà joint et clé inexistante ignorés ; activité et compteur',
    { tag: '@board' },
    async ({ baseURL, page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-007', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      const card = await createCard(request, alice, lists[0].id, 'Fichiers');
      const known = await attach(request, alice, card.id, textFile('t4-deja.txt'));
      const image = await storeFile(request, alice, await pngFile(page, 't4-image.png', 120, 80));
      const absolute = await storeFile(request, alice, textContent('t4-absolu.txt', 't4 absolu'));
      const content =
        `<p>Fichiers t4-secret-007a <img src="${image.url}" alt="t4-image.png"></p>` +
        `<p><a href="${known.url}">📎 t4-deja.txt</a> ` +
        `<a href="${absentUploadUrl('t4-absent.txt')}">📎 t4-absent.txt</a> ` +
        `<a href="${new URL(`${absolute.url}?v=1#x`, baseURL).href}">📎 t4-absolu.txt</a></p>`;

      const created = await postComment(request, alice, card.id, content);
      expect(
        created.attachments.map((a) => [a.name, a.url, a.image, a.commentId, a.thumbUrl]),
        'nouveaux fichiers seulement, dans l’ordre du document',
      ).toEqual([
        ['t4-image.png', image.url, true, created.id, null],
        ['t4-absolu.txt', absolute.url, false, created.id, null],
      ]);

      const detail = await getCard(request, alice, card.id);
      expect(detail.attachmentCount).toBe(3);
      expect(detail.attachments.map((a) => [a.name, a.commentId]).sort()).toEqual(
        [
          ['t4-absolu.txt', created.id],
          ['t4-deja.txt', null],
          ['t4-image.png', created.id],
        ].sort(),
      );
      expect(await activitiesOfType(request, alice, card.id, 'attachment')).toEqual([
        { name: 't4-absolu.txt' },
        { name: 't4-image.png' },
        { name: 't4-deja.txt' },
      ]);

      await openBoard(page, alice, board.id);
      await expect(cardTile(page, 'Fichiers').getByTitle('Pièces jointes')).toHaveText('3');
      await gotoCard(page, board.id, card.id);
      await expect(attachmentNames(page)).toHaveText([
        't4-absolu.txt',
        't4-image.png',
        't4-deja.txt',
      ]);
      await expect(commentArticle(page, created.id).locator('img')).toHaveAttribute(
        'alt',
        't4-image.png',
      );
    },
  );

  test(
    'SC-COMMENT-007 b — image collée dans le compositeur : téléversée, puis pièce jointe liée au commentaire, visible dans la fiche et l’historique',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-007', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      const card = await createCard(request, alice, lists[0].id, 'Capture');

      await openCardByUrl(page, alice, board.id, card.id);
      const box = await openComposer(page);
      await box.pressSequentially('Capture t4-secret-007b ');
      const stored = await editorUpload(page, () => pasteImage(box, 't4-colle.png'));
      expect(stored).toMatchObject({ image: true, name: 't4-colle.png' });
      await expect(box.locator('img')).toHaveAttribute('alt', 't4-colle.png');
      await expect(box.locator('img')).toHaveAttribute('src', stored.url);

      const response = await sendWithShortcut(page, card.id);
      const sent = (sentBody(response) as { content: string }).content;
      expect(sent).toContain(`src="${stored.url}"`);
      expect(sent).toContain('alt="t4-colle.png"');
      const created = (await response.json()) as CommentCreatedDto;
      expect(created.attachments.map((a) => [a.name, a.url, a.image, a.commentId])).toEqual([
        ['t4-colle.png', stored.url, true, created.id],
      ]);
      await expectComposerClosed(page);
      await expect(attachmentNames(page)).toHaveText(['t4-colle.png']);
      await expect(commentArticle(page, created.id).locator('img')).toHaveAttribute(
        'alt',
        't4-colle.png',
      );
      await expect(cardModal(page)).toContainText('a joint t4-colle.png à cette carte');

      await openBoard(page, alice, board.id);
      await expect(cardTile(page, 'Capture').getByTitle('Pièces jointes')).toHaveText('1');
      expect(await activitiesOfType(request, alice, card.id, 'attachment')).toEqual([
        { name: 't4-colle.png' },
      ]);
    },
  );

  test(
    'SC-COMMENT-007 c — fichier glissé dans le compositeur : lien « 📎 t4-glisse.txt », pièce jointe nommée t4-glisse.txt, contenu intact',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-007', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      const card = await createCard(request, alice, lists[0].id, 'Dépôt');

      await openCardByUrl(page, alice, board.id, card.id);
      const box = await openComposer(page);
      await box.pressSequentially('Pièce t4-secret-007c ');
      const stored = await editorUpload(page, () =>
        dropTextFile(box, 't4-glisse.txt', 't4 contenu glissé'),
      );
      expect(stored).toMatchObject({ image: false, name: 't4-glisse.txt' });
      // Gabarit de l'éditeur (rich-editor.component.ts) : « 📎 <nom> », lien vers le fichier.
      await expect(box.getByRole('link', { name: '📎 t4-glisse.txt' })).toHaveAttribute(
        'href',
        stored.url,
      );

      const response = await sendWithShortcut(page, card.id);
      expect((sentBody(response) as { content: string }).content).toContain(
        '>📎 t4-glisse.txt</a>',
      );
      const created = (await response.json()) as CommentCreatedDto;
      // CommentAttachments : texte du lien, « 📎 » et ses espaces retirés.
      expect(created.attachments.map((a) => [a.name, a.url, a.image, a.commentId])).toEqual([
        ['t4-glisse.txt', stored.url, false, created.id],
      ]);
      expect(await attachmentText(request, alice, created.attachments[0].id)).toBe(
        't4 contenu glissé',
      );
      await expect(attachmentNames(page)).toHaveText(['t4-glisse.txt']);
      await expect(
        commentArticle(page, created.id).getByRole('link', { name: '📎 t4-glisse.txt' }),
      ).toBeVisible();
      await expect(cardModal(page)).toContainText('a joint t4-glisse.txt à cette carte');
    },
  );

  test(
    'SC-COMMENT-008 / SC-COMMENT-009 — supprimer un commentaire : bouton visible pour l’auteur seulement, refus d’un autre membre (E2) et d’un non-membre, suppression par l’auteur avec ses deux fichiers (objets conservés), par un admin, refus dans la corbeille',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-COMMENT-008', 'Alice');
      const bob = await createBoardAccount(request, 'SC-COMMENT-008', 'Bob');
      const carla = await createBoardAccount(request, 'SC-COMMENT-008', 'Carla');
      const gaby = await createBoardAccount(request, 'SC-COMMENT-008', 'Gaby');
      const eve = await createBoardAccount(request, 'SC-COMMENT-008', 'Eve');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      await addMember(request, alice, board.id, bob);
      await addMember(request, alice, board.id, carla);
      await apiAddExistingMember(request, alice, board.id, gaby, 'admin');
      const card = await createCard(request, alice, lists[0].id, 'Discussion');
      const first = await storeFile(request, bob, textContent('t4-b1.txt', 'un'));
      const second = await storeFile(request, bob, textContent('t4-b2.txt', 'deux'));
      const bobs = await postComment(
        request,
        bob,
        card.id,
        `<p>Avis de Bob t4-secret-008</p><p><a href="${first.url}">📎 t4-b1.txt</a></p>` +
          `<p><a href="${second.url}">📎 t4-b2.txt</a></p>`,
      );
      expect(bobs.attachments.map((a) => a.name)).toEqual(['t4-b1.txt', 't4-b2.txt']);
      await afterSecondOf(bobs.createdAt);
      const carlas = await postComment(
        request,
        carla,
        card.id,
        '<p>Avis de Carla t4-secret-008c</p>',
      );

      // Carla (membre) : « Supprimer » sur son commentaire seulement, « Répondre » partout.
      await openCardByUrl(page, carla, board.id, card.id);
      await expect(commentArticles(page)).toHaveCount(2);
      await expect(deleteCommentButton(commentArticle(page, bobs.id))).toHaveCount(0);
      await expect(
        commentArticle(page, bobs.id).getByRole('button', { exact: true, name: 'Répondre' }),
      ).toBeVisible();
      await expect(deleteCommentButton(commentArticle(page, carlas.id))).toBeVisible();

      // E2 corrigé : 403 sur board-service (Symfony : 400), même message ; rien n'est supprimé.
      await expectError(
        await call(request, carla, 'DELETE', `/api/comments/${bobs.id}`),
        byT4({ board: 403, symfony: 400 }),
        DELETE_FORBIDDEN,
      );
      await expectError(
        await call(request, eve, 'DELETE', `/api/comments/${bobs.id}`),
        404,
        NOT_FOUND,
      );
      await expectError(
        await call(request, eve, 'POST', `/api/cards/${card.id}/comments`, {
          content: '<p>Intrus t4-secret-008e</p>',
        }),
        404,
        NOT_FOUND,
      );
      const intact = await getCard(request, alice, card.id);
      expect(intact.comments.map((c) => c.id)).toEqual([carlas.id, bobs.id]);
      expect(intact.attachmentCount).toBe(2);

      // Bob supprime son commentaire à l'écran : ses deux pièces jointes disparaissent.
      await openCardByUrl(page, bob, board.id, card.id);
      await expect(attachmentNames(page)).toHaveText(['t4-b2.txt', 't4-b1.txt']);
      await t4Action(page, 'DELETE', `/api/comments/${bobs.id}`, 204, () =>
        deleteCommentButton(commentArticle(page, bobs.id)).click(),
      );
      await expect(commentArticle(page, bobs.id)).toHaveCount(0);
      await expect(attachmentNames(page)).toHaveCount(0);
      const after = await gotoCard(page, board.id, card.id);
      expect(after).toMatchObject({ attachmentCount: 0, commentCount: 1 });
      expect(after.attachments).toEqual([]);
      await expect(commentArticles(page)).toHaveCount(1);
      await expect(attachmentNames(page)).toHaveCount(0);

      // E11 : objets conservés dans le stockage ; reposté, le lien redevient une pièce jointe.
      const again = await postComment(
        request,
        alice,
        card.id,
        `<p>Relance t4-secret-009 <a href="${first.url}">📎 t4-b1.txt</a></p>`,
      );
      expect(again.attachments.map((a) => [a.name, a.url])).toEqual([['t4-b1.txt', first.url]]);
      expect(await attachmentText(request, alice, again.attachments[0].id)).toBe('un');

      // Un admin supprime le commentaire d'un autre ; carte dans la corbeille : refus.
      await deleteComment(request, gaby, carlas.id);
      await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);
      await expectError(
        await call(request, alice, 'DELETE', `/api/comments/${again.id}`),
        404,
        IN_TRASH,
      );
    },
  );

  test(
    'D-T4-6 — envoi refusé (carte mise à la corbeille pendant la saisie) : message de l’erreur, compositeur rouvert avec le texte saisi, nouvel envoi après restauration',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'D-T4-6', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
      const card = await createCard(request, alice, lists[0].id, 'Corbeille');
      const text = 'Réponse t4-secret-d46 ü 😀';

      await openCardByUrl(page, alice, board.id, card.id);
      const box = await openComposer(page);
      await box.pressSequentially(text);
      // Vraie mise à la corbeille, par l'API, pendant que la fiche reste ouverte.
      await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);

      const refused = await sendWithShortcut(page, card.id, 404);
      expect(await refused.json()).toEqual({ error: IN_TRASH });
      const content = (sentBody(refused) as { content: string }).content;
      await expectToast(page, IN_TRASH);
      await expect(composerBox(page), 'compositeur rouvert').toBeVisible();
      await expect(composerBox(page)).toHaveText(text);
      await expect(commentArticles(page)).toHaveCount(0);

      await api(request, alice, 'POST', `/api/trash/cards/${card.id}/restore`, 200);
      const accepted = await sendWithShortcut(page, card.id);
      expect(sentBody(accepted), 'même contenu renvoyé').toEqual({ content });
      const created = (await accepted.json()) as CommentCreatedDto;
      await expectComposerClosed(page);
      await expect(commentArticles(page)).toHaveCount(1);
      await expect(commentArticle(page, created.id)).toContainText(text);
      expect((await getCard(request, alice, card.id)).comments.map((c) => c.id)).toEqual([
        created.id,
      ]);
    },
  );

  test(
    'SC-COMMENT-007 / SC-COMMENT-008 — texte non HTML stocké tel quel et rendu en Markdown, mention choisie au clavier (Entrée) ; supprimer un commentaire garde les fichiers des autres ; pièce jointe d’un commentaire renommée, contenu intact',
    { tag: '@board' },
    async ({ page, request }) => {
      const bea = await createBoardAccount(request, 'SC-COMMENT-007-D', 'Bea');
      const eli = await createBoardAccount(request, 'SC-COMMENT-007-D', 'Eli');
      const { board, lists } = await boardWithLists(request, bea, ['Jalons']);
      await addMember(request, bea, board.id, eli);
      const card = await createCard(request, bea, lists[0].id, 'Commentée');
      const markdown = 't4-secret-b2 texte brut **gras** été 🙂';
      const rendered = 't4-secret-b2 texte brut gras été 🙂';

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
        dropTextFile(box, 't4-b-garde.txt', 't4 garde'),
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
      const keep = html.attachments[0].id;

      await afterSecondOf(html.createdAt);
      const plain = await postComment(request, bea, card.id, markdown);
      expect(plain.content, 'texte non HTML stocké tel quel').toBe(markdown);
      const gone = await storeFile(request, bea, textContent('t4-b-retire.txt', 't4 retire'));
      await afterSecondOf(plain.createdAt);
      const dropped = await postComment(
        request,
        bea,
        card.id,
        `<p>À retirer t4-secret-b3 ✂️</p><p><a href="${gone.url}">📎 t4-b-retire.txt</a></p>`,
      );
      expect(dropped.attachments.map((a) => a.name)).toEqual(['t4-b-retire.txt']);

      // Relu après rechargement : ordre, Markdown rendu, mention et emoji.
      const before = await gotoCard(page, board.id, card.id);
      expect(before.comments.map((c) => c.id)).toEqual([dropped.id, plain.id, html.id]);
      expect(before).toMatchObject({ attachmentCount: 2, commentCount: 3 });
      await expect(commentArticle(page, plain.id).locator('.bubble')).toHaveText(rendered);
      await expect(commentArticle(page, plain.id).locator('.bubble strong')).toHaveText('gras');
      await expect(commentArticle(page, html.id)).toContainText(`@${eli.name}`);
      await expect(commentArticle(page, html.id)).toContainText('— été 東京 🚀');
      await expect(attachmentNames(page)).toHaveText(['t4-b-retire.txt', 't4-b-garde.txt']);

      // Supprimer un commentaire : son fichier disparaît, celui d'un autre commentaire reste.
      await t4Action(page, 'DELETE', `/api/comments/${dropped.id}`, 204, () =>
        deleteCommentButton(commentArticle(page, dropped.id)).click(),
      );
      await expect(commentArticle(page, dropped.id)).toHaveCount(0);
      await expect(attachmentNames(page)).toHaveText(['t4-b-garde.txt']);
      expect(await attachmentText(request, bea, keep)).toBe('t4 garde');

      // Renommer la pièce jointe d'un commentaire : extension conservée, lien et contenu intacts.
      const renamed = await api<{ name: string }>(
        request,
        bea,
        'PATCH',
        `/api/attachments/${keep}`,
        200,
        { name: 't4-b-renomme' },
      );
      expect(renamed.name, 'extension conservée').toBe('t4-b-renomme.txt');
      const after = await gotoCard(page, board.id, card.id);
      expect(after.comments.map((c) => c.id)).toEqual([plain.id, html.id]);
      expect(after.attachments.map((a) => [a.id, a.name, a.commentId])).toEqual([
        [keep, 't4-b-renomme.txt', html.id],
      ]);
      await expect(attachmentNames(page)).toHaveText(['t4-b-renomme.txt']);
      await expect(commentArticle(page, plain.id).locator('.bubble')).toHaveText(rendered);
      await expect(
        commentArticle(page, html.id).getByRole('link', { name: '📎 t4-b-garde.txt' }),
      ).toHaveAttribute('href', stored.url);
      expect(await attachmentText(request, bea, keep)).toBe('t4 garde');
    },
  );
});
