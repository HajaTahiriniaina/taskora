import { expect, Page } from '@playwright/test';

import {
  confirmDialog,
  createBoardAccount,
  expectT1Upstream,
  expectToast,
  settingsDrawer,
  waitApi,
} from './support/boards';
import {
  activitiesOfType,
  addMember,
  api,
  boardTrash,
  boardWithLists,
  call,
  CardDetailDto,
  cardHeadings,
  cardModal,
  column,
  columnTitles,
  contiguous,
  createCard,
  createCards,
  expectError,
  expectT2Upstream,
  getBoard,
  getCard,
  headings,
  ListDto,
  openBoard,
  openCardByUrl,
  positions,
  reloadBoard,
  test,
} from './support/cards';

// Corbeille douce des cartes et des listes (docs/specs/archives-trash.md §4), tranche T2.

const IN_TRASH = 'Cet élément est dans la corbeille.';
const NOT_IN_TRASH = 'Cet élément n’est pas dans la corbeille.';
const THIRTY_DAYS = 30 * 86_400_000;

/** Ouvre le tiroir sur l'onglet Corbeille et attend son contenu. */
async function openTrash(page: Page, boardId: number) {
  await page.getByRole('button', { name: 'Paramètres du tableau' }).click();
  const trash = waitApi(page, 'GET', `/api/boards/${boardId}/trash`);
  await settingsDrawer(page).getByRole('button', { exact: true, name: 'Corbeille' }).click();
  const response = await trash;
  expect(response.status()).toBe(200);
  expectT2Upstream(response);
}

function drawerRow(page: Page, title: string) {
  return settingsDrawer(page).getByRole('listitem').filter({ hasText: title });
}

test.describe('Corbeille des cartes et des listes', () => {
  test(
    'SC-TRASH-001 — « Supprimer la carte » : confirmation, 204, positions resserrées, 404, corbeille (auteur, 30 jours) ; carte archivée sans décalage',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-001', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Tri']);
      const cards = await createCards(request, alice, lists[0].id, [
        'Alpha',
        'Bravo',
        'Charlie',
        'Rangée',
      ]);
      const [, bravo, , shelved] = cards;

      await openCardByUrl(page, alice, board.id, bravo.id);
      const modal = cardModal(page);
      await modal.getByRole('button', { name: "Plus d'actions" }).click();
      await modal.getByRole('button', { name: 'Supprimer la carte' }).click();
      const dialog = confirmDialog(page, 'Mettre la carte à la corbeille ?');
      await expect(dialog).toContainText('pourra être restaurée pendant 30 jours');
      const deleted = waitApi(page, 'DELETE', `/api/cards/${bravo.id}`);
      await dialog.getByRole('button', { name: 'Mettre à la corbeille' }).click();
      const response = await deleted;

      expect(response.status()).toBe(204);
      expectT2Upstream(response);
      await expectToast(page, 'Carte mise à la corbeille');
      await expect(modal).toHaveCount(0);
      const tri = column(page, 'Tri');
      await expect(cardHeadings(tri)).toHaveText([/Alpha/, /Charlie/, /Rangée/]);
      await reloadBoard(page, board.id);
      await expect(cardHeadings(tri)).toHaveText([/Alpha/, /Charlie/, /Rangée/]);
      expect(await positions(request, alice, lists[0].id)).toEqual(
        contiguous(['Alpha', 'Charlie', 'Rangée']),
      );
      await expectError(await call(request, alice, 'GET', `/api/cards/${bravo.id}`), 404, IN_TRASH);

      const trash = await boardTrash(request, alice, board.id);
      expect(trash.retentionDays).toBe(30);
      expect(trash.cards.map((c) => [c.title, c.deletedBy, c.archived, c.listDeleted])).toEqual([
        ['Bravo', alice.name, false, false],
      ]);
      expect(Date.parse(trash.cards[0].purgeAt) - Date.parse(trash.cards[0].deletedAt)).toBe(
        THIRTY_DAYS,
      );
      await openTrash(page, board.id);
      await expect(drawerRow(page, 'Bravo')).toContainText(`supprimée par ${alice.name}`);
      await expect(drawerRow(page, 'Bravo')).toContainText('30 j restants');

      // Carte archivée mise à la corbeille : aucune position décalée, restaurée aux archives.
      await api(request, alice, 'POST', `/api/cards/${shelved.id}/archive`, 200);
      await api(request, alice, 'DELETE', `/api/cards/${shelved.id}`, 204);
      expect(await positions(request, alice, lists[0].id)).toEqual(
        contiguous(['Alpha', 'Charlie']),
      );
      const restored = await api<CardDetailDto>(
        request,
        alice,
        'POST',
        `/api/trash/cards/${shelved.id}/restore`,
        200,
      );
      expect(restored.position).toBe(-1);
      expect(restored.archivedAt).not.toBeNull();
      expect(await positions(request, alice, lists[0].id)).toEqual(
        contiguous(['Alpha', 'Charlie']),
      );
    },
  );

  test(
    'SC-TRASH-002 — « Supprimer la liste » : confirmation, la liste et ses 10 cartes introuvables sur toutes leurs routes, corbeille avec cardCount 10',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-002', 'Alice');
      const bob = await createBoardAccount(request, 'SC-TRASH-002', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, ['Gardée', 'Condamnée']);
      await addMember(request, alice, board.id, bob);
      const doomed = lists[1];
      const cards = await createCards(
        request,
        alice,
        doomed.id,
        Array.from({ length: 10 }, (_, i) => `Victime ${i + 1}`),
      );

      await openBoard(page, alice, board.id);
      await expect(cardHeadings(column(page, 'Condamnée'))).toHaveCount(10);
      await column(page, 'Condamnée').getByRole('button', { name: 'Actions de la liste' }).click();
      await page.getByRole('button', { name: 'Supprimer la liste' }).click();
      const dialog = confirmDialog(page, 'Mettre la liste à la corbeille ?');
      await expect(dialog).toContainText('« Condamnée » et ses 10 carte(s)');
      const deleted = waitApi(page, 'DELETE', `/api/lists/${doomed.id}`);
      await dialog.getByRole('button', { name: 'Mettre à la corbeille' }).click();
      const response = await deleted;

      expect(response.status()).toBe(204);
      expectT2Upstream(response);
      await expectToast(
        page,
        'Liste mise à la corbeille : Paramètres → Corbeille pour la restaurer',
      );
      await expect(columnTitles(page)).toHaveText(['Gardée']);
      const shell = waitApi(page, 'GET', `/api/boards/${board.id}`);
      await page.reload();
      expectT1Upstream(await shell);
      await expect(columnTitles(page)).toHaveText(['Gardée']);

      const card = `/api/cards/${cards[0].id}`;
      const list = `/api/lists/${doomed.id}`;
      const routes = [
        ['GET', card],
        ['PATCH', card, { title: 'Interdit' }],
        ['DELETE', card],
        ['POST', `${card}/move`, { listId: lists[0].id, position: 0 }],
        ['POST', `${card}/archive`],
        ['POST', `${card}/restore`],
        ['POST', `${card}/assignees`, { userId: bob.user.id }],
        ['GET', `${card}/activity`],
        // Commentaires (board-service) et pièces jointes (attachment-service), vérifiés par call.
        ['POST', `${card}/comments`, { content: '<p>Interdit</p>' }],
        ['GET', `${card}/attachments`],
        ['GET', `${list}/cards`],
        ['POST', `${list}/cards`, { title: 'Interdite' }],
        ['PATCH', list, { title: 'Interdite' }],
        ['POST', `${list}/archive`],
        ['POST', `${list}/restore`],
        ['DELETE', list],
      ] as const;
      for (const [method, url, data] of routes) {
        await expectError(await call(request, bob, method, url, data), 404, IN_TRASH);
      }
      for (const other of cards.slice(1)) {
        await expectError(
          await call(request, alice, 'GET', `/api/cards/${other.id}`),
          404,
          IN_TRASH,
        );
      }

      const trash = await boardTrash(request, alice, board.id);
      expect(trash.lists.map((l) => [l.title, l.cardCount, l.deletedBy])).toEqual([
        ['Condamnée', 10, alice.name],
      ]);
      expect(trash.cards, 'les cartes d’une liste supprimée ne sont pas listées').toEqual([]);
      await openTrash(page, board.id);
      await expect(drawerRow(page, 'Condamnée')).toContainText('10 carte(s)');
      await expect(drawerRow(page, 'Condamnée')).toContainText('30 j restants');
    },
  );

  test(
    'SC-TRASH-003 — onglet Corbeille « Restaurer » une carte : position 4, activité restored ; liste supprimée ou carte hors corbeille refusées',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-003', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Accueil', 'Annexe']);
      const cards = await createCards(request, alice, lists[0].id, [
        'Une',
        'Rescapée',
        'Deux',
        'Trois',
        'Quatre',
      ]);
      const back = cards[1];
      const orphan = await createCard(request, alice, lists[1].id, 'Orpheline');
      await api(request, alice, 'DELETE', `/api/cards/${back.id}`, 204);
      await api(request, alice, 'DELETE', `/api/cards/${orphan.id}`, 204);
      await api(request, alice, 'DELETE', `/api/lists/${lists[1].id}`, 204);

      await openBoard(page, alice, board.id);
      const home = column(page, 'Accueil');
      await expect(cardHeadings(home)).toHaveCount(4);
      await openTrash(page, board.id);
      await expect(drawerRow(page, 'Orpheline')).toContainText('(liste supprimée)');
      await expect(
        drawerRow(page, 'Orpheline').getByRole('button', { name: 'Restaurer' }),
      ).toBeDisabled();
      const restored = waitApi(page, 'POST', `/api/trash/cards/${back.id}/restore`);
      await drawerRow(page, 'Rescapée').getByRole('button', { name: 'Restaurer' }).click();
      const response = await restored;

      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect(await response.json()).toMatchObject({
        archivedAt: null,
        listTitle: 'Accueil',
        position: 4,
      });
      await expectToast(page, '« Rescapée » restaurée dans « Accueil »');
      await expect(drawerRow(page, 'Rescapée')).toHaveCount(0);
      const order = ['Une', 'Deux', 'Trois', 'Quatre', 'Rescapée'];
      await expect(cardHeadings(home)).toHaveText(order.map((t) => new RegExp(t)));
      expect(await positions(request, alice, lists[0].id)).toEqual(contiguous(order));
      expect(await activitiesOfType(request, alice, back.id, 'restored')).toEqual([
        { list: 'Accueil' },
      ]);

      const restore = (id: number) =>
        call(request, alice, 'POST', `/api/trash/cards/${id}/restore`);
      await expectError(await restore(back.id), 404, NOT_IN_TRASH);
      await expectError(await restore(999_999_999), 404, NOT_IN_TRASH);
      await expectError(
        await restore(orphan.id),
        400,
        'La liste « Annexe » est dans la corbeille : restaurez-la d’abord.',
      );
      expect(await positions(request, alice, lists[0].id)).toEqual(contiguous(order));
    },
  );

  test(
    'SC-TRASH-004 — onglet Corbeille « Restaurer » une liste : à droite des listes ouvertes avec ses cartes ; une liste archivée puis supprimée revient aux archives',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-004', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, [
        'Gauche',
        'Revenante',
        'Droite',
        'Dormante',
      ]);
      const [, back, , asleep] = lists;
      const cards = await createCards(request, alice, back.id, ['Première', 'Seconde']);
      await createCard(request, alice, asleep.id, 'Endormie');
      await api(request, alice, 'POST', `/api/lists/${asleep.id}/archive`, 200);
      await api(request, alice, 'DELETE', `/api/lists/${back.id}`, 204);
      await api(request, alice, 'DELETE', `/api/lists/${asleep.id}`, 204);

      await openBoard(page, alice, board.id);
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite']);
      await openTrash(page, board.id);
      const restoreList = async (id: number, title: string) => {
        const restored = waitApi(page, 'POST', `/api/trash/lists/${id}/restore`);
        await drawerRow(page, title).getByRole('button', { name: 'Restaurer' }).click();
        const response = await restored;
        expect(response.status()).toBe(200);
        expectT2Upstream(response);
        return (await response.json()) as ListDto;
      };

      expect(await restoreList(back.id, 'Revenante')).toMatchObject({
        archivedAt: null,
        cardCount: 2,
        position: 3,
      });
      await expectToast(page, 'Liste « Revenante » restaurée à la fin du tableau');
      expect((await restoreList(asleep.id, 'Dormante')).archivedAt).not.toBeNull();
      await expectToast(page, 'Liste « Dormante » restaurée dans les archives');
      await expect(settingsDrawer(page).getByText('La corbeille est vide.')).toBeVisible();
      await settingsDrawer(page).getByRole('button', { name: 'Fermer' }).click();
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite', 'Revenante']);
      await expect(cardHeadings(column(page, 'Revenante'))).toHaveText(headings(cards));
      await reloadBoard(page, board.id);
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite', 'Revenante']);
      await expect(cardHeadings(column(page, 'Revenante'))).toHaveText(headings(cards));
      expect((await getBoard(request, alice, board.id)).lists.map((l) => l.title)).toEqual([
        'Gauche',
        'Droite',
        'Revenante',
      ]);
      const archived = await api<ListDto[]>(
        request,
        alice,
        'GET',
        `/api/boards/${board.id}/archived-lists`,
        200,
      );
      expect(archived.map((l) => [l.title, l.cardCount])).toEqual([['Dormante', 1]]);
      expect((await getCard(request, alice, cards[0].id)).listTitle).toBe('Revenante');
    },
  );
});
