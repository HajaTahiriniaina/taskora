import { expect, Page } from '@playwright/test';

import {
  createBoardAccount,
  expectT1Upstream,
  expectToast,
  settingsDrawer,
  waitApi,
} from './support/boards';
import {
  activities,
  activitiesOfType,
  api,
  boardWithLists,
  call,
  CardDetailDto,
  CardDto,
  cardHeadings,
  cardModal,
  cardTile,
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
  listCards,
  ListDto,
  openBoard,
  openCardByUrl,
  positions,
  reloadBoard,
  test,
} from './support/cards';

// Archives des cartes et des listes (docs/specs/archives-trash.md §3), tranche T2.

interface ArchivedPage {
  hasMore: boolean;
  items: (CardDto & { listTitle: string })[];
  total: number;
}

/** Ouvre le tiroir sur l'onglet Archives (bouton « Cartes archivées » du tableau). */
async function openArchives(page: Page, boardId: number) {
  const cards = waitApi(page, 'GET', `/api/boards/${boardId}/archived`);
  const lists = waitApi(page, 'GET', `/api/boards/${boardId}/archived-lists`);
  await page.getByRole('button', { name: 'Cartes archivées' }).click();
  const response = await cards;
  expect(response.status()).toBe(200);
  expectT2Upstream(response);
  expectT2Upstream(await lists);
  await expect(settingsDrawer(page)).toBeVisible();
  return (await response.json()) as ArchivedPage;
}

function drawerRow(page: Page, title: string) {
  return settingsDrawer(page).getByRole('listitem').filter({ hasText: title });
}

test.describe('Archives', () => {
  test(
    'SC-ARCHIVE-001 — « Archiver la carte » : position -1, la suivante remonte, activité, absente de la colonne et des filtres, présente aux archives',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-001', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Pile']);
      const [, b] = await createCards(request, alice, lists[0].id, ['Alpha', 'Bravo', 'Charlie']);

      await openCardByUrl(page, alice, board.id, b.id);
      await cardModal(page).getByRole('button', { name: "Plus d'actions" }).click();
      const archived = waitApi(page, 'POST', `/api/cards/${b.id}/archive`);
      await cardModal(page).getByRole('button', { name: 'Archiver la carte' }).click();
      const response = await archived;

      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      const detail = (await response.json()) as CardDetailDto;
      expect(detail.position).toBe(-1);
      expect(detail.archivedAt).not.toBeNull();
      await expectToast(page, 'Carte archivée : retrouvez-la dans Paramètres → Archives');
      await expect(cardModal(page)).toContainText('Cette carte est archivée depuis le');
      await cardModal(page).getByRole('button', { exact: true, name: 'Fermer' }).click();
      await expect(cardModal(page)).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}$`));
      const pile = column(page, 'Pile');
      await expect(cardHeadings(pile)).toHaveText([/Alpha/, /Charlie/]);
      await expect(pile.getByTitle('Cartes dans la liste')).toHaveText('2');
      await reloadBoard(page, board.id);
      await expect(cardHeadings(pile)).toHaveText([/Alpha/, /Charlie/]);

      expect(await positions(request, alice, lists[0].id)).toEqual(
        contiguous(['Alpha', 'Charlie']),
      );
      expect((await getBoard(request, alice, board.id)).lists[0].cardCount).toBe(2);
      expect((await listCards(request, alice, lists[0].id, '?q=Bravo')).total).toBe(0);
      expect((await activities(request, alice, b.id))[0].type).toBe('archived');
      const inArchives = await openArchives(page, board.id);
      expect(inArchives.items.map((c) => [c.title, c.listTitle])).toEqual([['Bravo', 'Pile']]);
      await expect(drawerRow(page, 'Bravo')).toBeVisible();
    },
  );

  test(
    'SC-ARCHIVE-003 — onglet Archives « Restaurer » : la carte revient en bas de sa liste (position 4), activité unarchived ; liste archivée refusée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-003', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Chantier']);
      const cards = await createCards(request, alice, lists[0].id, [
        'Une',
        'Revenante',
        'Deux',
        'Trois',
        'Quatre',
      ]);
      const back = cards[1];
      await api(request, alice, 'POST', `/api/cards/${back.id}/archive`, 200);

      await openBoard(page, alice, board.id);
      const chantier = column(page, 'Chantier');
      await expect(cardHeadings(chantier)).toHaveCount(4);
      await openArchives(page, board.id);
      const restored = waitApi(page, 'POST', `/api/cards/${back.id}/restore`);
      await drawerRow(page, 'Revenante').getByRole('button', { name: 'Restaurer' }).click();
      const response = await restored;

      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect(await response.json()).toMatchObject({ archivedAt: null, position: 4 });
      await expectToast(page, '« Revenante » restaurée dans « Chantier »');
      await expect(drawerRow(page, 'Revenante')).toHaveCount(0);
      const order = ['Une', 'Deux', 'Trois', 'Quatre', 'Revenante'];
      await expect(cardHeadings(chantier)).toHaveText(order.map((t) => new RegExp(t)));
      expect(await positions(request, alice, lists[0].id)).toEqual(contiguous(order));
      expect(await activitiesOfType(request, alice, back.id, 'unarchived')).toEqual([
        { list: 'Chantier' },
      ]);

      // Carte non archivée : 200 sans changement (E7).
      const count = (await activities(request, alice, back.id)).length;
      expect(await api(request, alice, 'POST', `/api/cards/${back.id}/restore`, 200)).toMatchObject(
        { position: 4 },
      );
      expect(await activities(request, alice, back.id)).toHaveLength(count);

      // Liste archivée : refus avec le message exact, affiché par l'onglet Archives.
      await api(request, alice, 'POST', `/api/cards/${back.id}/archive`, 200);
      await api(request, alice, 'POST', `/api/lists/${lists[0].id}/archive`, 200);
      const message = 'La liste « Chantier » est archivée : restaurez-la d’abord.';
      // Plus aucune colonne ouverte : seule la coquille est rechargée (aucune requête de cartes).
      const shell = waitApi(page, 'GET', `/api/boards/${board.id}`);
      await page.reload();
      expectT1Upstream(await shell);
      await openArchives(page, board.id);
      const refused = waitApi(page, 'POST', `/api/cards/${back.id}/restore`);
      await drawerRow(page, 'Revenante').getByRole('button', { name: 'Restaurer' }).click();
      const refusal = await refused;
      expectT2Upstream(refusal);
      expect(refusal.status()).toBe(400);
      expect(await refusal.json()).toEqual({ error: message });
      await expectToast(page, message);
      expect((await getCard(request, alice, back.id)).archivedAt).not.toBeNull();
    },
  );

  test(
    'SC-ARCHIVE-005 — « Archiver la liste » puis « Restaurer » : la liste et ses 10 cartes quittent le tableau puis reviennent à droite, dans leur ordre',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-005', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Gauche', 'Milieu', 'Droite']);
      const middle = lists[1];
      const cards = await createCards(
        request,
        alice,
        middle.id,
        Array.from({ length: 10 }, (_, i) => `Pièce ${i + 1}`),
      );
      const url = `/api/lists/${middle.id}`;

      await openBoard(page, alice, board.id);
      await expect(cardHeadings(column(page, 'Milieu'))).toHaveText(headings(cards));
      await column(page, 'Milieu').getByRole('button', { name: 'Actions de la liste' }).click();
      const archived = waitApi(page, 'POST', `${url}/archive`);
      await page.getByRole('button', { name: 'Archiver la liste' }).click();
      const response = await archived;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      const list = (await response.json()) as ListDto;
      expect(list).toMatchObject({ cardCount: 10, title: 'Milieu' });
      expect(list.archivedAt).not.toBeNull();
      await expectToast(
        page,
        'Liste « Milieu » archivée : retrouvez-la dans Paramètres → Archives',
      );
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite']);

      // Archivage répété : 200, date d'origine conservée (E7).
      await expect
        .poll(() => Date.now() - new Date(list.archivedAt!).getTime(), { intervals: [100] })
        .toBeGreaterThan(1_100);
      expect(await api<ListDto>(request, alice, 'POST', `${url}/archive`, 200)).toMatchObject({
        archivedAt: list.archivedAt,
      });
      const archivedLists = await api<ListDto[]>(
        request,
        alice,
        'GET',
        `/api/boards/${board.id}/archived-lists`,
        200,
      );
      expect(archivedLists.map((l) => [l.title, l.cardCount])).toEqual([['Milieu', 10]]);

      await openArchives(page, board.id);
      await expect(drawerRow(page, 'Milieu')).toContainText('10 carte(s)');
      const restored = waitApi(page, 'POST', `${url}/restore`);
      await drawerRow(page, 'Milieu').getByRole('button', { name: 'Restaurer' }).click();
      const restoreResponse = await restored;
      expect(restoreResponse.status()).toBe(200);
      expectT2Upstream(restoreResponse);
      expect(await restoreResponse.json()).toMatchObject({
        archivedAt: null,
        cardCount: 10,
        position: 3,
      });
      await expectToast(page, 'Liste « Milieu » restaurée à la fin du tableau');
      await settingsDrawer(page).getByRole('button', { name: 'Fermer' }).click();
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite', 'Milieu']);
      // Réapparition des cartes sans rechargement : test dédié ci-dessous.
      await reloadBoard(page, board.id);
      await expect(columnTitles(page)).toHaveText(['Gauche', 'Droite', 'Milieu']);
      await expect(cardHeadings(column(page, 'Milieu'))).toHaveText(headings(cards));

      // Restaurer une liste non archivée : 200 sans changement.
      expect(await api(request, alice, 'POST', `${url}/restore`, 200)).toMatchObject({
        archivedAt: null,
        position: 3,
      });
      await expectError(
        await call(request, alice, 'POST', `/api/lists/999999999/restore`),
        404,
        'Ressource introuvable.',
      );
    },
  );

  test(
    'SC-ARCHIVE-005 — liste restaurée depuis l’onglet Archives : ses cartes réapparaissent sur le tableau sans rechargement',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-005', 'Bea');
      const { board, lists } = await boardWithLists(request, alice, ['Fixe', 'Mobile']);
      const cards = await createCards(request, alice, lists[1].id, ['Une', 'Deux', 'Trois']);
      const url = `/api/lists/${lists[1].id}`;

      // Même session, sans rechargement ; enchaînement court, bien avant le rafraîchissement
      // périodique du tableau (30 s) qui finirait par masquer un oubli.
      await openBoard(page, alice, board.id);
      await expect(cardHeadings(column(page, 'Mobile'))).toHaveText(headings(cards));
      await column(page, 'Mobile').getByRole('button', { name: 'Actions de la liste' }).click();
      const archived = waitApi(page, 'POST', `${url}/archive`);
      await page.getByRole('button', { name: 'Archiver la liste' }).click();
      expectT2Upstream(await archived);
      await openArchives(page, board.id);
      const restored = waitApi(page, 'POST', `${url}/restore`);
      await drawerRow(page, 'Mobile').getByRole('button', { name: 'Restaurer' }).click();
      expectT2Upstream(await restored);
      await settingsDrawer(page).getByRole('button', { name: 'Fermer' }).click();

      await expect(column(page, 'Mobile').getByTitle('Cartes dans la liste')).toHaveText('3');
      await expect(cardHeadings(column(page, 'Mobile'))).toHaveText(headings(cards));
    },
  );

  test(
    'SC-ARCHIVE-005 — limite : archivage d’une liste sans réponse du serveur : la liste et ses cartes sont réaffichées sans rechargement',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-005', 'Carla');
      const { board, lists } = await boardWithLists(request, alice, ['Gauche', 'Milieu', 'Droite']);
      const middle = lists[1];
      const cards = await createCards(request, alice, middle.id, ['Une', 'Deux', 'Trois']);
      const url = `/api/lists/${middle.id}/archive`;

      await openBoard(page, alice, board.id);
      await expect(cardHeadings(column(page, 'Milieu'))).toHaveText(headings(cards));
      // Requête coupée avant le serveur : aucune réponse fabriquée, la liste reste ouverte.
      await page.route(`**${url}`, (route) => route.abort('failed'));
      const failed = page.waitForEvent('requestfailed', (r) => new URL(r.url()).pathname === url);
      // Cartes redemandées bien avant le rafraîchissement périodique (30 s), qui masquerait
      // un oubli.
      const again = page.waitForResponse(
        (r) => {
          const requested = new URL(r.url());
          return (
            requested.pathname === `/api/boards/${board.id}/cards` &&
            (requested.searchParams.get('lists') ?? '').split(',').includes(String(middle.id))
          );
        },
        { timeout: 10_000 },
      );
      await column(page, 'Milieu').getByRole('button', { name: 'Actions de la liste' }).click();
      await page.getByRole('button', { name: 'Archiver la liste' }).click();
      await failed;
      const response = await again;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);

      await expect(columnTitles(page)).toHaveText(['Gauche', 'Milieu', 'Droite']);
      await expect(column(page, 'Milieu').getByTitle('Cartes dans la liste')).toHaveText('3');
      await expect(cardHeadings(column(page, 'Milieu'))).toHaveText(headings(cards));
      await expectToast(page, 'Une erreur est survenue.');
      expect((await getBoard(request, alice, board.id)).lists.map((l) => l.title)).toEqual([
        'Gauche',
        'Milieu',
        'Droite',
      ]);
    },
  );

  test(
    'SC-ARCHIVE-006 — recherche dans les archives (titre, #12, 12) et pagination 30 / 30 / 10 ; corbeille et liste supprimée exclues',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ARCHIVE-006', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Dossiers', 'Condamnée']);
      // Titres sans chiffre : « 12 » ne désigne que la carte numéro 12.
      const letters = (i: number) => String.fromCharCode(65 + Math.floor(i / 26), 65 + (i % 26));
      const titles = Array.from({ length: 70 }, (_, i) =>
        i === 11 ? 'Paiement' : `Dossier ${letters(i)}`,
      );
      const cards = await createCards(request, alice, lists[0].id, titles);
      expect(cards[11].number).toBe(12);
      const trashed = await createCard(request, alice, lists[0].id, 'Paiement jeté');
      const doomed = await createCard(request, alice, lists[1].id, 'Paiement condamné');
      for (const card of [...cards, trashed, doomed])
        await api(request, alice, 'POST', `/api/cards/${card.id}/archive`, 200);
      await api(request, alice, 'DELETE', `/api/cards/${trashed.id}`, 204);
      await api(request, alice, 'DELETE', `/api/lists/${lists[1].id}`, 204);
      const newestFirst = headings([...cards].reverse());
      const read = (query: string) =>
        api<ArchivedPage>(request, alice, 'GET', `/api/boards/${board.id}/archived${query}`, 200);

      await openBoard(page, alice, board.id);
      const first = await openArchives(page, board.id);
      expect([first.items.length, first.total, first.hasMore]).toEqual([30, 70, true]);
      const drawer = settingsDrawer(page);
      const rows = drawer.getByRole('listitem');
      await expect(drawer.getByText('70 carte(s) archivée(s)')).toBeVisible();
      await expect(rows).toHaveCount(30);
      for (const [offset, shown, hasMore] of [
        [30, 60, true],
        [60, 70, false],
      ] as const) {
        const more = waitApi(page, 'GET', `/api/boards/${board.id}/archived`);
        await drawer.getByRole('button', { name: 'Afficher plus' }).click();
        const response = await more;
        expectT2Upstream(response);
        expect(new URL(response.url()).searchParams.get('offset')).toBe(String(offset));
        expect(await response.json()).toMatchObject({ hasMore, total: 70 });
        await expect(rows).toHaveCount(shown);
      }
      await expect(drawer.getByRole('button', { name: 'Afficher plus' })).toHaveCount(0);
      await expect(drawer.locator('.arch-title')).toHaveText(newestFirst);

      const search = drawer.getByRole('textbox', { name: 'Rechercher dans les archives' });
      for (const q of ['paie', '#12', '12']) {
        const found = page.waitForResponse((r) => {
          const url = new URL(r.url());
          return (
            url.pathname === `/api/boards/${board.id}/archived` && url.searchParams.get('q') === q
          );
        });
        await search.fill(q);
        const response = await found;
        expectT2Upstream(response);
        expect(
          ((await response.json()) as ArchivedPage).items.map((c) => c.title),
          q,
        ).toEqual(['Paiement']);
        await expect(drawer.locator('.arch-title'), q).toHaveText(['#12 Paiement']);
        const cleared = waitApi(page, 'GET', `/api/boards/${board.id}/archived`);
        await search.fill('');
        expectT2Upstream(await cleared);
        await expect(rows).toHaveCount(30);
      }

      const pages = [await read('?offset=0'), await read('?offset=30'), await read('?offset=60')];
      expect(pages.map((p) => p.items.length)).toEqual([30, 30, 10]);
      expect(pages.flatMap((p) => p.items.map((c) => c.id))).toEqual(
        cards.map((c) => c.id).reverse(),
      );
      expect((await read('?offset=-5')).items.map((c) => c.id)).toEqual(
        pages[0].items.map((c) => c.id),
      );
      await expect(cardTile(page, 'Paiement')).toHaveCount(0);
    },
  );
});
