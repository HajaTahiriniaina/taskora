import { APIRequestContext, expect, Locator, Page } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { createBoardAccount, suffix } from './support/boards';
import {
  addMember,
  api,
  boardWithLists,
  CardDto,
  cardHeadings,
  column,
  createCard,
  expectT2Upstream,
  listCards,
  openBoard,
  patchCard,
  test,
} from './support/cards';

// Filtres côté serveur et panneau « Filtre » (docs/specs/cards.md §6), tranche T2.

const HOUR = 3_600_000;
const inHours = (hours: number) => new Date(Date.now() + hours * HOUR).toISOString();

type Pages = Record<string, { items: CardDto[]; total: number }>;

/** Titres renvoyés par le chargement groupé filtré, toutes listes demandées, triés. */
async function filtered(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  listIds: number[],
  query: Record<string, string>,
) {
  const params = new URLSearchParams({ lists: listIds.join(','), ...query });
  const pages = await api<Pages>(
    request,
    account,
    'GET',
    `/api/boards/${boardId}/cards?${params}`,
    200,
  );
  return Object.values(pages)
    .flatMap((p) => p.items.map((c) => c.title))
    .sort();
}

async function openFilters(page: Page): Promise<Locator> {
  await page.getByRole('button', { name: 'Filtrer' }).first().click();
  const panel = page.getByRole('dialog', { name: 'Filtrer les cartes' });
  await expect(panel).toBeVisible();
  return panel;
}

/** Attend le chargement groupé portant exactement ces paramètres de filtre. */
function filterRequest(page: Page, boardId: number, expected: Record<string, string>) {
  return page.waitForResponse((response) => {
    const url = new URL(response.url());
    if (url.pathname !== `/api/boards/${boardId}/cards`) return false;
    const actual = Object.fromEntries(url.searchParams);
    delete actual['lists'];
    delete actual['limit'];
    return (
      Object.keys(actual).length === Object.keys(expected).length &&
      Object.entries(expected).every(
        ([key, value]) => actual[key]?.split(',').sort().join() === value.split(',').sort().join(),
      )
    );
  });
}

/** Colonne filtrée : exactement ces cartes (dans l'ordre) et le compteur correspondant. */
async function expectColumn(page: Page, list: string, titles: string[]) {
  const target = column(page, list);
  await expect(cardHeadings(target)).toHaveText(titles.map((t) => new RegExp(`#\\d+ ${t}\\s*$`)));
  await expect(target.getByTitle('Cartes correspondant aux filtres')).toHaveText(
    String(titles.length),
  );
}

test.describe('Filtres des cartes', () => {
  test(
    'SC-CARD-023 — mot-clé du panneau Filtre : titre, étiquette, champ personnalisé, assigné, numéro ; %, _ littéraux, 100 caractères, archivées et corbeille exclues',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-023', 'Alice');
      const paul = await createBoardAccount(request, 'SC-CARD-023', 'Paul');
      const { board, lists } = await boardWithLists(request, alice, ['Première', 'Seconde']);
      const [one, two] = lists;
      await addMember(request, alice, board.id, paul);
      const label = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/labels`,
        201,
        { name: 'paiement' },
      );
      const field = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/custom-fields`,
        201,
        { name: 'Référence', type: 'text' },
      );
      const long = 'z'.repeat(100);
      const titles = [
        'Paiement reçu',
        'Facture',
        'Contrat',
        'Livraison',
        'Rien',
        'Remise % totale',
        'Code a_b',
        long,
        'Neuvième',
        'Dixième',
        'Onzième',
        'Cible numérotée',
        'Paiement archivé',
        'Paiement jeté',
      ];
      const cards: CardDto[] = [];
      for (const [i, title] of titles.entries())
        cards.push(await createCard(request, alice, i < 6 ? one.id : two.id, title));
      const by = (title: string) => cards.find((c) => c.title === title)!;
      expect(by('Cible numérotée').number).toBe(12);
      await patchCard(request, alice, by('Facture').id, { labelIds: [label.id] });
      await api(
        request,
        alice,
        'PUT',
        `/api/cards/${by('Contrat').id}/custom-fields/${field.id}`,
        200,
        {
          value: 'paiement-v2',
        },
      );
      await api(request, alice, 'POST', `/api/cards/${by('Livraison').id}/assignees`, 200, {
        userId: paul.user.id,
      });
      await api(request, alice, 'POST', `/api/cards/${by('Paiement archivé').id}/archive`, 200);
      await api(request, alice, 'DELETE', `/api/cards/${by('Paiement jeté').id}`, 204);
      const search = (q: string) => filtered(request, alice, board.id, [one.id, two.id], { q });
      const matches = ['Contrat', 'Facture', 'Paiement reçu'];

      await openBoard(page, alice, board.id);
      const panel = await openFilters(page);
      const keyword = panel.getByPlaceholder('Saisissez un mot-clé…');
      const found = filterRequest(page, board.id, { q: 'paiement' });
      await keyword.fill('paiement');
      const response = await found;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      await expectColumn(
        page,
        'Première',
        matches.slice().sort((a, b) => titles.indexOf(a) - titles.indexOf(b)),
      );
      await expectColumn(page, 'Seconde', []);
      await expect(column(page, 'Seconde')).toContainText('Aucune carte ne correspond');

      const number = filterRequest(page, board.id, { q: '#12' });
      await keyword.fill('#12');
      expectT2Upstream(await number);
      await expectColumn(page, 'Seconde', ['Cible numérotée']);
      await expectColumn(page, 'Première', []);

      // Insensible à la casse (collation SQL) pour le titre et l'étiquette ; les valeurs de champs
      // sont comparées sur le texte JSON stocké (colonne utf8mb4_bin, contrat FilterQ, parité
      // Symfony de SC-CARD-040) : sensibles à la casse sur les deux amonts.
      expect(await search('PAIEMENT')).toEqual(['Facture', 'Paiement reçu']);
      expect(await search('#12')).toEqual(['Cible numérotée']);
      // « 12 » : la carte #12, et toute carte contenant « 12 » dans un texte (e-mail d'assigné…).
      const twelve = await search('12');
      expect(twelve).toContain('Cible numérotée');
      expect(twelve).not.toContain('Rien');
      expect(await search(paul.name)).toEqual(['Livraison']);
      expect(await search(paul.email)).toEqual(['Livraison']);
      expect(await search('%')).toEqual(['Remise % totale']);
      expect(await search('_')).toEqual(['Code a_b']);
      expect(await search(`${long}${'y'.repeat(200)}`), 'q tronqué à 100').toEqual([long]);
      expect(await search(`' OR '1'='1`), 'aucune injection').toEqual([]);
      expect((await listCards(request, alice, two.id, '?q=paiement')).total).toBe(0);
    },
  );

  test(
    'SC-CARD-024 — combinaison « moi ou sans membre, étiquette, non terminée, en retard ou dans les 24 h » : panneau Filtre identique à l’oracle en mémoire',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-024', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-024', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, ['Paires', 'Impaires']);
      await addMember(request, alice, board.id, bob);
      const label = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/labels`,
        201,
        { name: 'Retenue' },
      );
      // Décalages assez larges pour que l'écart E31 (1 à 2 h sur Symfony) ne change aucun groupe.
      const dues = [
        { due: 'overdue', hours: -72 },
        { due: 'day', hours: 8 },
        { due: 'week', hours: 96 },
        { due: 'none', hours: null },
      ] as const;
      const combos = (['moi', 'bob', 'personne'] as const).flatMap((member) =>
        [true, false].flatMap((labelled) =>
          [true, false].flatMap((completed) =>
            dues.map((d) => ({ completed, due: d.due, hours: d.hours, labelled, member })),
          ),
        ),
      );
      expect(combos).toHaveLength(48);
      const cards: ((typeof combos)[number] & { list: number; title: string })[] = [];
      for (const [i, combo] of combos.entries()) {
        const title = [
          combo.member,
          combo.labelled ? 'étiquetée' : 'nue',
          combo.completed ? 'finie' : 'ouverte',
          combo.due,
        ].join(' ');
        const list = i % 2;
        const card = await createCard(request, alice, lists[list].id, title);
        if (combo.member !== 'personne') {
          await api(request, alice, 'POST', `/api/cards/${card.id}/assignees`, 200, {
            userId: combo.member === 'moi' ? alice.user.id : bob.user.id,
          });
        }
        const data: Record<string, unknown> = {};
        if (combo.labelled) data['labelIds'] = [label.id];
        if (combo.completed) data['completed'] = true;
        if (combo.hours !== null) data['dueDate'] = inHours(combo.hours);
        if (Object.keys(data).length) await patchCard(request, alice, card.id, data);
        cards.push({ ...combo, list, title });
      }
      const oracle = cards.filter(
        (c) =>
          (c.member === 'moi' || c.member === 'personne') &&
          c.labelled &&
          !c.completed &&
          (c.due === 'overdue' || c.due === 'day'),
      );
      expect(oracle).toHaveLength(4);
      const query = {
        due: 'overdue,day',
        labels: String(label.id),
        mine: '1',
        noMember: '1',
        status: 'open',
      };

      await openBoard(page, alice, board.id);
      const panel = await openFilters(page);
      const final = filterRequest(page, board.id, query);
      await panel.getByRole('checkbox', { name: 'Aucun membre' }).check();
      await panel.getByRole('checkbox', { name: /Cartes qui me sont attribuées/ }).check();
      await panel.getByRole('checkbox', { name: 'Retenue' }).check();
      await panel.getByRole('checkbox', { name: 'Non marqué comme terminé' }).check();
      await panel.getByRole('checkbox', { name: 'En retard' }).check();
      await panel.getByRole('checkbox', { name: 'Dû dans les 24 heures' }).check();
      const response = await final;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      for (const [index, list] of lists.entries()) {
        await expectColumn(
          page,
          list.title,
          oracle.filter((c) => c.list === index).map((c) => c.title),
        );
      }
      await expect(page.getByText('6 filtre(s) actif(s)')).toBeVisible();
      expect(
        await filtered(
          request,
          alice,
          board.id,
          lists.map((l) => l.id),
          query,
        ),
      ).toEqual(oracle.map((c) => c.title).sort());
    },
  );

  test(
    'SC-CARD-025 — filtres sur champs personnalisés : (ACME ou Globex) et « Bloquant » ; champ invalide ignoré, 50 valeurs au plus',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-025', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Dossiers']);
      const list = lists[0];
      const s = suffix();
      const client = await api<{ id: number; options: { id: string; label: string }[] }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/custom-fields`,
        201,
        {
          name: 'Client',
          options: ['ACME', 'Globex', 'Initech'].map((label, i) => ({
            id: `${s}${i}`,
            label,
          })),
          type: 'select',
        },
      );
      const blocking = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/custom-fields`,
        201,
        { name: 'Bloquant', type: 'checkbox' },
      );
      const [acme, globex] = client.options.map((o) => o.id);
      const cards: { blocked: boolean; client: null | string; title: string }[] = [];
      for (const option of [...client.options, null]) {
        for (const blocked of [true, false]) {
          const title = `${option?.label ?? 'Sans client'} ${blocked ? 'bloquée' : 'libre'}`;
          const card = await createCard(request, alice, list.id, title);
          const url = `/api/cards/${card.id}/custom-fields`;
          if (option)
            await api(request, alice, 'PUT', `${url}/${client.id}`, 200, { value: option.id });
          if (blocked)
            await api(request, alice, 'PUT', `${url}/${blocking.id}`, 200, { value: true });
          cards.push({ blocked, client: option?.id ?? null, title });
        }
      }
      const oracle = cards.filter((c) => (c.client === acme || c.client === globex) && c.blocked);
      expect(oracle.map((c) => c.title)).toEqual(['ACME bloquée', 'Globex bloquée']);
      const query = {
        [`cf[${blocking.id}]`]: 'true',
        [`cf[${client.id}]`]: `${acme},${globex}`,
      };

      await openBoard(page, alice, board.id);
      const panel = await openFilters(page);
      const final = filterRequest(page, board.id, query);
      await panel.getByRole('checkbox', { name: 'ACME' }).check();
      await panel.getByRole('checkbox', { name: 'Globex' }).check();
      await panel.getByRole('checkbox', { name: 'Coché' }).check();
      const response = await final;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      await expectColumn(
        page,
        'Dossiers',
        oracle.map((c) => c.title),
      );

      const run = (q: Record<string, string>) => filtered(request, alice, board.id, [list.id], q);
      expect(await run(query)).toEqual(oracle.map((c) => c.title).sort());
      const everything = cards.map((c) => c.title).sort();
      expect(await run({ 'cf[0]': acme, 'cf[abc]': acme })).toEqual(everything);
      const junk = Array.from({ length: 50 }, (_, i) => `inconnu${i}`);
      expect(
        await run({ [`cf[${client.id}]`]: [...junk, acme].join(',') }),
        '51e valeur ignorée',
      ).toEqual([]);
      expect(
        await run({ [`cf[${client.id}]`]: [...junk.slice(1), acme].join(',') }),
        '50e valeur prise en compte',
      ).toEqual(['ACME bloquée', 'ACME libre']);
    },
  );
});
