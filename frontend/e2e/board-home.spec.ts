import { APIResponse, expect, test } from '@playwright/test';

import {
  apiAddExistingMember,
  apiBoards,
  apiCreateBoard,
  apiTrashBoard,
  bearer,
  boardTile,
  createBoardAccount,
  expectT1Upstream,
  favoritesGrid,
  ROUTING_MARKER,
  suffix,
  waitApi,
} from './support/boards';
import {
  boardConfig,
  expectT2Upstream,
  expectT3Upstream,
  expectT4Upstream,
  sliceOf,
  t4Backend,
} from './support/cards';
import { storeSession } from './support/session';

// Accueil /boards (boards-members.md §3, phase-3-board-service.md §7.2), tranche T1.

test.describe('Accueil des tableaux — /boards', () => {
  test(
    'SC-BOARD-002 — accueil : état vide, puis mes tableaux seulement (ni ceux des autres ni la corbeille), rôles et compteurs exacts',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-BOARD-002', 'Alice');
      const carla = await createBoardAccount(request, 'SC-BOARD-002', 'Carla');

      // État vide : aucun tableau, message d'accueil.
      await storeSession(page, alice);
      const emptyHome = waitApi(page, 'GET', '/api/boards');
      await page.goto('/boards');
      const empty = await emptyHome;
      expect(empty.status()).toBe(200);
      expectT1Upstream(empty);
      expect(await empty.json()).toEqual([]);
      await expect(page.getByRole('heading', { name: 'Bienvenue sur Taskora !' })).toBeVisible();

      const s = suffix();
      const a = await apiCreateBoard(request, alice, { title: `E2E A ${s}` });
      const b = await apiCreateBoard(request, carla, { title: `E2E B ${s}` });
      await apiAddExistingMember(request, carla, b.id, alice);
      const c = await apiCreateBoard(request, carla, { title: `E2E C ${s}` });
      const d = await apiCreateBoard(request, alice, { title: `E2E D ${s}` });
      await apiTrashBoard(request, alice, d.id);

      const home = waitApi(page, 'GET', '/api/boards');
      await page.reload();
      const response = await home;
      expect(response.status()).toBe(200);
      expectT1Upstream(response);
      const boards = (await response.json()) as Awaited<ReturnType<typeof apiBoards>>;
      // A et B seulement. Ordre created_at DESC (ordre de travail §1.3 point 9) ; à la même
      // seconde, Symfony ne fixe pas l'ordre (ORDER BY created_at seul) : ordre vérifié hors égalité.
      expect(boards.map((x) => x.id).sort(), 'A et B seulement').toEqual([a.id, b.id].sort());
      const gotA = boards.find((x) => x.id === a.id)!;
      const gotB = boards.find((x) => x.id === b.id)!;
      if (gotA.createdAt !== gotB.createdAt) {
        expect(
          boards.map((x) => x.id),
          'B, créé après A, en premier',
        ).toEqual([b.id, a.id]);
      }
      expect(gotA).toMatchObject({ cardCount: 0, favorite: false, listCount: 4, role: 'owner' });
      expect(gotB).toMatchObject({ cardCount: 0, favorite: false, listCount: 4, role: 'member' });
      // Membres : contrat « triés par id d'adhésion » ; Symfony ne fixe pas cet ordre sur l'accueil
      // (collection Doctrine sans OrderBy) : comparaison sans ordre ici, écart signalé à BackAli.
      expect(gotA.members.map((m) => [m.id, m.role])).toEqual([[alice.user.id, 'owner']]);
      expect(gotB.members.map((m) => [m.id, m.role]).sort()).toEqual(
        [
          [carla.user.id, 'owner'],
          [alice.user.id, 'member'],
        ].sort(),
      );

      await expect(page.getByRole('heading', { name: 'Bienvenue sur Taskora !' })).toHaveCount(0);
      await expect(boardTile(page, a.title)).toBeVisible();
      await expect(boardTile(page, a.title)).toContainText('Propriétaire');
      await expect(boardTile(page, a.title)).toContainText('4 listes · 0 cartes');
      await expect(boardTile(page, b.title)).toContainText('Membre');
      await expect(boardTile(page, c.title)).toHaveCount(0);
      await expect(boardTile(page, d.title)).toHaveCount(0);
      await expect(page.locator('.stat').filter({ hasText: 'Tableaux' })).toContainText('2');
      await expect(page.locator('.stat').filter({ hasText: 'Collaborateurs' })).toContainText('2');
    },
  );

  test(
    'SC-BOARD-019 — recherche locale : titre ou description, insensible à la casse, favoris compris',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-BOARD-019', 'Alice');
      const s = suffix();
      const sprint = await apiCreateBoard(request, alice, { title: `E2E Sprint 12 ${s}` });
      const roadmap = await apiCreateBoard(request, alice, {
        description: 'Prévoir le prochain SPRINT',
        title: `E2E Roadmap ${s}`,
      });
      const budget = await apiCreateBoard(request, alice, { title: `E2E Budget ${s}` });
      const fav = await request.post(`/api/boards/${roadmap.id}/favorite`, {
        headers: bearer(alice),
      });
      expect(fav.status()).toBe(200);

      await storeSession(page, alice);
      await page.goto('/boards');
      await expect(boardTile(page, budget.title)).toBeVisible();

      await page.getByPlaceholder('Rechercher un tableau…').fill('spr');
      await expect(boardTile(page, sprint.title)).toBeVisible();
      // Roadmap (favori, « sprint » dans sa description) : dans Favoris et dans Tous les tableaux.
      await expect(favoritesGrid(page).locator('a.tile')).toHaveCount(1);
      await expect(favoritesGrid(page)).toContainText(roadmap.title);
      await expect(boardTile(page, roadmap.title)).toHaveCount(2);
      await expect(boardTile(page, budget.title)).toHaveCount(0);

      await page.getByPlaceholder('Rechercher un tableau…').fill('');
      await expect(boardTile(page, budget.title)).toBeVisible();
      await expect(boardTile(page, sprint.title)).toBeVisible();
    },
  );

  test(
    "SC-BOARD-008 — favori : l'étoile de l'accueil bascule le favori de l'appelant seulement (section Favoris, persistance)",
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-BOARD-008', 'Alice');
      const bob = await createBoardAccount(request, 'SC-BOARD-008', 'Bob');
      const board = await apiCreateBoard(request, alice, { title: `E2E Favori ${suffix()}` });
      await apiAddExistingMember(request, alice, board.id, bob);

      await storeSession(page, alice);
      await page.goto('/boards');
      await expect(page.getByRole('heading', { name: 'Favoris' })).toHaveCount(0);

      const on = waitApi(page, 'POST', `/api/boards/${board.id}/favorite`);
      await boardTile(page, board.title)
        .getByRole('button', { name: 'Ajouter aux favoris' })
        .click();
      const onResponse = await on;
      expect(onResponse.status()).toBe(200);
      expectT1Upstream(onResponse);
      expect(await onResponse.json()).toEqual({ favorite: true });
      await expect(favoritesGrid(page)).toContainText(board.title);
      await expect(page, "le clic sur l'étoile n'ouvre pas le tableau").toHaveURL(/\/boards$/);

      await page.reload();
      await expect(favoritesGrid(page)).toContainText(board.title);
      const bobView = (await apiBoards(request, bob)).find((x) => x.id === board.id);
      expect(bobView?.favorite, 'favori de Bob inchangé').toBe(false);

      const off = waitApi(page, 'POST', `/api/boards/${board.id}/favorite`);
      await favoritesGrid(page).getByRole('button', { name: 'Retirer des favoris' }).click();
      const offResponse = await off;
      expect(await offResponse.json()).toEqual({ favorite: false });
      await expect(page.getByRole('heading', { name: 'Favoris' })).toHaveCount(0);
      const aliceView = (await apiBoards(request, alice)).find((x) => x.id === board.id);
      expect(aliceView?.favorite).toBe(false);
    },
  );

  test(
    "SC-BOARD-022 — routage des tranches T1 à T4 : chaque route servie par l'amont attendu, routes voisines toujours par Symfony",
    { tag: '@board' },
    async ({ request }) => {
      boardConfig();
      const alice = await createBoardAccount(request, 'SC-BOARD-022', 'Alice');
      const board = await apiCreateBoard(request, alice, { title: `E2E Routage ${suffix()}` });
      const headers = bearer(alice);

      const t1 = [
        await request.get('/api/boards', { headers }),
        await request.get(`/api/boards/${board.id}`, { headers }),
        await request.post(`/api/boards/${board.id}/favorite`, { headers }),
        await request.get('/api/trash/boards', { headers }),
      ];
      for (const response of t1) {
        expect(response.status(), response.url()).toBe(200);
        expectT1Upstream(response);
      }

      // Routes de la tranche T2 : amont T2 (marqueur si et seulement si T2 est sur board).
      const t2 = [
        await request.get(`/api/boards/${board.id}/cards`, { headers }),
        await request.get(`/api/boards/${board.id}/archived-lists`, { headers }),
      ];
      for (const response of t2) {
        expect(response.status(), response.url()).toBe(200);
        expectT2Upstream(response);
      }
      const created = await request.post(`/api/lists/${board.lists[0].id}/cards`, {
        data: { title: 'Routage' },
        headers,
      });
      expect(created.status(), created.url()).toBe(201);
      expectT2Upstream(created);
      const card = (await created.json()) as { id: number };

      // Routes de la tranche T3 (les 10 du contrat) : amont T3 (marqueur si et seulement si T3
      // est sur board). Chaque chemin relève bien du bloc T3 copié de nginx.conf.
      const t3: [number, APIResponse][] = [];
      const t3Call = async (status: number, response: APIResponse) => {
        t3.push([status, response]);
        expect(response.status(), response.url()).toBe(status);
        return response;
      };
      const label = (await (
        await t3Call(
          201,
          await request.post(`/api/boards/${board.id}/labels`, {
            data: { name: 'Voisine' },
            headers,
          }),
        )
      ).json()) as { id: number };
      await t3Call(
        200,
        await request.patch(`/api/labels/${label.id}`, { data: { name: 'Routage' }, headers }),
      );
      await t3Call(204, await request.delete(`/api/labels/${label.id}`, { headers }));
      const field = (await (
        await t3Call(
          201,
          await request.post(`/api/boards/${board.id}/custom-fields`, {
            data: { name: 'Routage', type: 'text' },
            headers,
          }),
        )
      ).json()) as { id: number };
      await t3Call(
        200,
        await request.patch(`/api/custom-fields/${field.id}`, {
          data: { showOnCard: false },
          headers,
        }),
      );
      await t3Call(
        200,
        await request.put(`/api/cards/${card.id}/custom-fields/${field.id}`, {
          data: { value: 'Routage' },
          headers,
        }),
      );
      await t3Call(204, await request.delete(`/api/custom-fields/${field.id}`, { headers }));
      const item = (await (
        await t3Call(
          201,
          await request.post(`/api/cards/${card.id}/checklist`, {
            data: { content: 'Routage' },
            headers,
          }),
        )
      ).json()) as { id: number };
      await t3Call(
        200,
        await request.patch(`/api/checklist/${item.id}`, { data: { done: true }, headers }),
      );
      await t3Call(204, await request.delete(`/api/checklist/${item.id}`, { headers }));
      expect(t3).toHaveLength(10);
      for (const [, response] of t3) {
        expect(sliceOf(response.url()), response.url()).toBe('t3');
        expectT3Upstream(response);
      }

      // Routes de la tranche T4 (les 2 du contrat : addComment, deleteComment) : amont T4
      // (marqueur si et seulement si T4 est sur board). nginx envoie toutes les méthodes de ces
      // chemins vers l'amont T4 : GET /api/cards/{id}/comments (POST seulement) y répond 405,
      // marqué si board (ApiErrorHandler#methodNotAllowed), sans marqueur si Symfony.
      const t4: APIResponse[] = [];
      const t4Call = async (status: number, response: APIResponse) => {
        t4.push(response);
        expect(response.status(), response.url()).toBe(status);
        return response;
      };
      const comment = (await (
        await t4Call(
          201,
          await request.post(`/api/cards/${card.id}/comments`, {
            data: { content: '<p>Routage t4-secret-022</p>' },
            headers,
          }),
        )
      ).json()) as { content: string; id: number };
      expect(comment.content).toBe('<p>Routage t4-secret-022</p>');
      await t4Call(204, await request.delete(`/api/comments/${comment.id}`, { headers }));
      const missing = await t4Call(
        404,
        await request.delete('/api/comments/999999999', { headers }),
      );
      expect(await missing.json()).toEqual({ error: 'Ressource introuvable.' });
      const getComments = await t4Call(
        405,
        await request.get(`/api/cards/${card.id}/comments`, { headers }),
      );
      if (t4Backend() === 'board') {
        expect(await getComments.json()).toEqual({ error: 'Méthode non autorisée.' });
      }
      expect(t4).toHaveLength(4);
      for (const response of t4) {
        expect(sliceOf(response.url()), response.url()).toBe('t4');
        expectT4Upstream(response);
      }

      // Routes voisines : Symfony (pièces jointes de la carte, téléversements, notifications) et
      // /api/me, jamais marquées, quelle que soit la configuration.
      const others = [
        [200, await request.get(`/api/cards/${card.id}/attachments`, { headers })],
        [200, await request.get('/api/notifications', { headers })],
        [200, await request.get('/api/me', { headers })],
      ] as const;
      for (const [status, response] of others) {
        expect(response.status(), response.url()).toBe(status);
        expect(sliceOf(response.url()), response.url()).toBe('other');
        expect(
          response.headers()[ROUTING_MARKER],
          `${response.url()} hors T1 à T4`,
        ).toBeUndefined();
      }
    },
  );
});
