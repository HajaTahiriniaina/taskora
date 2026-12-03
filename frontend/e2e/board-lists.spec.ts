import { expect, Page } from '@playwright/test';

import {
  apiCreateBoard,
  createBoardAccount,
  DEFAULT_LISTS,
  suffix,
  waitApi,
} from './support/boards';
import {
  api,
  boardWithLists,
  call,
  cardHeadings,
  column,
  columns,
  columnTitles,
  createCard,
  createCards,
  createList,
  dragAndDrop,
  expectError,
  expectT2Upstream,
  getBoard,
  headings,
  listCards,
  ListDto,
  nextFrames,
  openBoard,
  reloadBoard,
  test,
  UpstreamLog,
} from './support/cards';

// Listes (colonnes) de la page Tableau : docs/specs/lists.md, tranche T2 (ordre de travail §8).

const TITLE_REQUIRED = 'Le champ "title" est obligatoire.';

test.describe('Listes du tableau', () => {
  test(
    'SC-LIST-001 — « Ajouter une liste » : 201, position après toutes les listes (archivées comprises), cardCount 0 ; limites titre et tableau vide',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-LIST-001', 'Alice');
      const board = await apiCreateBoard(request, alice, { title: `E2E Listes ${suffix()}` });
      const old = await createList(request, alice, board.id, 'Ancienne');
      expect(old.position).toBe(4);
      await api(request, alice, 'POST', `/api/lists/${old.id}/archive`, 200);

      await openBoard(page, alice, board.id);
      await page.getByRole('button', { name: 'Ajouter une liste' }).click();
      await page.getByPlaceholder('Nom de la liste…').fill('Bloqué');
      const created = waitApi(page, 'POST', `/api/boards/${board.id}/lists`);
      await page.getByRole('button', { name: 'Ajouter la liste' }).click();
      const response = await created;

      expect(response.status()).toBe(201);
      expectT2Upstream(response);
      expect(await response.json()).toEqual({
        archivedAt: null,
        cardCount: 0,
        color: null,
        id: expect.any(Number),
        position: 5,
        title: 'Bloqué',
      });
      await expect(columnTitles(page)).toHaveText([...DEFAULT_LISTS, 'Bloqué']);
      await reloadBoard(page, board.id);
      await expect(columnTitles(page)).toHaveText([...DEFAULT_LISTS, 'Bloqué']);

      const url = `/api/boards/${board.id}/lists`;
      await expectError(
        await call(request, alice, 'POST', url, { title: '   ' }),
        400,
        TITLE_REQUIRED,
      );
      const long = await createList(request, alice, board.id, 'é'.repeat(200));
      expect(long.title).toBe('é'.repeat(160));
      const { lists } = await boardWithLists(request, alice, ['Première']);
      expect(lists[0].position, 'tableau sans liste : position 0').toBe(0);
    },
  );

  test(
    'SC-LIST-002 — menu de liste : renommer et colorer, cardCount exact, valeurs persistées ; couleur vide → null, titre vide refusé',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-LIST-002', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À tester']);
      await createCards(request, alice, lists[0].id, ['Première', 'Deuxième']);
      const url = `/api/lists/${lists[0].id}`;

      await openBoard(page, alice, board.id);
      const menu = () =>
        column(page, 'En test').getByRole('button', { name: 'Actions de la liste' });
      await column(page, 'À tester').getByRole('button', { name: 'Actions de la liste' }).click();
      await page.getByRole('button', { name: 'Renommer' }).click();
      const input = columns(page).getByRole('textbox');
      await input.fill('En test');
      const renamed = waitApi(page, 'PATCH', url);
      await input.press('Enter');
      const renameResponse = await renamed;
      expect(renameResponse.status()).toBe(200);
      expectT2Upstream(renameResponse);
      expect(await renameResponse.json()).toMatchObject({ cardCount: 2, title: 'En test' });

      await menu().click();
      const colored = waitApi(page, 'PATCH', url);
      await page.getByRole('button', { name: '#22c55e' }).click();
      const colorResponse = await colored;
      expect(colorResponse.status()).toBe(200);
      expectT2Upstream(colorResponse);
      expect(await colorResponse.json()).toMatchObject({
        cardCount: 2,
        color: '#22c55e',
        title: 'En test',
      });

      await reloadBoard(page, board.id);
      await expect(columnTitles(page)).toHaveText(['En test']);
      await menu().click();
      await expect(page.getByRole('button', { name: '#22c55e' })).toHaveClass(/\bsel\b/);
      const cleared = waitApi(page, 'PATCH', url);
      await page.getByRole('button', { exact: true, name: 'Aucune' }).click();
      const clearResponse = await cleared;
      expectT2Upstream(clearResponse);
      expect(await clearResponse.json()).toMatchObject({ color: null });

      await api(request, alice, 'PATCH', url, 200, { color: '#ef4444' });
      expect(await api(request, alice, 'PATCH', url, 200, { color: '' })).toMatchObject({
        color: null,
      });
      await expectError(
        await call(request, alice, 'PATCH', url, { title: '' }),
        400,
        TITLE_REQUIRED,
      );
      expect((await getBoard(request, alice, board.id)).lists[0]).toMatchObject({
        color: null,
        title: 'En test',
      });
    },
  );

  test(
    'SC-LIST-003 — glisser-déposer d’une colonne : ordre envoyé complet, persistant après rechargement ; ids étrangers, inconnus ou archivés ignorés',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-LIST-003', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, [
        'Liste A',
        'Liste B',
        'Liste C',
      ]);
      const [a, b, c] = lists;
      await openBoard(page, alice, board.id);
      await expect(columnTitles(page)).toHaveText(['Liste A', 'Liste B', 'Liste C']);

      const reordered = waitApi(page, 'POST', `/api/boards/${board.id}/lists/reorder`);
      await dragAndDrop(
        page,
        column(page, 'Liste C').getByTitle('Cartes dans la liste'),
        column(page, 'Liste A'),
        { x: 0.3, y: 0.03 },
      );
      const response = await reordered;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect(response.request().postDataJSON()).toEqual({ ids: [c.id, a.id, b.id] });
      expect(await response.json()).toEqual({ ok: true });
      await expect(columnTitles(page)).toHaveText(['Liste C', 'Liste A', 'Liste B']);

      await reloadBoard(page, board.id);
      await expect(columnTitles(page)).toHaveText(['Liste C', 'Liste A', 'Liste B']);
      const order = async () =>
        (await getBoard(request, alice, board.id)).lists.map((l) => [l.title, l.position]);
      expect(await order()).toEqual([
        ['Liste C', 0],
        ['Liste A', 1],
        ['Liste B', 2],
      ]);

      // Limites : liste d'un autre tableau, id inconnu et liste archivée ignorés (E29 : ils
      // occupent leur indice).
      const other = await boardWithLists(request, alice, ['Étrangère 1', 'Étrangère 2']);
      const archived = await createList(request, alice, board.id, 'Rangée');
      await api(request, alice, 'POST', `/api/lists/${archived.id}/archive`, 200);
      await api(request, alice, 'POST', `/api/boards/${board.id}/lists/reorder`, 200, {
        ids: [b.id, other.lists[1].id, a.id, 999_999_999, c.id, archived.id],
      });
      expect(await order()).toEqual([
        ['Liste B', 0],
        ['Liste A', 2],
        ['Liste C', 4],
      ]);
      expect(
        (await getBoard(request, alice, other.board.id)).lists.map((l) => [l.title, l.position]),
        'aucune écriture sur un autre tableau',
      ).toEqual([
        ['Étrangère 1', 0],
        ['Étrangère 2', 1],
      ]);
    },
  );

  test(
    'SC-LIST-005 — pagination par 30 : 75 cartes ouvertes (3 archivées, 2 à la corbeille), défilement infini à 400 px de la fin, limites offset et limit',
    { tag: '@board' },
    async ({ page, request, upstreams }) => {
      const alice = await createBoardAccount(request, 'SC-LIST-005', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Grosse', 'Immense']);
      const [big, huge] = lists;
      const all = await createCards(
        request,
        alice,
        big.id,
        Array.from({ length: 80 }, (_, i) => `Carte ${i + 1}`),
      );
      const archived = [all[9], all[39], all[69]];
      const trashed = [all[19], all[49]];
      for (const card of archived)
        await api(request, alice, 'POST', `/api/cards/${card.id}/archive`, 200);
      for (const card of trashed) await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);
      const hidden = new Set([...archived, ...trashed].map((c) => c.id));
      const open = all.filter((c) => !hidden.has(c.id));
      expect(open).toHaveLength(75);

      const read = (query: string) => listCards(request, alice, big.id, query);
      const pages = [await read('?offset=0'), await read('?offset=30'), await read('?offset=60')];
      expect(pages.map((p) => [p.items.length, p.total, p.offset, p.hasMore])).toEqual([
        [30, 75, 0, true],
        [30, 75, 30, true],
        [15, 75, 60, false],
      ]);
      const items = pages.flatMap((p) => p.items);
      expect(items.map((c) => c.id)).toEqual(open.map((c) => c.id));
      expect(items.map((c) => c.position)).toEqual(open.map((_, i) => i));
      expect((await read('?limit=0')).items).toHaveLength(1);
      expect((await read('?limit=-4')).items).toHaveLength(1);
      expect((await read('?offset=-5')).items[0].id).toBe(open[0].id);
      expect(await read('?offset=500')).toMatchObject({ hasMore: false, items: [], total: 75 });
      await createCards(
        request,
        alice,
        huge.id,
        Array.from({ length: 201 }, (_, i) => `Masse ${i + 1}`),
      );
      const capped = await listCards(request, alice, huge.id, '?limit=500');
      expect([capped.items.length, capped.total, capped.hasMore]).toEqual([200, 201, true]);

      await openBoard(page, alice, board.id);
      const cards = column(page, 'Grosse');
      const scroller = cards.locator('.cards');
      await expect(cardHeadings(cards)).toHaveText(headings(open.slice(0, 30)));
      const listPath = new RegExp(`^/api/lists/${big.id}/cards$`);
      const scrollToEnd = (remaining: number) =>
        scroller.evaluate((el, r) => {
          el.scrollTop = el.scrollHeight - el.clientHeight - r;
        }, remaining);

      // À plus de 400 px de la fin : aucune page suivante demandée.
      await scrollToEnd(700);
      await nextFrames(page);
      expect(upstreams.matching('GET', listPath)).toHaveLength(0);

      for (const [offset, shown, hasMore] of [
        [30, 60, true],
        [60, 75, false],
      ] as const) {
        const next = waitApi(page, 'GET', `/api/lists/${big.id}/cards`);
        // La sentinelle est encore sous le bord visible : le préchargement la déclenche.
        await scrollToEnd(300);
        const response = await next;
        expectT2Upstream(response);
        const query = new URL(response.url()).searchParams;
        expect([query.get('offset'), query.get('limit')]).toEqual([String(offset), '30']);
        expect(await response.json()).toMatchObject({ hasMore, offset, total: 75 });
        await expect(cardHeadings(cards)).toHaveText(headings(open.slice(0, shown)));
      }
      await expect(cards.getByRole('button', { name: /Charger plus/ })).toHaveCount(0);
      expect(upstreams.matching('GET', listPath)).toHaveLength(2);
    },
  );

  test(
    'SC-LIST-006 — premières pages groupées : colonnes révélées ensemble en une seule requête, ni liste archivée ni liste étrangère, 20 listes au plus',
    { tag: '@board' },
    async ({ page, request, upstreams }) => {
      const alice = await createBoardAccount(request, 'SC-LIST-006', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, [
        'Une',
        'Deux',
        'Rangée',
        'Quatre',
      ]);
      for (const list of lists) await createCard(request, alice, list.id, `Dans ${list.title}`);
      await api(request, alice, 'POST', `/api/lists/${lists[2].id}/archive`, 200);
      const foreign = await boardWithLists(request, alice, ['Étrangère']);
      await createCard(request, alice, foreign.lists[0].id, 'Secrète');
      const open = [lists[0], lists[1], lists[3]];

      await openBoard(page, alice, board.id);
      for (const list of open)
        await expect(cardHeadings(column(page, list.title))).toHaveText([
          new RegExp(`Dans ${list.title}`),
        ]);
      const batches = upstreams.matching('GET', new RegExp(`^/api/boards/${board.id}/cards$`));
      expect(batches, 'une seule requête groupée').toHaveLength(1);
      expect(batches[0].searchParams.get('lists')).toBe(open.map((l) => l.id).join(','));
      expect(batches[0].searchParams.get('limit')).toBe('30');
      expect(upstreams.matching('GET', /^\/api\/lists\/\d+\/cards$/)).toHaveLength(0);

      type Pages = Record<string, { items: { title: string }[]; total: number }>;
      const grouped = (query: string) =>
        api<Pages>(request, alice, 'GET', `/api/boards/${board.id}/cards?${query}`, 200);
      const ids = [lists[0].id, lists[1].id, lists[2].id, foreign.lists[0].id];
      const result = await grouped(`lists=${ids.join(',')}&limit=30`);
      expect(Object.keys(result).sort()).toEqual([String(lists[0].id), String(lists[1].id)].sort());
      expect(JSON.stringify(result)).not.toContain('Secrète');
      expect(Object.keys(await grouped(`lists=abc,${lists[0].id},x`))).toEqual([
        String(lists[0].id),
      ]);
      const empty = await call(request, alice, 'GET', `/api/boards/${board.id}/cards?lists=`);
      expect(empty.status()).toBe(200);
      // `{}` au contrat ; PHP encode un tableau associatif vide en `[]` : aucune page dans les deux.
      expect(Object.keys((await empty.json()) as object)).toEqual([]);

      const many = await boardWithLists(
        request,
        alice,
        Array.from({ length: 22 }, (_, i) => `L${i + 1}`),
      );
      const capped = await api<Pages>(
        request,
        alice,
        'GET',
        `/api/boards/${many.board.id}/cards?lists=${many.lists.map((l) => l.id).join(',')}`,
        200,
      );
      expect(
        Object.keys(capped)
          .map(Number)
          .sort((x, y) => x - y),
      ).toEqual(many.lists.slice(0, 20).map((l) => l.id));
    },
  );

  test(
    'SC-LIST-009 — 300 colonnes : colonnes visibles ± 3 seules dans le DOM, cartes chargées à l’approche, libérées au-delà de 15 colonnes puis rechargées',
    { tag: '@board' },
    async ({ page, request, upstreams }) => {
      // Mesuré à 12 s (pile locale, 2 workers) : 300 listes et 600 cartes créées par l'API.
      test.setTimeout(60_000);
      const alice = await createBoardAccount(request, 'SC-LIST-009', 'Alice');
      const titles = Array.from({ length: 300 }, (_, i) => `Col ${String(i + 1).padStart(3, '0')}`);
      const { board, lists } = await boardWithLists(request, alice, titles);
      // 30 cartes (une page, la densité de 9 000 cartes sur 300 colonnes) dans les colonnes
      // que le parcours affiche : début du tableau et alentours de la 150e.
      for (const list of [...lists.slice(0, 8), ...lists.slice(146, 158)]) {
        await createCards(
          request,
          alice,
          list.id,
          Array.from({ length: 30 }, (_, i) => `${list.title} carte ${i + 1}`),
        );
      }
      const batchPath = new RegExp(`^/api/boards/${board.id}/cards$`);
      const requested = (from = 0) =>
        upstreams
          .matching('GET', batchPath)
          .slice(from)
          .map((url) => url.searchParams.get('lists')!.split(',').map(Number));

      await openBoard(page, alice, board.id);
      const first = column(page, 'Col 001');
      await expect(first.locator('tk-card-item')).toHaveCount(30);

      const initial = await measure(page);
      expect(initial.rendered, 'colonnes visibles ± 3').toBeLessThanOrEqual(initial.visible + 3);
      expect(initial.nodes, 'nœuds du DOM (≈ 4 000)').toBeLessThanOrEqual(MAX_NODES);
      expect(requested(), 'une requête groupée à l’ouverture').toHaveLength(1);
      expect(requested()[0]).toEqual(lists.slice(0, initial.rendered).map((l) => l.id));
      expect(requested()[0].length).toBeLessThanOrEqual(20);

      // Saut vers la 150e colonne : seules la destination et ses voisines sont demandées.
      let seen = requested().length;
      await jumpTo(page, upstreams, batchPath, 'Col 150', lists[149]);
      await expect(column(page, 'Col 150').locator('tk-card-item')).toHaveCount(30);
      await expect(column(page, 'Col 001')).toHaveCount(0);
      const middle = await measure(page);
      expect(middle.rendered).toBeLessThanOrEqual(middle.visible + 6);
      expect(middle.nodes, 'nœuds du DOM (≈ 4 000)').toBeLessThanOrEqual(MAX_NODES);
      const flown = new Set(lists.slice(initial.rendered, 140).map((l) => l.id));
      expect(
        requested(seen)
          .flat()
          .filter((id) => flown.has(id)),
        'colonnes survolées non chargées',
      ).toEqual([]);
      expect(requested().flat()).not.toContain(lists[299].id);

      // Retour au début : colonnes éloignées de plus de 15 colonnes, libérées puis rechargées.
      seen = requested().length;
      await jumpTo(page, upstreams, batchPath, 'Col 001', lists[0]);
      await expect(column(page, 'Col 001').locator('tk-card-item')).toHaveCount(30);
      expect(requested(seen).flat()).toContain(lists[0].id);

      // Court aller-retour (moins de 15 colonnes) : les cartes sont conservées en mémoire.
      seen = requested().length;
      await jumpTo(page, upstreams, batchPath, 'Col 014', lists[13]);
      await expect(column(page, 'Col 014')).toBeVisible();
      await expect(column(page, 'Col 001')).toHaveCount(0);
      await jumpTo(page, upstreams, batchPath, 'Col 001', null);
      await expect(column(page, 'Col 001').locator('tk-card-item')).toHaveCount(30);
      expect(
        requested(seen)
          .flat()
          .filter((id) => id === lists[0].id),
        'colonne proche non rechargée',
      ).toEqual([]);
      await expect(page.getByTitle('Aller à une colonne')).toContainText('/ 300');
    },
  );
});

/** « ≈ 4 000 nœuds au plus » (SC-LIST-009) : marge de 10 %. */
const MAX_NODES = 4_400;

/** Colonnes rendues, colonnes visibles (arrondi supérieur, partielle comprise) et nœuds du DOM. */
async function measure(page: Page) {
  return page.evaluate(() => {
    const canvas = document.querySelector<HTMLElement>('.canvas')!;
    const lists = document.querySelectorAll<HTMLElement>('section.list');
    const step =
      lists.length > 1 ? lists[1].offsetLeft - lists[0].offsetLeft : lists[0].offsetWidth;
    return {
      nodes: document.getElementsByTagName('*').length,
      rendered: lists.length,
      visible: Math.ceil(canvas.clientWidth / step) + 1,
    };
  });
}

/** Saut par le sélecteur ; si `expected` est donné, attend la requête groupée qui la contient. */
async function jumpTo(
  page: Page,
  upstreams: UpstreamLog,
  batchPath: RegExp,
  title: string,
  expected: ListDto | null,
) {
  const before = upstreams.matching('GET', batchPath).length;
  await page.getByTitle('Aller à une colonne').click();
  await page.getByPlaceholder('Aller à la colonne…').fill(title);
  await page.getByPlaceholder('Aller à la colonne…').press('Enter');
  if (expected) {
    await expect
      .poll(() =>
        upstreams
          .matching('GET', batchPath)
          .slice(before)
          .some((url) => url.searchParams.get('lists')!.split(',').includes(String(expected.id))),
      )
      .toBe(true);
  }
}
