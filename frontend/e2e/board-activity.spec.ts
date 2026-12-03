import { APIRequestContext, expect } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { createBoardAccount, waitApi } from './support/boards';
import {
  ActivityPageDto,
  api,
  boardWithLists,
  cardModal,
  cardTile,
  createCard,
  expectT2Upstream,
  gotoCard,
  openCardByUrl,
  patchCard,
  test,
} from './support/cards';

// Historique des cartes et fil « Commentaires et activité » (docs/specs/activity.md), tranche T2.

const DETAILS_KEY = 'taskora.card.details';

/** Attend que la seconde qui suit cette date soit commencée (dates de l'API à la seconde). */
async function afterSecondOf(date: string) {
  await expect
    .poll(() => Date.now() - Date.parse(date), { intervals: [100], timeout: 10_000 })
    .toBeGreaterThan(1_100);
}

function activityPage(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  query = '',
) {
  return api<ActivityPageDto>(
    request,
    account,
    'GET',
    `/api/cards/${cardId}/activity${query}`,
    200,
  );
}

test.describe('Historique des cartes', () => {
  test(
    'SC-ACTIVITY-003 — fil paginé par curseur : 30, 30 puis 15 entrées sans doublon ni trou, « Afficher plus d’activité » ; limites de limit et before',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ACTIVITY-003', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Journal']);
      const card = await createCard(request, alice, lists[0].id, 'Version 0');
      const other = await createCard(request, alice, lists[0].id, 'Autre carte');
      for (let i = 1; i <= 74; i++)
        await patchCard(request, alice, card.id, { title: `Version ${i}` });
      // Du plus récent au plus ancien : « Version 74 » … « Version 1 », puis la création.
      const expected = [...Array.from({ length: 74 }, (_, i) => `Version ${74 - i}`), 'created'];
      const label = (a: ActivityPageDto['items'][number]) =>
        a.type === 'renamed' ? String(a.data['to']) : a.type;

      const first = await activityPage(request, alice, card.id);
      const second = await activityPage(request, alice, card.id, `?before=${first.items[29].id}`);
      const third = await activityPage(request, alice, card.id, `?before=${second.items[29].id}`);
      expect([first, second, third].map((p) => [p.items.length, p.hasMore])).toEqual([
        [30, true],
        [30, true],
        [15, false],
      ]);
      const all = [first, second, third].flatMap((p) => p.items);
      expect(all.map(label)).toEqual(expected);
      expect(new Set(all.map((a) => a.id)).size).toBe(75);
      // Même seconde : départage par id décroissant.
      for (let i = 1; i < all.length; i++) {
        const [previous, next] = [all[i - 1], all[i]];
        const gap = Date.parse(previous.createdAt) - Date.parse(next.createdAt);
        expect(gap).toBeGreaterThanOrEqual(0);
        if (gap === 0) expect(previous.id).toBeGreaterThan(next.id);
      }

      await openCardByUrl(page, alice, board.id, card.id);
      const feed = cardModal(page).locator('.feed .act');
      await expect(feed).toHaveCount(30);
      let last = first.items[29].id;
      for (const [shown, hasMore] of [
        [60, true],
        [75, false],
      ] as const) {
        const more = waitApi(page, 'GET', `/api/cards/${card.id}/activity`);
        await cardModal(page).getByRole('button', { name: 'Afficher plus d’activité' }).click();
        const response = await more;
        expect(response.status()).toBe(200);
        expectT2Upstream(response);
        expect(new URL(response.url()).searchParams.get('before')).toBe(String(last));
        const body = (await response.json()) as ActivityPageDto;
        expect(body.hasMore).toBe(hasMore);
        last = body.items.at(-1)!.id;
        await expect(feed).toHaveCount(shown);
      }
      await expect(
        cardModal(page).getByRole('button', { name: 'Afficher plus d’activité' }),
      ).toHaveCount(0);
      // Couverture complète à l'écran (chaque entrée une seule fois). L'ordre à la même seconde
      // n'est affirmé qu'à l'API : il dépend à l'écran des identifiants attribués.
      const texts = await feed.locator('p').allInnerTexts();
      const versions = texts.map((t) => /« (Version \d+) »/.exec(t)?.[1] ?? 'created');
      expect([...versions].sort()).toEqual([...expected].sort());

      expect((await activityPage(request, alice, card.id, '?limit=0')).items).toHaveLength(1);
      const leak = await activityPage(request, alice, other.id, `?before=${first.items[0].id}`);
      expect(
        leak.items.map((a) => a.type),
        'before d’une autre carte : première page',
      ).toEqual(['created']);
      expect(
        (await activityPage(request, alice, card.id, `?before=999999999`)).items.map((a) => a.id),
      ).toEqual(first.items.map((a) => a.id));
      for (let i = 75; i <= 104; i++)
        await patchCard(request, alice, card.id, { title: `Version ${i}` });
      const capped = await activityPage(request, alice, card.id, '?limit=1000');
      expect([capped.items.length, capped.hasMore]).toEqual([100, true]);
    },
  );

  test(
    'SC-ACTIVITY-005 — fil mêlant commentaires et activités par date ; « Masquer les détails » cache l’historique seulement, préférence mémorisée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ACTIVITY-005', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Journal']);
      const card = await createCard(request, alice, lists[0].id, 'Origine');
      const other = await createCard(request, alice, lists[0].id, 'Voisine');
      const rename = async (title: string) => {
        await patchCard(request, alice, card.id, { title });
        return (await activityPage(request, alice, card.id, '?limit=1')).items[0].createdAt;
      };
      const comment = async (text: string) =>
        (
          await api<{ createdAt: string }>(
            request,
            alice,
            'POST',
            `/api/cards/${card.id}/comments`,
            201,
            { content: `<p>${text}</p>` },
          )
        ).createdAt;

      await afterSecondOf(card.createdAt);
      await afterSecondOf(await rename('Étape une'));
      await afterSecondOf(await comment('Remarque ancienne'));
      await afterSecondOf(await rename('Étape deux'));
      await comment('Remarque récente');

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      const feed = modal.locator('.feed').locator('.comment, .act');
      const mixed = [
        /Remarque récente/,
        /a renommé cette carte en\s+« Étape deux »/,
        /Remarque ancienne/,
        /a renommé cette carte en\s+« Étape une »/,
        /a ajouté cette carte à\s+Journal/,
      ];
      await expect(feed).toHaveText(mixed);

      await modal.getByRole('button', { name: 'Masquer les détails' }).click();
      await expect(modal.locator('.feed .act')).toHaveCount(0);
      await expect(feed).toHaveText([/Remarque récente/, /Remarque ancienne/]);
      expect(await page.evaluate((k) => localStorage.getItem(k), DETAILS_KEY)).toBe('0');

      // Préférence appliquée à une autre fiche, et après rechargement.
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
      const history = waitApi(page, 'GET', `/api/cards/${other.id}/activity`);
      await cardTile(page, 'Voisine').getByRole('heading', { level: 3 }).click();
      expectT2Upstream(await history);
      await expect(modal.getByRole('button', { name: 'Afficher les détails' })).toBeVisible();
      await expect(modal.locator('.feed .act')).toHaveCount(0);
      await gotoCard(page, board.id, card.id);
      await expect(feed).toHaveText([/Remarque récente/, /Remarque ancienne/]);
      await modal.getByRole('button', { name: 'Afficher les détails' }).click();
      await expect(feed).toHaveText(mixed);
      expect(await page.evaluate((k) => localStorage.getItem(k), DETAILS_KEY)).toBe('1');
    },
  );
});
