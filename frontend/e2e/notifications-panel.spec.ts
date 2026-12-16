import { expect, Locator, Page, test } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { createBoardAccount, waitApi } from './support/boards';
import { cardModal, nextFrames } from './support/cards';
import {
  assignedCard,
  expectNotificationBackend,
  join,
  listNotifications,
  notificationWith,
  raw,
  seedBoard,
  unique,
  waitUnread,
} from './support/notif-attach';
import { hasStoredToken, storeSession } from './support/session';
import { afterSecondOf } from './support/t4';

// Panneau 🔔 (docs/specs/notifications-push.md, SC-NOTIF-001, 004, 005, 006 ; critère de bascule de
// T1 de notification-service : phase-5-notification-cadrage.md §7). Les notifications naissent
// d'actions métier réelles (ajout de membre, assignation) ; aucun comportement du serveur n'est
// simulé, sauf l'erreur de sondage de SC-NOTIF-006 (500 explicitement demandé par la spec).
// Les corps d'erreur ne sont jamais comparés d'un amont à l'autre (D-NOTIF-7 : Symfony et le service
// migré diffèrent) ; l'égalité « d'un autre » / « inexistante » est exigée au sein de
// notification-service quand il est l'amont déclaré.

const BELL = { exact: true, name: 'Notifications' } as const;

function bell(page: Page): Locator {
  return page.getByRole('button', BELL);
}

function badge(page: Page): Locator {
  return bell(page).locator('.badge');
}

function rows(page: Page): Locator {
  return page.locator('.notif-list .notif');
}

/** Ouvre l'accueil avec la session du compte et attend le chargement initial des notifications. */
async function openHome(page: Page, account: TestAccount): Promise<void> {
  await storeSession(page, account);
  const initial = waitApi(page, 'GET', '/api/notifications');
  await page.goto('/boards');
  const response = await initial;
  expect(response.status(), 'GET /api/notifications').toBe(200);
  expectNotificationBackend(response);
  await expect(bell(page)).toBeVisible();
}

async function openPanel(page: Page): Promise<void> {
  const loaded = waitApi(page, 'GET', '/api/notifications');
  await bell(page).click();
  expect((await loaded).status()).toBe(200);
  await expect(page.getByRole('heading', { level: 3, name: 'Notifications' })).toBeVisible();
}

/** Titre de carte numéroté : « Carte 07 ». */
function cardTitle(tag: string, n: number): string {
  return `Carte ${tag} ${String(n).padStart(2, '0')}`;
}

test.describe('Panneau des notifications', () => {
  test(
    'SC-NOTIF-001 — 45 notifications dont 5 non lues : unread = 5, les 40 plus récentes triées par date décroissante, aucune d’un autre compte ; badge, liste et filtre « Non lues » du panneau',
    { tag: '@notif' },
    async ({ page, request }) => {
      test.setTimeout(180_000);
      const alice = await createBoardAccount(request, 'SC-NOTIF-001', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-001', 'Bob');
      const carla = await createBoardAccount(request, 'SC-NOTIF-001', 'Carla');
      const { board, listId } = await seedBoard(request, alice, 'Notifs 001');
      // Carla est ajoutée avant Bob : Bob ne reçoit donc pas « Carla a rejoint le tableau ».
      await join(request, alice, board.id, carla);
      await join(request, alice, board.id, bob);
      const tag = unique();

      // Carla reçoit ses propres notifications : jamais visibles de Bob.
      const carlaTitles: string[] = [];
      for (let n = 1; n <= 3; n += 1) {
        const title = `Carte de Carla ${tag} ${n}`;
        carlaTitles.push(title);
        await assignedCard(request, alice, listId, carla, title);
      }

      // Bob : 1 invitation + 44 assignations = 45 notifications.
      // Les cinq plus anciennes (invitation + cartes 1 à 4), puis un écart d'une seconde pour que
      // la frontière des « 40 plus récentes » ne tombe pas sur des ex aequo.
      let last = await assignedCard(request, alice, listId, bob, cardTitle(tag, 1));
      for (let n = 2; n <= 4; n += 1) {
        last = await assignedCard(request, alice, listId, bob, cardTitle(tag, n));
      }
      const oldest = await notificationWith(request, bob, `« ${last.title} »`);
      await afterSecondOf(oldest.createdAt);
      // Cartes 5 à 39 (35 notifications), toutes lues ensuite par « tout marquer comme lu ».
      for (let n = 5; n <= 39; n += 1) {
        last = await assignedCard(request, alice, listId, bob, cardTitle(tag, n));
      }
      await waitUnread(request, bob, 40);
      const readAll = await raw(request, bob, 'POST', '/api/notifications/read-all');
      expect(readAll.status(), 'POST /api/notifications/read-all').toBe(200);
      expect(await readAll.json()).toEqual({ unread: 0 });
      // Nouvel écart d'une seconde : les cinq non lues sont strictement les plus récentes.
      const newest = await notificationWith(request, bob, `« ${last.title} »`);
      await afterSecondOf(newest.createdAt);
      // Cartes 40 à 44 : les cinq plus récentes, seules non lues.
      for (let n = 40; n <= 44; n += 1) {
        await assignedCard(request, alice, listId, bob, cardTitle(tag, n));
      }
      await waitUnread(request, bob, 5);

      const body = await listNotifications(request, bob);
      expect(body.unread).toBe(5);
      expect(body.items).toHaveLength(40);
      // Triées par date décroissante.
      const times = body.items.map((n) => Date.parse(n.createdAt));
      expect([...times].sort((a, b) => b - a)).toEqual(times);
      // Les 40 plus récentes : cartes 5 à 44 (l'invitation et les cartes 1 à 4 sont écartées).
      const expected = Array.from({ length: 40 }, (_, i) => cardTitle(tag, i + 5)).sort();
      const titles = body.items.map((n) => /« (Carte [^»]+) »/.exec(n.message)?.[1] ?? '').sort();
      expect(titles).toEqual(expected);
      // Les cinq non lues sont les plus récentes ; les 35 autres sont lues.
      expect(body.items.filter((n) => !n.read)).toHaveLength(5);
      expect(body.items.slice(0, 5).every((n) => !n.read)).toBe(true);
      // Aucune notification de Carla.
      for (const title of carlaTitles) {
        expect(body.items.some((n) => n.message.includes(title))).toBe(false);
      }
      expect(body.items.every((n) => n.boardId === board.id)).toBe(true);
      // Carla voit les siennes (3 assignations + invitation), pas celles de Bob.
      const carlaBody = await listNotifications(request, carla);
      expect(carlaBody.items.filter((n) => n.type === 'card_assigned')).toHaveLength(3);
      expect(carlaBody.items.some((n) => n.message.includes(cardTitle(tag, 44)))).toBe(false);

      // Panneau 🔔 : badge, liste, filtre « Non lues ».
      await openHome(page, bob);
      await expect(badge(page)).toHaveText('5');
      await openPanel(page);
      await expect(rows(page)).toHaveCount(40);
      await expect(page.locator('.notif-list .notif.unread')).toHaveCount(5);
      // Les cinq non lues sont en tête de liste (les plus récentes), les autres suivent, lues.
      for (let i = 0; i < 5; i += 1) await expect(rows(page).nth(i)).toHaveClass(/unread/);
      await expect(rows(page).nth(5)).not.toHaveClass(/unread/);
      await expect(page.locator('.notif-list')).not.toContainText('Carte de Carla');
      await page.getByRole('button', { name: /^Non lues/ }).click();
      await expect(rows(page)).toHaveCount(5);
      await expect(page.locator('.notif-list .notif.unread')).toHaveCount(5);
      await page.getByRole('button', { name: 'Toutes' }).click();
      await expect(rows(page)).toHaveCount(40);
    },
  );

  test(
    'SC-NOTIF-001 — compte sans notification : badge absent, panneau « Vous êtes à jour »',
    { tag: '@notif' },
    async ({ page, request }) => {
      const dave = await createBoardAccount(request, 'SC-NOTIF-001-vide', 'Dave');
      expect(await listNotifications(request, dave)).toEqual({ items: [], unread: 0 });
      await openHome(page, dave);
      await expect(badge(page)).toHaveCount(0);
      await openPanel(page);
      await expect(rows(page)).toHaveCount(0);
      await expect(page.getByText('Vous êtes à jour')).toBeVisible();
    },
  );

  test(
    'SC-NOTIF-001 — sans jeton, la liste et le compteur répondent 401',
    { tag: '@notif' },
    async ({ request }) => {
      for (const path of ['/api/notifications', '/api/notifications/unread-count']) {
        const response = await request.get(path);
        expect(response.status(), path).toBe(401);
      }
    },
  );

  test(
    'SC-NOTIF-004 — marquer comme lue : sa propre notification → 200 read:true ; celle de Carla → 404 et elle reste non lue ; suppression : 204 / 404 ; id inexistant → 404',
    { tag: '@notif' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-NOTIF-004', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-004', 'Bob');
      const carla = await createBoardAccount(request, 'SC-NOTIF-004', 'Carla');
      const { board, listId } = await seedBoard(request, alice, 'Notifs 004');
      await join(request, alice, board.id, carla);
      await join(request, alice, board.id, bob);
      const tag = unique();
      await assignedCard(request, alice, listId, bob, `Pour Bob ${tag}`);
      await assignedCard(request, alice, listId, carla, `Pour Carla ${tag}`);
      const mine = await notificationWith(request, bob, `« Pour Bob ${tag} »`);
      const theirs = await notificationWith(request, carla, `« Pour Carla ${tag} »`);
      expect(mine.read).toBe(false);
      expect(theirs.read).toBe(false);

      // Bob marque la sienne : 200 et read:true.
      const marked = await raw(request, bob, 'POST', `/api/notifications/${mine.id}/read`);
      expect(marked.status()).toBe(200);
      expectNotificationBackend(marked);
      expect(await marked.json()).toMatchObject({ id: mine.id, read: true });

      // Puis celle de Carla : 404 (aucune fuite d'existence), même statut qu'un id inexistant.
      const stolen = await raw(request, bob, 'POST', `/api/notifications/${theirs.id}/read`);
      expect(stolen.status()).toBe(404);
      const unknown = await raw(request, bob, 'POST', '/api/notifications/2000000000/read');
      expect(unknown.status()).toBe(404);
      const stolenDelete = await raw(request, bob, 'DELETE', `/api/notifications/${theirs.id}`);
      expect(stolenDelete.status()).toBe(404);
      const unknownDelete = await raw(request, bob, 'DELETE', '/api/notifications/2000000000');
      expect(unknownDelete.status()).toBe(404);
      // Aucune fuite d'existence par le corps. Non exigé sur Symfony (EN2, non corrigé).
      const declared = process.env['E2E_NOTIFICATION_T1_BACKEND'];
      if (declared === 'notification') {
        expect(await stolen.text()).toBe(await unknown.text());
        expect(await stolenDelete.text()).toBe(await unknownDelete.text());
      } else {
        test.info().annotations.push(
          declared
            ? {
                description:
                  'EN2 : sur Symfony, le corps du 404 « d’un autre » n’est pas comparé à celui d’une inexistante.',
                type: 'écart',
              }
            : {
                description:
                  'E2E_NOTIFICATION_T1_BACKEND non déclarée : égalité des corps 404 « d’un autre » / « inexistante » non vérifiée.',
                type: 'assertions-sautées',
              },
        );
      }

      // Aucun effet sur la notification de Carla : toujours présente et non lue.
      const carlaItems = (await listNotifications(request, carla)).items;
      expect(carlaItems.find((n) => n.id === theirs.id)).toMatchObject({ read: false });
      // Et Bob garde la sienne lue (idempotent).
      const again = await raw(request, bob, 'POST', `/api/notifications/${mine.id}/read`);
      expect(again.status()).toBe(200);

      // Suppression : la sienne → 204 et disparue ; celle de Carla intacte.
      const removed = await raw(request, bob, 'DELETE', `/api/notifications/${mine.id}`);
      expect(removed.status()).toBe(204);
      expect((await listNotifications(request, bob)).items.some((n) => n.id === mine.id)).toBe(
        false,
      );
      expect((await listNotifications(request, carla)).items.some((n) => n.id === theirs.id)).toBe(
        true,
      );
    },
  );

  test(
    'SC-NOTIF-004 — un clic sur la notification la marque lue et ouvre la carte',
    { tag: '@notif' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-NOTIF-004-ui', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-004-ui', 'Bob');
      const { board, listId } = await seedBoard(request, alice, 'Notifs 004 ui');
      await join(request, alice, board.id, bob);
      const tag = unique();
      const card = await assignedCard(request, alice, listId, bob, `Cible ${tag}`);
      const other = await assignedCard(request, alice, listId, bob, `Autre ${tag}`);
      const target = await notificationWith(request, bob, `« ${card.title} »`);
      await notificationWith(request, bob, `« ${other.title} »`);
      // Invitation + deux assignations.
      await waitUnread(request, bob, 3);

      await openHome(page, bob);
      await expect(badge(page)).toHaveText('3');
      await openPanel(page);
      const row = rows(page).filter({ hasText: `« ${card.title} »` });
      await expect(row).toHaveClass(/unread/);
      const read = waitApi(page, 'POST', `/api/notifications/${target.id}/read`);
      const detail = waitApi(page, 'GET', `/api/cards/${card.id}`);
      await row.click();
      const marked = await read;
      expect(marked.status()).toBe(200);
      expectNotificationBackend(marked);
      expect((await detail).status()).toBe(200);

      // La carte s'ouvre sur son tableau ; le badge baisse d'une unité.
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}\\?card=${card.id}$`));
      await expect(cardModal(page)).toBeVisible();
      await expect(cardModal(page)).toHaveAttribute('aria-label', card.title);
      await expect(badge(page)).toHaveText('2');
      // Côté serveur : lue, et les autres inchangées.
      const items = (await listNotifications(request, bob)).items;
      expect(items.find((n) => n.id === target.id)).toMatchObject({ read: true });
      expect((await listNotifications(request, bob)).unread).toBe(2);
    },
  );

  test(
    'SC-NOTIF-005 — « Tout lire » : 12 non lues de Bob → {unread:0}, badge disparu ; les 3 de Carla restent non lues ; idempotent',
    { tag: '@notif' },
    async ({ page, request }) => {
      test.setTimeout(120_000);
      const alice = await createBoardAccount(request, 'SC-NOTIF-005', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-005', 'Bob');
      const carla = await createBoardAccount(request, 'SC-NOTIF-005', 'Carla');
      const { board, listId } = await seedBoard(request, alice, 'Notifs 005');
      await join(request, alice, board.id, carla);
      await join(request, alice, board.id, bob);
      const tag = unique();
      // Carla : invitation + « Bob a rejoint » + 1 assignation = 3 ; Bob : invitation + 11
      // assignations = 12.
      await assignedCard(request, alice, listId, carla, `Carla ${tag}`);
      for (let n = 1; n <= 11; n += 1) {
        await assignedCard(request, alice, listId, bob, `Bob ${tag} ${n}`);
      }
      await waitUnread(request, bob, 12);
      await waitUnread(request, carla, 3);

      await openHome(page, bob);
      await expect(badge(page)).toHaveText('12');
      await openPanel(page);
      const readAll = waitApi(page, 'POST', '/api/notifications/read-all');
      await page.getByRole('button', { name: 'Tout lire' }).click();
      const response = await readAll;
      expect(response.status()).toBe(200);
      expectNotificationBackend(response);
      expect(await response.json()).toEqual({ unread: 0 });
      await expect(badge(page)).toHaveCount(0);
      await expect(page.locator('.notif-list .notif.unread')).toHaveCount(0);
      await expect(page.getByRole('button', { name: 'Tout lire' })).toHaveCount(0);

      // Côté serveur : Bob à 0, Carla inchangée (3 non lues), appel répété sans effet.
      expect((await listNotifications(request, bob)).unread).toBe(0);
      const carlaList = await listNotifications(request, carla);
      expect(carlaList.unread).toBe(3);
      expect(carlaList.items.filter((n) => !n.read)).toHaveLength(3);
      const again = await raw(request, bob, 'POST', '/api/notifications/read-all');
      expect(again.status()).toBe(200);
      expect(await again.json()).toEqual({ unread: 0 });
      expect((await listNotifications(request, carla)).unread).toBe(3);
    },
  );

  test(
    'SC-NOTIF-006 — une nouvelle notification fait monter le badge en 15 s au plus, via GET /api/notifications/unread-count',
    { tag: '@notif' },
    async ({ page, request }) => {
      test.setTimeout(90_000);
      const alice = await createBoardAccount(request, 'SC-NOTIF-006', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-006', 'Bob');
      const { board, listId } = await seedBoard(request, alice, 'Notifs 006');
      await join(request, alice, board.id, bob);
      await waitUnread(request, bob, 1);
      // Le chargement initial est fait avant l'événement : le badge sert de référence.
      await openHome(page, bob);
      await expect(badge(page)).toHaveText('1');

      // Intervalle de sondage de la spec (15 s), plus une marge explicite de 2 s pour la réponse et
      // le rendu. Le délai court depuis le retour de l'action qui crée la notification.
      const limit = 15_000 + 2_000;
      let answeredAt = 0;
      // Seule compte la réponse qui porte la nouvelle valeur ; l'écoute démarre avant l'action.
      const polled = page.waitForResponse(
        async (r) => {
          if (new URL(r.url()).pathname !== '/api/notifications/unread-count') return false;
          if (r.status() !== 200) return false;
          const receivedAt = Date.now();
          if (((await r.json()) as { unread: number }).unread !== 2) return false;
          answeredAt = receivedAt;
          return true;
        },
        { timeout: 40_000 },
      );
      // Évite un rejet non géré si l'action échoue avant l'attente.
      polled.catch(() => undefined);
      await assignedCard(request, alice, listId, bob, `Nouvelle ${unique()}`);
      const createdAt = Date.now();
      expectNotificationBackend(await polled);
      expect(
        answeredAt - createdAt,
        'délai (ms) entre la création et la réponse unread-count { unread: 2 }',
      ).toBeLessThanOrEqual(limit);
      await expect(badge(page)).toHaveText('2', {
        timeout: Math.max(1, createdAt + limit - Date.now()),
      });
      expect(
        Date.now() - createdAt,
        'délai (ms) entre la création et le badge',
      ).toBeLessThanOrEqual(limit);
    },
  );

  test(
    'SC-NOTIF-006 — une erreur du sondage unread-count est silencieuse : aucun toast, badge inchangé, le sondage continue',
    { tag: '@notif' },
    async ({ page, request }) => {
      test.setTimeout(90_000);
      const alice = await createBoardAccount(request, 'SC-NOTIF-006-err', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-006-err', 'Bob');
      const { board } = await seedBoard(request, alice, 'Notifs 006 err');
      await join(request, alice, board.id, bob);
      await waitUnread(request, bob, 1);
      // Erreur serveur simulée seulement sur le sondage (seul cas d'interception, explicitement
      // demandé par la spec) ; le chargement de la liste reste réel.
      let failures = 0;
      await page.route('**/api/notifications/unread-count', async (route) => {
        failures += 1;
        await route.fulfill({
          body: JSON.stringify({ error: 'Erreur interne du serveur.' }),
          contentType: 'application/json',
          status: 500,
        });
      });
      await openHome(page, bob);
      await expect(badge(page)).toHaveText('1');

      await page.waitForResponse(
        (r) =>
          new URL(r.url()).pathname === '/api/notifications/unread-count' && r.status() === 500,
        { timeout: 20_000 },
      );
      await nextFrames(page);
      expect(failures).toBeGreaterThanOrEqual(1);
      await expect(page.getByRole('alert')).toHaveCount(0);
      await expect(badge(page)).toHaveText('1');
      // Le sondage n'est pas interrompu par l'erreur : une seconde tentative a lieu.
      await expect.poll(() => failures, { timeout: 20_000 }).toBeGreaterThanOrEqual(2);
      await nextFrames(page);
      await expect(page.getByRole('alert')).toHaveCount(0);
      await expect(page).toHaveURL(/\/boards$/);
    },
  );

  test(
    'SC-NOTIF-006 — l’actualisation s’arrête à la déconnexion : aucune requête unread-count ensuite',
    { tag: '@notif' },
    async ({ page, request }) => {
      test.setTimeout(90_000);
      const alice = await createBoardAccount(request, 'SC-NOTIF-006-out', 'Alice');
      const bob = await createBoardAccount(request, 'SC-NOTIF-006-out', 'Bob');
      const { board } = await seedBoard(request, alice, 'Notifs 006 out');
      await join(request, alice, board.id, bob);
      await waitUnread(request, bob, 1);
      await openHome(page, bob);
      // Preuve que le sondage tourne avant la déconnexion.
      await page.waitForRequest(
        (r) => new URL(r.url()).pathname === '/api/notifications/unread-count',
        { timeout: 20_000 },
      );

      await page.getByRole('button', { name: 'Menu utilisateur' }).click();
      await page.getByRole('button', { name: 'Déconnexion' }).click();
      await expect(page).toHaveURL(/\/login/);
      expect(await hasStoredToken(page)).toBe(false);

      // Plus d'un intervalle de sondage (15 s) sans aucune requête : l'attente est rompue par le
      // délai de waitForRequest, jamais par une requête (échec du test dans ce cas).
      await expect(
        page.waitForRequest((r) => /\/api\/notifications(\/|$)/.test(new URL(r.url()).pathname), {
          timeout: 17_000,
        }),
      ).rejects.toThrow(/Timeout/);
    },
  );
});
