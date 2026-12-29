import { expect } from '@playwright/test';

import {
  apiAddExistingMember,
  apiBoards,
  apiTrashBoard,
  boardBackend,
  createBoardAccount,
  expectToast,
  ROUTING_MARKER,
  waitApi,
} from './support/boards';
import {
  api,
  attach,
  boardTrash,
  byT5,
  call,
  createCard,
  expectError,
  getCard,
  openBoard,
  sliceOf,
  t2Backend,
  test,
  textFile,
  TrashDto,
} from './support/cards';
import { storeSession } from './support/session';
import {
  BOARD_IN_TRASH,
  BOARD_NOT_IN_TRASH,
  confirmPurge,
  expectedMarker,
  MEMBER_FORBIDDEN,
  NOT_FOUND,
  NOT_IN_TRASH,
  openBoardTrash,
  OWNER_ONLY,
  purge,
  purged,
  purgeDialog,
  secret,
  secretFile,
  shape,
  t5Board,
  trashedCard,
  trashRow,
  UNKNOWN_ID,
} from './support/t5';

// e2e @board de la tranche T5 : suppression définitive depuis la corbeille (ordre de travail T5
// §7, frontend.md §12). Tests autonomes, joués à l'identique dans les six configurations : seul
// l'amont qui répond change, vérifié par le marqueur de chaque réponse (C5 : board-service ;
// C0 à C4 : Symfony). Aucune page ne change. Données synthétiques : tout titre et tout nom de
// fichier porte « t5-secret- » (contrôle de fuite des journaux, frontend.md §12.4 point 7).

/** Identifiants des cartes et des listes d'une corbeille de tableau, triés. */
function ids(trash: TrashDto) {
  return {
    cards: trash.cards.map((c) => c.id).sort((a, b) => a - b),
    lists: trash.lists.map((l) => l.id).sort((a, b) => a - b),
  };
}

test.describe('Suppression définitive (T5)', () => {
  test(
    'SC-BOARD-022 — marqueur d’amont de T5 : DELETE /api/trash/{cards,lists,boards}/{id} sur board-service si et seulement si C5 ; routes voisines de restauration sur T2, restauration, liste et suppression de tableaux sur T1',
    { tag: '@board' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-BOARD-022-T5', 'Alice');
      const { board, lists } = await t5Board(request, alice, [secret('liste'), secret('autre')]);
      const card = await trashedCard(
        request,
        alice,
        lists[0].id,
        secret('carte'),
        secretFile('pj'),
      );

      const t1 = boardBackend() === 'board' ? 'board' : undefined;
      const t2 = t2Backend() === 'board' ? 'board' : undefined;
      const t5 = expectedMarker();
      const marker = (r: { headers(): Record<string, string> }) => r.headers()[ROUTING_MARKER];

      // Voisine T2 : restauration d'une carte (jamais la route T5).
      const restore = await call(request, alice, 'POST', `/api/trash/cards/${card.id}/restore`);
      expect(restore.status()).toBe(200);
      expect(sliceOf(restore.url())).toBe('t2');
      expect(marker(restore), 'restauration de carte : amont T2').toBe(t2);
      await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);

      // Route T5 : carte.
      const card5 = await call(request, alice, 'DELETE', `/api/trash/cards/${card.id}`);
      expect(card5.status()).toBe(204);
      expect(sliceOf(card5.url())).toBe('t5');
      expect(marker(card5), 'suppression définitive de carte : amont T5').toBe(t5);

      // Route T5 : liste.
      await api(request, alice, 'DELETE', `/api/lists/${lists[1].id}`, 204);
      const list5 = await call(request, alice, 'DELETE', `/api/trash/lists/${lists[1].id}`);
      expect(list5.status()).toBe(204);
      expect(sliceOf(list5.url())).toBe('t5');
      expect(marker(list5), 'suppression définitive de liste : amont T5').toBe(t5);

      // Voisines T1 : mise à la corbeille, corbeille des tableaux, restauration.
      await apiTrashBoard(request, alice, board.id);
      const trashed = await call(request, alice, 'GET', '/api/trash/boards');
      expect(trashed.status()).toBe(200);
      expect(sliceOf(trashed.url())).toBe('t1');
      expect(marker(trashed), 'corbeille des tableaux : amont T1').toBe(t1);
      expect(((await trashed.json()) as { id: number }[]).map((b) => b.id)).toEqual([board.id]);
      const back = await call(request, alice, 'POST', `/api/trash/boards/${board.id}/restore`);
      expect(back.status()).toBe(200);
      expect(sliceOf(back.url())).toBe('t1');
      expect(marker(back), 'restauration de tableau : amont T1').toBe(t1);

      // Route T5 : tableau.
      await apiTrashBoard(request, alice, board.id);
      const board5 = await call(request, alice, 'DELETE', `/api/trash/boards/${board.id}`);
      expect(board5.status()).toBe(204);
      expect(sliceOf(board5.url())).toBe('t5');
      expect(marker(board5), 'suppression définitive de tableau : amont T5').toBe(t5);
    },
  );

  test(
    'SC-TRASH-005 — « Supprimer définitivement » une carte : confirmation « irréversible », Annuler sans DELETE, confirmation 204, carte introuvable ; admin 204 ; membre sans bouton et 403',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-005', 'Alice');
      const carla = await createBoardAccount(request, 'SC-TRASH-005', 'Carla');
      const bob = await createBoardAccount(request, 'SC-TRASH-005', 'Bob');
      const { board, lists } = await t5Board(request, alice, [secret('liste')]);
      await apiAddExistingMember(request, alice, board.id, carla, 'admin');
      await apiAddExistingMember(request, alice, board.id, bob, 'member');
      const mine = secret('carte-proprietaire');
      const theirs = secret('carte-admin');
      const kept = secret('carte-membre');
      const own = await trashedCard(request, alice, lists[0].id, mine, secretFile('pj-un'));
      const adminCard = await trashedCard(
        request,
        alice,
        lists[0].id,
        theirs,
        secretFile('pj-deux'),
      );
      const memberCard = await trashedCard(
        request,
        alice,
        lists[0].id,
        kept,
        secretFile('pj-trois'),
      );

      const deletes: string[] = [];
      page.on('request', (r) => {
        const path = new URL(r.url()).pathname;
        if (r.method() === 'DELETE' && path.startsWith('/api/trash/')) deletes.push(path);
      });

      // Propriétaire : Annuler n'envoie aucun DELETE ; la carte reste dans la corbeille.
      await openBoard(page, alice, board.id);
      await openBoardTrash(page, board.id);
      const row = trashRow(page, mine);
      const button = row.getByRole('button', { name: 'Supprimer définitivement la carte' });
      await button.click();
      const dialog = purgeDialog(page);
      await expect(dialog).toContainText('Cette action est irréversible.');
      await expect(dialog).toContainText(mine);
      await dialog.getByRole('button', { exact: true, name: 'Annuler' }).click();
      await expect(dialog).toHaveCount(0);
      const stillThere = await boardTrash(request, alice, board.id);
      expect(stillThere.cards.map((c) => c.id)).toContain(own.id);
      expect(deletes, 'aucun DELETE après Annuler').toEqual([]);
      await expect(row).toBeVisible();

      // Confirmation : 204 sans corps, ligne retirée, carte introuvable partout.
      const response = await confirmPurge(page, button, 'cards', own.id, mine);
      expect(response.status()).toBe(204);
      expect(await response.text()).toBe('');
      expect(response.headers()[ROUTING_MARKER]).toBe(expectedMarker());
      await expect(row).toHaveCount(0);
      const unknownCard = await shape(
        await call(request, alice, 'GET', `/api/cards/${UNKNOWN_ID}`),
      );
      expect(unknownCard.status).toBe(404);
      expect(
        await shape(await call(request, alice, 'GET', `/api/cards/${own.id}`)),
        'carte purgée = carte inexistante',
      ).toEqual(unknownCard);
      expect((await boardTrash(request, alice, board.id)).cards.map((c) => c.id).sort()).toEqual(
        [adminCard.id, memberCard.id].sort(),
      );
      await expectError(await purge(request, alice, 'cards', own.id), 404, NOT_IN_TRASH);
      await expectError(
        await call(request, alice, 'POST', `/api/trash/cards/${own.id}/restore`),
        404,
        NOT_IN_TRASH,
      );

      // Admin : purge par l'API, 204 ; la carte du membre est intacte.
      await purged(request, carla, 'cards', adminCard.id);
      await expectError(await purge(request, carla, 'cards', adminCard.id), 404, NOT_IN_TRASH);

      // Membre : bouton absent à l'écran (« Restaurer » reste proposé), 403 par l'API.
      await openBoard(page, bob, board.id);
      await openBoardTrash(page, board.id);
      const bobRow = trashRow(page, kept);
      await expect(bobRow).toBeVisible();
      await expect(bobRow.getByRole('button', { name: 'Restaurer' })).toBeVisible();
      await expect(bobRow.getByRole('button', { name: /Supprimer définitivement/ })).toHaveCount(0);
      await expectError(await purge(request, bob, 'cards', memberCard.id), 403, MEMBER_FORBIDDEN);
      expect((await boardTrash(request, alice, board.id)).cards.map((c) => c.id)).toEqual([
        memberCard.id,
      ]);
      expect(deletes, 'seule la confirmation du propriétaire a émis un DELETE').toEqual([
        `/api/trash/cards/${own.id}`,
      ]);
    },
  );

  test(
    'SC-TRASH-006 — liste de 3 cartes dont une mise à la corbeille seule avant (E30) purgée par un admin : liste et cartes introuvables, carte d’une autre liste intacte',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-006-L', 'Alice');
      const carla = await createBoardAccount(request, 'SC-TRASH-006-L', 'Carla');
      const { board, lists } = await t5Board(request, alice, [secret('cible'), secret('temoin')]);
      await apiAddExistingMember(request, alice, board.id, carla, 'admin');
      const [target, witness] = lists;
      const first = await createCard(request, alice, target.id, secret('carte-un'));
      const lonely = await createCard(request, alice, target.id, secret('carte-seule'));
      const third = await createCard(request, alice, target.id, secret('carte-trois'));
      await attach(request, alice, third.id, textFile(secretFile('pj-liste')));
      const safe = await createCard(request, alice, witness.id, secret('carte-temoin'));
      // E30 : une carte mise à la corbeille seule, avant la liste, est emportée avec elle.
      await api(request, alice, 'DELETE', `/api/cards/${lonely.id}`, 204);
      await api(request, alice, 'DELETE', `/api/lists/${target.id}`, 204);
      const inTrash = await boardTrash(request, alice, board.id);
      expect(inTrash.lists.map((l) => l.id)).toEqual([target.id]);
      const count = inTrash.lists[0].cardCount;

      await openBoard(page, carla, board.id);
      await openBoardTrash(page, board.id);
      const row = trashRow(page, target.title);
      const response = await confirmPurge(
        page,
        row.getByRole('button', { name: 'Supprimer définitivement la liste' }),
        'lists',
        target.id,
        `${count} carte(s)`,
      );
      expect(response.status()).toBe(204);
      await expect(row).toHaveCount(0);

      const unknownList = await shape(
        await call(request, alice, 'GET', `/api/lists/${UNKNOWN_ID}/cards`),
      );
      expect(unknownList.status).toBe(404);
      expect(
        await shape(await call(request, alice, 'GET', `/api/lists/${target.id}/cards`)),
        'liste purgée = liste inexistante',
      ).toEqual(unknownList);
      const unknownCard = await shape(
        await call(request, alice, 'GET', `/api/cards/${UNKNOWN_ID}`),
      );
      for (const card of [first, lonely, third]) {
        expect(
          await shape(await call(request, alice, 'GET', `/api/cards/${card.id}`)),
          `carte « ${card.title} » purgée avec sa liste`,
        ).toEqual(unknownCard);
      }
      const after = await boardTrash(request, alice, board.id);
      expect(ids(after), 'plus rien dans la corbeille du tableau').toEqual({
        cards: [],
        lists: [],
      });
      await expectError(await purge(request, alice, 'cards', lonely.id), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'lists', target.id), 404, NOT_IN_TRASH);
      for (const url of [`/api/trash/lists/${target.id}`, `/api/trash/cards/${third.id}`]) {
        await expectError(await call(request, alice, 'POST', `${url}/restore`), 404, NOT_IN_TRASH);
      }
      expect((await apiBoards(request, alice)).map((b) => b.id)).toContain(board.id);

      // Relue à l'écran après rechargement : la corbeille du tableau ne propose plus rien.
      await openBoard(page, carla, board.id);
      await openBoardTrash(page, board.id);
      await expect(trashRow(page, target.title)).toHaveCount(0);
      await expect(trashRow(page, lonely.title)).toHaveCount(0);

      // L'autre liste et sa carte sont intactes.
      expect((await getCard(request, alice, safe.id)).title).toBe(safe.title);
      await openBoard(page, alice, board.id);
      await expect(page.locator('section.list')).toHaveCount(1);
      await expect(page.locator('tk-card-item').filter({ hasText: safe.title })).toBeVisible();
    },
  );

  test(
    'SC-TRASH-006 — tableau mis à la corbeille puis purgé par son propriétaire depuis l’accueil : tableau, listes et cartes introuvables, restauration refusée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-006-B', 'Alice');
      const bob = await createBoardAccount(request, 'SC-TRASH-006-B', 'Bob');
      const { board, lists } = await t5Board(request, alice, [secret('liste')]);
      await apiAddExistingMember(request, alice, board.id, bob, 'member');
      const card = await createCard(request, alice, lists[0].id, secret('carte'));
      const removed = await trashedCard(
        request,
        alice,
        lists[0].id,
        secret('carte-seule'),
        secretFile('pj'),
      );
      await apiTrashBoard(request, alice, board.id);

      await storeSession(page, alice);
      await page.goto('/boards');
      const trashList = waitApi(page, 'GET', '/api/trash/boards');
      await page.getByRole('button', { name: 'Corbeille' }).click();
      expect((await trashList).status()).toBe(200);
      const dialog = page.getByRole('dialog', { name: 'Corbeille' });
      const row = dialog.locator('.trash-row').filter({ hasText: board.title });
      const response = await confirmPurge(
        page,
        row.getByRole('button', { exact: true, name: 'Supprimer définitivement' }),
        'boards',
        board.id,
        board.title,
      );
      expect(response.status()).toBe(204);
      expect(await response.text()).toBe('');
      await expect(row).toHaveCount(0);
      await expect(dialog.getByText('La corbeille est vide.')).toBeVisible();

      const trashed = await call(request, alice, 'GET', '/api/trash/boards');
      expect(await trashed.json()).toEqual([]);
      expect((await apiBoards(request, alice)).map((b) => b.id)).not.toContain(board.id);
      const unknownBoard = await shape(
        await call(request, alice, 'GET', `/api/boards/${UNKNOWN_ID}`),
      );
      expect(unknownBoard.status).toBe(404);
      for (const account of [alice, bob]) {
        expect(
          await shape(await call(request, account, 'GET', `/api/boards/${board.id}`)),
          `tableau purgé vu par ${account.name}`,
        ).toEqual(unknownBoard);
      }
      const unknownCard = await shape(
        await call(request, alice, 'GET', `/api/cards/${UNKNOWN_ID}`),
      );
      for (const id of [card.id, removed.id]) {
        expect(
          await shape(await call(request, alice, 'GET', `/api/cards/${id}`)),
          'carte purgée avec le tableau',
        ).toEqual(unknownCard);
      }
      await expectError(
        await call(request, alice, 'POST', `/api/trash/boards/${board.id}/restore`),
        404,
        BOARD_NOT_IN_TRASH,
      );
      await expectError(await purge(request, alice, 'boards', board.id), 404, BOARD_NOT_IN_TRASH);
    },
  );

  test(
    'SC-TRASH-016 — matrice d’accès de la suppression définitive : 403 admin et membre, Eve indiscernable d’un inexistant, carte d’une liste ou d’un tableau en corbeille, « abc », aucune écriture',
    { tag: '@board' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-016-A', 'Alice');
      const carla = await createBoardAccount(request, 'SC-TRASH-016-A', 'Carla');
      const bob = await createBoardAccount(request, 'SC-TRASH-016-A', 'Bob');
      const eve = await createBoardAccount(request, 'SC-TRASH-016-A', 'Eve');

      // Tableau X : carte et liste dans la corbeille, carte d'une liste supprimée, carte ouverte.
      const x = await t5Board(request, alice, [secret('liste'), secret('supprimee')]);
      await apiAddExistingMember(request, alice, x.board.id, carla, 'admin');
      await apiAddExistingMember(request, alice, x.board.id, bob, 'member');
      const trashedOne = await trashedCard(
        request,
        alice,
        x.lists[0].id,
        secret('carte-corbeille'),
      );
      const open = await createCard(request, alice, x.lists[0].id, secret('carte-ouverte'));
      const orphan = await createCard(request, alice, x.lists[1].id, secret('carte-orpheline'));
      await api(request, alice, 'DELETE', `/api/lists/${x.lists[1].id}`, 204);

      // Tableau Y dans la corbeille, contenant une carte supprimée.
      const y = await t5Board(request, alice, [secret('liste-y')]);
      const inY = await trashedCard(request, alice, y.lists[0].id, secret('carte-y'));
      await apiTrashBoard(request, alice, y.board.id);

      // Tableau Z dans la corbeille : propriétaire Alice, Carla admin, Bob membre.
      const z = await t5Board(request, alice, [secret('liste-z')]);
      await apiAddExistingMember(request, alice, z.board.id, carla, 'admin');
      await apiAddExistingMember(request, alice, z.board.id, bob, 'member');
      await apiTrashBoard(request, alice, z.board.id);

      const snapshot = async () => ({
        boards: (
          (await (await call(request, alice, 'GET', '/api/trash/boards')).json()) as {
            id: number;
          }[]
        )
          .map((b) => b.id)
          .sort(),
        trash: ids(await boardTrash(request, alice, x.board.id)),
      });
      const before = await snapshot();
      expect(before.trash).toEqual({ cards: [trashedOne.id], lists: [x.lists[1].id] });
      expect(before.boards).toEqual([y.board.id, z.board.id].sort());

      // Propriétaire : éléments qui ne sont pas eux-mêmes dans la corbeille, ou tableau supprimé.
      await expectError(await purge(request, alice, 'cards', open.id), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'lists', x.lists[0].id), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'cards', orphan.id), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'boards', x.board.id), 404, BOARD_NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'cards', inY.id), 404, BOARD_IN_TRASH);
      await expectError(await purge(request, alice, 'cards', UNKNOWN_ID), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'lists', UNKNOWN_ID), 404, NOT_IN_TRASH);
      await expectError(await purge(request, alice, 'boards', UNKNOWN_ID), 404, BOARD_NOT_IN_TRASH);

      // Membre : 403 sur une carte et une liste de la corbeille, 403 « propriétaire » sur un tableau.
      await expectError(await purge(request, bob, 'cards', trashedOne.id), 403, MEMBER_FORBIDDEN);
      await expectError(await purge(request, bob, 'lists', x.lists[1].id), 403, MEMBER_FORBIDDEN);
      await expectError(await purge(request, bob, 'boards', z.board.id), 403, OWNER_ONLY);

      // Admin : jamais le tableau (403), et la corbeille des tableaux de l'accueil est vide.
      await expectError(await purge(request, carla, 'boards', z.board.id), 403, OWNER_ONLY);
      const carlaTrash = await call(request, carla, 'GET', '/api/trash/boards');
      expect(await carlaTrash.json(), 'l’accueil ne propose jamais le tableau d’un autre').toEqual(
        [],
      );

      // Eve (non-membre) : réponses identiques à celles d'un identifiant inexistant.
      const missing = {
        boards: await shape(await purge(request, eve, 'boards', UNKNOWN_ID)),
        cards: await shape(await purge(request, eve, 'cards', UNKNOWN_ID)),
        lists: await shape(await purge(request, eve, 'lists', UNKNOWN_ID)),
      };
      expect(missing.cards).toMatchObject({ body: { error: NOT_IN_TRASH }, status: 404 });
      expect(missing.lists).toMatchObject({ body: { error: NOT_IN_TRASH }, status: 404 });
      expect(missing.boards).toMatchObject({ body: { error: BOARD_NOT_IN_TRASH }, status: 404 });
      for (const [kind, id] of [
        ['cards', trashedOne.id],
        ['cards', inY.id],
        ['lists', x.lists[1].id],
        ['boards', z.board.id],
        ['boards', y.board.id],
      ] as const) {
        expect(await shape(await purge(request, eve, kind, id)), `Eve : ${kind}/${id}`).toEqual(
          missing[kind],
        );
      }

      // Identifiant non numérique (E12) : 404 board-service ; côté Symfony, seulement un refus.
      for (const kind of ['cards', 'lists', 'boards'] as const) {
        const response = await purge(request, alice, kind, 'abc');
        if (byT5({ board: true, symfony: false })) {
          await expectError(response, 404, NOT_FOUND);
        } else {
          expect(response.ok(), `DELETE /api/trash/${kind}/abc refusé`).toBe(false);
        }
      }

      expect(await snapshot(), 'aucune écriture sur un refus').toEqual(before);
    },
  );

  test(
    'SC-TRASH-016 — admin rétrogradé en membre pendant que la corbeille est ouverte : confirmation puis toast 403 « Seuls les administrateurs… », la carte reste dans la corbeille',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-016-B', 'Alice');
      const carla = await createBoardAccount(request, 'SC-TRASH-016-B', 'Carla');
      const { board, lists } = await t5Board(request, alice, [secret('liste')]);
      await apiAddExistingMember(request, alice, board.id, carla, 'admin');
      const title = secret('carte');
      const card = await trashedCard(request, alice, lists[0].id, title, secretFile('pj'));

      await openBoard(page, carla, board.id);
      await openBoardTrash(page, board.id);
      const row = trashRow(page, title);
      const button = row.getByRole('button', { name: 'Supprimer définitivement la carte' });
      await expect(button, 'admin : bouton proposé').toBeVisible();

      const demoted = await call(
        request,
        alice,
        'PATCH',
        `/api/boards/${board.id}/members/${carla.user.id}`,
        { role: 'member' },
      );
      expect(demoted.status()).toBe(200);

      const response = await confirmPurge(page, button, 'cards', card.id, title);
      expect(response.status()).toBe(403);
      expect(await response.json()).toEqual({ error: MEMBER_FORBIDDEN });
      await expectToast(page, MEMBER_FORBIDDEN);
      await expect(row).toBeVisible();
      expect((await boardTrash(request, alice, board.id)).cards.map((c) => c.id)).toEqual([
        card.id,
      ]);
    },
  );

  test(
    'SC-TRASH-016 — élément déjà purgé par un autre utilisateur : confirmation puis toast 404 « Cet élément n’est pas dans la corbeille. »',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-TRASH-016-C', 'Alice');
      const carla = await createBoardAccount(request, 'SC-TRASH-016-C', 'Carla');
      const { board, lists } = await t5Board(request, alice, [secret('liste')]);
      await apiAddExistingMember(request, alice, board.id, carla, 'admin');
      const title = secret('carte');
      const card = await trashedCard(request, alice, lists[0].id, title, secretFile('pj'));
      const other = await trashedCard(request, alice, lists[0].id, secret('autre'));

      await openBoard(page, carla, board.id);
      await openBoardTrash(page, board.id);
      const row = trashRow(page, title);
      await expect(row).toBeVisible();

      // Alice purge la carte pendant que la corbeille de Carla est affichée.
      await purged(request, alice, 'cards', card.id);

      const response = await confirmPurge(
        page,
        row.getByRole('button', { name: 'Supprimer définitivement la carte' }),
        'cards',
        card.id,
        title,
      );
      expect(response.status()).toBe(404);
      expect(await response.json()).toEqual({ error: NOT_IN_TRASH });
      await expectToast(page, NOT_IN_TRASH);
      expect((await boardTrash(request, alice, board.id)).cards.map((c) => c.id)).toEqual([
        other.id,
      ]);
    },
  );
});
