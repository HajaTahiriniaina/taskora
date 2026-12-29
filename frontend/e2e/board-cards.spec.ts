import { expect } from '@playwright/test';

import {
  boardTile,
  createBoardAccount,
  dismissToast,
  expectT1Upstream,
  expectToast,
  suffix,
  waitApi,
} from './support/boards';
import {
  activities,
  activitiesOfType,
  addMember,
  api,
  attach,
  boardWithLists,
  call,
  CardDetailDto,
  cardHeadings,
  cardModal,
  cardTile,
  column,
  contiguous,
  createCard,
  createCards,
  createList,
  dragAndDrop,
  expectError,
  expectNotificationsExactly,
  expectT2Upstream,
  filePayload,
  getCard,
  gotoBoard,
  gotoCard,
  headings,
  openBoard,
  openCardByUrl,
  openCardFromBoard,
  patchCard,
  positions,
  reloadBoard,
  test,
  textFile,
  waitNotifications,
} from './support/cards';
import { expectAttachmentT2Backend } from './support/notif-attach';
import { storeSession } from './support/session';

// Cycle de vie, déplacement, assignation et étiquettes des cartes (docs/specs/cards.md), tranche T2.

const ARCHIVED_TARGET = 'Impossible de déplacer une carte vers une liste archivée.';
const IN_TRASH = 'Cet élément est dans la corbeille.';
const NOT_FOUND = 'Ressource introuvable.';
const NOT_MEMBER = "Cet utilisateur n'est pas membre du tableau.";

/** Clés d'une fiche (schémas Card et CardDetail du contrat). */
const DETAIL_KEYS = [
  'archivedAt',
  'assignees',
  'attachmentCount',
  'attachments',
  'checklist',
  'checklistDone',
  'checklistTotal',
  'commentCount',
  'comments',
  'completed',
  'cover',
  'coverAttachmentId',
  'coverImage',
  'createdAt',
  'createdBy',
  'customValues',
  'description',
  'dueDate',
  'id',
  'labelIds',
  'listArchived',
  'listId',
  'listTitle',
  'number',
  'position',
  'priority',
  'title',
];

test.describe('Cartes — cycle de vie', () => {
  test(
    'SC-CARD-001 — « Ajouter une carte » : numéro 42, position 5, créateur, activité created ; limites du titre et liste archivée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-001', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Réserve', 'À corriger']);
      const [stock, list] = lists;
      await createCards(
        request,
        alice,
        stock.id,
        Array.from({ length: 36 }, (_, i) => `Réserve ${i + 1}`),
      );
      const before = await createCards(request, alice, list.id, ['A', 'B', 'C', 'D', 'E']);
      expect(before.at(-1)!.number).toBe(41);

      await openBoard(page, alice, board.id);
      const target = column(page, 'À corriger');
      await expect(cardHeadings(target)).toHaveText(headings(before));
      await target.getByRole('button', { name: 'Ajouter une carte' }).click();
      await target.getByRole('textbox').fill('Corriger le login');
      const created = waitApi(page, 'POST', `/api/lists/${list.id}/cards`);
      await target.getByRole('textbox').press('Enter');
      const response = await created;

      expect(response.status()).toBe(201);
      expectT2Upstream(response);
      const card = (await response.json()) as CardDetailDto;
      expect(card).toMatchObject({
        assignees: [],
        attachmentCount: 0,
        checklistDone: 0,
        checklistTotal: 0,
        commentCount: 0,
        labelIds: [],
        listId: list.id,
        number: 42,
        position: 5,
        priority: 'none',
        title: 'Corriger le login',
      });
      await expect(cardHeadings(target)).toHaveText(headings([...before, card]));
      await openCardFromBoard(page, card.id, 'Corriger le login');
      await expect(cardModal(page)).toContainText(`Créée par ${alice.name}`);
      await expect(cardModal(page)).toContainText('a ajouté cette carte à À corriger');

      expect((await getCard(request, alice, card.id)).createdBy?.id).toBe(alice.user.id);
      const history = await activities(request, alice, card.id);
      expect(history.map((a) => [a.type, a.data, a.actor.id])).toEqual([
        ['created', { list: 'À corriger' }, alice.user.id],
      ]);

      const url = `/api/lists/${list.id}/cards`;
      await expectError(
        await call(request, alice, 'POST', url, { title: '  ' }),
        400,
        'Le champ "title" est obligatoire.',
      );
      expect((await createCard(request, alice, list.id, 'x'.repeat(300))).title).toBe(
        'x'.repeat(255),
      );
      await api(request, alice, 'POST', `/api/lists/${stock.id}/archive`, 200);
      expect((await createCard(request, alice, stock.id, 'Dans une liste archivée')).listId).toBe(
        stock.id,
      );
    },
  );

  test(
    'SC-CARD-004 — fiche carte ouverte par ?card=<id> : détail complet et ordonné ; archivée lisible, corbeille introuvable',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-004', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-004', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, ['À faire', 'Jetable']);
      await addMember(request, alice, board.id, bob);
      const card = await createCard(request, alice, lists[0].id, 'Fiche complète');
      const label = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/labels`,
        201,
        { color: '#ef4444', name: 'Bloquant' },
      );
      const field = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/boards/${board.id}/custom-fields`,
        201,
        { name: 'Client', type: 'text' },
      );
      await patchCard(request, alice, card.id, {
        description: '<p>Description de référence</p>',
        labelIds: [label.id],
      });
      await api(request, alice, 'POST', `/api/cards/${card.id}/assignees`, 200, {
        userId: bob.user.id,
      });
      await api(request, alice, 'PUT', `/api/cards/${card.id}/custom-fields/${field.id}`, 200, {
        value: 'ACME',
      });
      const first = await api<{ id: number }>(
        request,
        alice,
        'POST',
        `/api/cards/${card.id}/checklist`,
        201,
        { content: 'Écrire' },
      );
      await api(request, alice, 'POST', `/api/cards/${card.id}/checklist`, 201, {
        content: 'Relire',
      });
      await api(request, alice, 'PATCH', `/api/checklist/${first.id}`, 200, { done: true });
      const older = await api<{ createdAt: string }>(
        request,
        alice,
        'POST',
        `/api/cards/${card.id}/comments`,
        201,
        { content: '<p>Premier avis</p>' },
      );
      await attach(request, alice, card.id, textFile('ancien.txt'));
      // Les dates sont à la seconde : la suite doit tomber dans une seconde ultérieure.
      await expect
        .poll(() => Date.now() - new Date(older.createdAt).getTime(), { intervals: [100] })
        .toBeGreaterThan(1_100);
      await api(request, bob, 'POST', `/api/cards/${card.id}/comments`, 201, {
        content: '<p>Second avis</p>',
      });
      await attach(request, alice, card.id, textFile('recent.txt'));

      const detail = await openCardByUrl(page, alice, board.id, card.id).then(() =>
        getCard(request, alice, card.id),
      );
      expect(Object.keys(detail).sort()).toEqual(DETAIL_KEYS);
      expect(detail).toMatchObject({
        attachmentCount: 2,
        checklistDone: 1,
        checklistTotal: 2,
        commentCount: 2,
        customValues: { [field.id]: 'ACME' },
        labelIds: [label.id],
        listArchived: false,
        listTitle: 'À faire',
      });
      expect(detail.comments.map((c) => c.content)).toEqual([
        '<p>Second avis</p>',
        '<p>Premier avis</p>',
      ]);
      expect(detail.checklist.map((i) => [i.content, i.position, i.done])).toEqual([
        ['Écrire', 0, true],
        ['Relire', 1, false],
      ]);
      expect(detail.attachments.map((a) => a.name)).toEqual(['recent.txt', 'ancien.txt']);

      const modal = cardModal(page);
      await expect(modal.getByRole('textbox', { name: 'Titre de la carte' })).toHaveValue(
        'Fiche complète',
      );
      await expect(modal.getByRole('combobox', { name: 'Liste de la carte' })).toContainText(
        'À faire',
      );
      await expect(modal).toContainText('Description de référence');
      await expect(modal).toContainText('Bloquant');
      await expect(modal.getByLabel('Client')).toHaveValue('ACME');
      await expect(modal.getByRole('checkbox', { name: 'Écrire' })).toBeChecked();
      await expect(modal.getByRole('checkbox', { name: 'Relire' })).not.toBeChecked();
      await expect(
        modal.getByRole('link', { name: /\.txt$/ }).and(modal.locator('.f-name')),
      ).toHaveText(['recent.txt', 'ancien.txt']);
      await expect(modal.getByRole('article')).toHaveText([/Second avis/, /Premier avis/]);

      await api(request, alice, 'POST', `/api/cards/${card.id}/archive`, 200);
      expect((await getCard(request, alice, card.id)).archivedAt).not.toBeNull();
      await api(request, alice, 'DELETE', `/api/cards/${card.id}`, 204);
      await expectError(await call(request, alice, 'GET', `/api/cards/${card.id}`), 404, IN_TRASH);
      const other = await createCard(request, alice, lists[1].id, 'Avec sa liste');
      await api(request, alice, 'DELETE', `/api/lists/${lists[1].id}`, 204);
      await expectError(await call(request, alice, 'GET', `/api/cards/${other.id}`), 404, IN_TRASH);
    },
  );

  test(
    'SC-CARD-005 — renommer et décrire dans la fiche (éditeur riche, Ctrl + Entrée) : description nettoyée, activités ; limites',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-005', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Ancien titre');
      const url = `/api/cards/${card.id}`;

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      const title = modal.getByRole('textbox', { name: 'Titre de la carte' });
      await title.fill('Nouveau titre');
      const renamed = waitApi(page, 'PATCH', url);
      await title.press('Enter');
      const renameResponse = await renamed;
      expect(renameResponse.status()).toBe(200);
      expectT2Upstream(renameResponse);

      await modal.getByRole('button', { name: 'Ajoutez une description plus détaillée…' }).click();
      const editor = modal.locator('.ProseMirror');
      await expect(editor).toBeFocused();
      await page.keyboard.type('Texte <script>alert(1)</script>');
      const described = waitApi(page, 'PATCH', url);
      await page.keyboard.press('Control+Enter');
      const descriptionResponse = await described;
      expect(descriptionResponse.status()).toBe(200);
      expectT2Upstream(descriptionResponse);
      // Saisi au clavier : du texte, jamais une balise.
      await expect(modal.locator('tk-rich-view')).toContainText('<script>alert(1)</script>');
      await expect(modal.locator('tk-rich-view script')).toHaveCount(0);

      // Corps hostile envoyé directement à l'API : balise supprimée avant stockage.
      const cleaned = await patchCard(request, alice, card.id, {
        description: '<p>Texte <script>alert(1)</script></p>',
      });
      expect(cleaned.description).toContain('Texte');
      expect(cleaned.description).not.toContain('<script');
      expect(await activitiesOfType(request, alice, card.id, 'renamed')).toEqual([
        { from: 'Ancien titre', to: 'Nouveau titre' },
      ]);
      const count = (await activitiesOfType(request, alice, card.id, 'description')).length;
      expect(count).toBe(2);
      await patchCard(request, alice, card.id, { description: cleaned.description });
      expect(await activitiesOfType(request, alice, card.id, 'description')).toHaveLength(count);
      await expectError(
        await call(request, alice, 'PATCH', url, { title: '' }),
        400,
        'Le champ "title" est obligatoire.',
      );
      expect(
        (await patchCard(request, alice, card.id, { description: '<p></p>' })).description,
      ).toBe(null);
      expect((await getCard(request, alice, card.id)).title).toBe('Nouveau titre');
    },
  );

  test(
    'SC-CARD-006 — glisser-déposer dans la même liste : B en position 3, positions contiguës, ni activité moved ni notification ; bornes',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-006', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-006', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, ['Ordre', 'Témoins']);
      await addMember(request, alice, board.id, bob);
      const list = lists[0];
      const cards = await createCards(request, alice, list.id, [
        'Alpha',
        'Bravo',
        'Charlie',
        'Delta',
        'Echo',
      ]);
      const bravo = cards[1];
      await api(request, alice, 'POST', `/api/cards/${bravo.id}/assignees`, 200, {
        userId: bob.user.id,
      });

      await openBoard(page, alice, board.id);
      const target = column(page, 'Ordre');
      await expect(cardHeadings(target)).toHaveText(headings(cards));
      const moved = waitApi(page, 'POST', `/api/cards/${bravo.id}/move`);
      await dragAndDrop(page, cardTile(target, 'Bravo'), cardTile(target, 'Delta'), { y: 0.7 });
      const response = await moved;

      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect(response.request().postDataJSON()).toEqual({ listId: list.id, position: 3 });
      expect(await response.json()).toEqual({ id: bravo.id, listId: list.id, position: 3 });
      const expected = ['Alpha', 'Charlie', 'Delta', 'Bravo', 'Echo'];
      const shown = expected.map((t) => new RegExp(t));
      await expect(cardHeadings(target)).toHaveText(shown);
      await reloadBoard(page, board.id);
      await expect(cardHeadings(target)).toHaveText(shown);
      expect(await positions(request, alice, list.id)).toEqual(contiguous(expected));

      const move = async (position: number) =>
        api<{ position: number }>(request, alice, 'POST', `/api/cards/${bravo.id}/move`, 200, {
          listId: list.id,
          position,
        });
      expect((await move(3)).position, 'même position').toBe(3);
      expect(await positions(request, alice, list.id)).toEqual(contiguous(expected));
      expect((await move(99)).position).toBe(4);
      expect(await positions(request, alice, list.id)).toEqual(
        contiguous(['Alpha', 'Charlie', 'Delta', 'Echo', 'Bravo']),
      );
      expect((await move(-3)).position).toBe(0);
      expect(await positions(request, alice, list.id)).toEqual(
        contiguous(['Bravo', 'Alpha', 'Charlie', 'Delta', 'Echo']),
      );
      expect(await activitiesOfType(request, alice, bravo.id, 'moved')).toEqual([]);
      await expectNotificationsExactly(
        request,
        { actor: alice, listId: lists[1].id },
        bob,
        board.id,
        'card_moved',
        [],
        'déplacement dans la même liste',
      );
    },
  );

  test(
    'SC-CARD-007 — glisser-déposer entre colonnes : positions des deux listes, activité moved, notification card_moved ; refus (E27)',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-007', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-007', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, [
        'À faire',
        'En cours',
        'Rangée',
        'Jetée',
      ]);
      const [todo, doing, archived, trashed] = lists;
      await addMember(request, alice, board.id, bob);
      const source = await createCards(request, alice, todo.id, ['Un', 'Tache X', 'Trois']);
      await createCards(request, alice, doing.id, ['Quatre', 'Cinq']);
      const x = source[1];
      await api(request, alice, 'POST', `/api/cards/${x.id}/assignees`, 200, {
        userId: bob.user.id,
      });
      await api(request, alice, 'POST', `/api/lists/${archived.id}/archive`, 200);
      await api(request, alice, 'DELETE', `/api/lists/${trashed.id}`, 204);

      await openBoard(page, alice, board.id);
      await expect(cardHeadings(column(page, 'En cours'))).toHaveCount(2);
      await expect(cardHeadings(column(page, 'À faire'))).toHaveCount(3);
      const moved = waitApi(page, 'POST', `/api/cards/${x.id}/move`);
      await dragAndDrop(
        page,
        cardTile(column(page, 'À faire'), 'Tache X'),
        cardTile(column(page, 'En cours'), 'Quatre'),
        { y: 0.25 },
      );
      const response = await moved;

      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect(response.request().postDataJSON()).toEqual({ listId: doing.id, position: 0 });
      expect(await response.json()).toEqual({ id: x.id, listId: doing.id, position: 0 });
      await expect(cardHeadings(column(page, 'À faire'))).toHaveText([/Un/, /Trois/]);
      await expect(cardHeadings(column(page, 'En cours'))).toHaveText([
        /Tache X/,
        /Quatre/,
        /Cinq/,
      ]);
      await reloadBoard(page, board.id);
      await expect(cardHeadings(column(page, 'En cours'))).toHaveText([
        /Tache X/,
        /Quatre/,
        /Cinq/,
      ]);
      expect(await positions(request, alice, todo.id)).toEqual(contiguous(['Un', 'Trois']));
      expect(await positions(request, alice, doing.id)).toEqual(
        contiguous(['Tache X', 'Quatre', 'Cinq']),
      );
      expect(await activitiesOfType(request, alice, x.id, 'moved')).toEqual([
        { from: 'À faire', to: 'En cours' },
      ]);
      expect(await waitNotifications(request, bob, board.id, 3)).toContainEqual({
        message: `${alice.name} a déplacé « Tache X » vers « En cours »`,
        type: 'card_moved',
      });

      const url = `/api/cards/${x.id}/move`;
      const move = (listId: number, position = 0) =>
        call(request, alice, 'POST', url, { listId, position });
      await expectError(await move(archived.id), 400, ARCHIVED_TARGET);
      await expectError(await move(trashed.id), 404, IN_TRASH);
      await expectError(await move(999_999_999), 404, NOT_FOUND);
      const other = await boardWithLists(request, alice, ['Ailleurs']);
      const foreign = await move(other.lists[0].id);
      // E27 (ordre de travail §1.3) : liste d'un autre tableau, 404.
      await expectError(foreign, 404, NOT_FOUND);
      expect(await positions(request, alice, doing.id), 'aucune écriture après un refus').toEqual(
        contiguous(['Tache X', 'Quatre', 'Cinq']),
      );

      const end = await move(todo.id, 99);
      expect(await end.json()).toEqual({ id: x.id, listId: todo.id, position: 2 });
      await api(request, alice, 'POST', `/api/cards/${x.id}/archive`, 200);
      await expectError(await move(doing.id), 400, 'Restaurez la carte avant de la déplacer.');
    },
  );

  test(
    'SC-CARD-009 — menu Membres de la fiche : assigner puis désassigner, activités, notification card_assigned (jamais à l’acteur) ; refus (E28)',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-009', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-009', 'Bob');
      const eve = await createBoardAccount(request, 'SC-CARD-009', 'Eve');
      const { board, lists } = await boardWithLists(request, alice, ['À faire', 'Témoins']);
      await addMember(request, alice, board.id, bob);
      const card = await createCard(request, alice, lists[0].id, 'Mission');
      const url = `/api/cards/${card.id}/assignees`;

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      await modal.getByRole('button', { name: 'Assigner des membres' }).click();
      const option = (name: string) =>
        modal.locator('.popover').getByRole('button', { name: new RegExp(name) });
      const toggle = async (name: string, userId: number) => {
        const toggled = waitApi(page, 'POST', url);
        await option(name).click();
        const response = await toggled;
        expect(response.status()).toBe(200);
        expectT2Upstream(response);
        expect(response.request().postDataJSON()).toEqual({ userId });
        return ((await response.json()) as CardDetailDto).assignees.map((a) => a.id);
      };

      expect(await toggle(bob.name, bob.user.id)).toEqual([bob.user.id]);
      const assigned = {
        message: `${alice.name} vous a assigné la carte « Mission »`,
        type: 'card_assigned',
      };
      expect(
        (await waitNotifications(request, bob, board.id, 2)).filter(
          (n) => n.type === 'card_assigned',
        ),
      ).toEqual([assigned]);
      expect(await toggle(bob.name, bob.user.id)).toEqual([]);
      expect(await toggle(alice.name, alice.user.id)).toEqual([alice.user.id]);
      await expect(modal).toContainText('a rejoint cette carte');
      expect(await activitiesOfType(request, alice, card.id, 'member_added')).toEqual([
        { name: alice.name },
        { name: bob.name },
      ]);
      expect(await activitiesOfType(request, alice, card.id, 'member_removed')).toEqual([
        { name: bob.name },
      ]);

      // Désassigner ne notifie pas ; s'assigner soi-même ne notifie pas.
      await expectNotificationsExactly(
        request,
        { actor: alice, listId: lists[1].id },
        bob,
        board.id,
        'card_assigned',
        [assigned.message],
        'Bob : une seule assignation',
      );
      await expectNotificationsExactly(
        request,
        { actor: bob, listId: lists[1].id },
        alice,
        board.id,
        'card_assigned',
        [],
        'Alice : assignée par elle-même',
      );

      await expectError(
        await call(request, alice, 'POST', url, { userId: eve.user.id }),
        400,
        NOT_MEMBER,
      );
      // E28 : un identifiant inexistant répond comme un non-membre.
      await expectError(
        await call(request, alice, 'POST', url, { userId: 999_999_999 }),
        400,
        NOT_MEMBER,
      );
      expect((await getCard(request, alice, card.id)).assignees.map((a) => a.id)).toEqual([
        alice.user.id,
      ]);
    },
  );

  test(
    'SC-CARD-010 — étiquettes depuis la fiche : seules celles du tableau proposées ; une étiquette étrangère envoyée à l’API est ignorée',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-010', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const other = await boardWithLists(request, alice, ['Ailleurs']);
      const addLabel = (boardId: number, name: string, color: string) =>
        api<{ id: number }>(request, alice, 'POST', `/api/boards/${boardId}/labels`, 201, {
          color,
          name,
        });
      const one = await addLabel(board.id, 'Première', '#ef4444');
      const two = await addLabel(board.id, 'Seconde', '#22c55e');
      const nine = await addLabel(other.board.id, 'Étrangère', '#6366f1');
      const card = await createCard(request, alice, lists[0].id, 'Étiquetée');
      await patchCard(request, alice, card.id, { labelIds: [two.id] });
      const url = `/api/cards/${card.id}`;

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      await modal.getByRole('button', { name: 'Gérer les étiquettes' }).click();
      const popover = modal.locator('.popover');
      await expect(popover.getByRole('button', { name: 'Première' })).toBeVisible();
      await expect(popover.getByRole('button', { name: 'Étrangère' })).toHaveCount(0);
      for (const [name, sent] of [
        ['Première', [two.id, one.id]],
        ['Seconde', [one.id]],
      ] as const) {
        const patched = waitApi(page, 'PATCH', url);
        await popover.getByRole('button', { name }).click();
        const response = await patched;
        expect(response.status()).toBe(200);
        expectT2Upstream(response);
        expect(response.request().postDataJSON()).toEqual({ labelIds: sent });
        await expect(modal.locator('span.label')).toHaveCount(sent.length);
      }
      await reloadBoard(page, board.id);
      await expect(cardTile(page, 'Étiquetée')).toContainText('Première');
      await expect(cardTile(page, 'Étiquetée')).not.toContainText('Seconde');

      await patchCard(request, alice, card.id, { labelIds: [two.id] });
      const result = await patchCard(request, alice, card.id, { labelIds: [one.id, nine.id] });
      expect(result.labelIds).toEqual([one.id]);
      const history = (await activities(request, alice, card.id)).slice(0, 2);
      expect(history.map((a) => [a.type, a.data]).sort()).toEqual([
        ['label_added', { color: '#ef4444', name: 'Première' }],
        ['label_removed', { color: '#22c55e', name: 'Seconde' }],
      ]);
    },
  );
});

test.describe('Cartes — parcours depuis l’accueil', () => {
  test(
    'SC-BOARD-023 — accueil → nouveau tableau → carte → pièce jointe : compteurs de l’accueil, relecture après rechargement, renommage, numérotation poursuivie',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-BOARD-023', 'Alice');
      const boardTitle = `E2E Parcours ${suffix()}`;
      const counters = (cards: number) =>
        expect(boardTile(page, boardTitle)).toContainText(`4 listes · ${cards} cartes`);
      /** Recharge l'accueil et vérifie le compteur servi puis affiché. */
      const reloadHome = async (boardId: number, cards: number) => {
        const home = waitApi(page, 'GET', '/api/boards');
        await page.reload();
        const response = await home;
        expect(response.status()).toBe(200);
        expectT1Upstream(response);
        const boards = (await response.json()) as { cardCount: number; id: number }[];
        expect(boards.find((b) => b.id === boardId)?.cardCount).toBe(cards);
        await counters(cards);
      };
      const backHome = async (boardId: number, cards: number) => {
        await page.getByRole('link', { name: 'Retour aux tableaux' }).click();
        await expect(page).toHaveURL(/\/boards$/);
        await counters(cards);
        await reloadHome(boardId, cards);
      };
      /** Ajoute une carte par la colonne « À faire ». */
      const addCard = async (title: string) => {
        const target = column(page, 'À faire');
        await target.getByRole('button', { name: 'Ajouter une carte' }).click();
        await target.getByRole('textbox').fill(title);
        const created = waitApi(page, 'POST', /^\/api\/lists\/\d+\/cards$/);
        await target.getByRole('textbox').press('Enter');
        const response = await created;
        expect(response.status()).toBe(201);
        expectT2Upstream(response);
        await target.getByRole('button', { name: 'Annuler' }).click();
        return (await response.json()) as CardDetailDto;
      };

      await storeSession(page, alice);
      await page.goto('/boards');
      await page.getByRole('button', { name: 'Nouveau tableau' }).click();
      await page.getByLabel('Titre du tableau').fill(boardTitle);
      const createdBoard = waitApi(page, 'POST', '/api/boards');
      const shell = waitApi(page, 'GET', /^\/api\/boards\/\d+$/);
      await page.getByRole('button', { name: 'Créer le tableau' }).click();
      const boardResponse = await createdBoard;
      expect(boardResponse.status()).toBe(201);
      expectT1Upstream(boardResponse);
      const board = (await boardResponse.json()) as { id: number };
      const shellResponse = await shell;
      expect(new URL(shellResponse.url()).pathname).toBe(`/api/boards/${board.id}`);
      expect(shellResponse.status()).toBe(200);
      expectT1Upstream(shellResponse);
      await expectToast(page, 'Tableau créé 🎉');

      const card = await addCard('Carte du parcours');
      expect(card.number, 'première carte du tableau neuf').toBe(1);
      await expect(cardHeadings(column(page, 'À faire'))).toHaveText(['#1 Carte du parcours']);
      await backHome(board.id, 1);

      // Pièce jointe depuis la fiche : l'historique se met à jour sans rechargement.
      const attachment = 'devis.txt';
      await gotoBoard(page, board.id);
      await openCardFromBoard(page, card.id, 'Carte du parcours');
      const modal = cardModal(page);
      const uploaded = waitApi(page, 'POST', `/api/cards/${card.id}/attachments`);
      const refreshed = page.waitForResponse(
        async (r) =>
          new URL(r.url()).pathname === `/api/cards/${card.id}/activity` &&
          ((await r.json()) as { items: { type: string }[] }).items.some(
            (a) => a.type === 'attachment',
          ),
      );
      const chooser = page.waitForEvent('filechooser');
      await modal.getByRole('button', { name: 'Pièce jointe' }).click();
      await (await chooser).setFiles(filePayload(textFile(attachment)));
      const upload = await uploaded;
      expect(upload.status()).toBe(201);
      expectAttachmentT2Backend(upload);
      expectT2Upstream(await refreshed);
      await expect(modal.getByRole('link', { exact: true, name: attachment })).toBeVisible();
      await expect(modal).toContainText(`a joint ${attachment} à cette carte`);

      // Relu après rechargement de la fiche.
      const detail = await gotoCard(page, board.id, card.id);
      expect(detail.attachmentCount).toBe(1);
      expect(detail.attachments.map((a) => a.name)).toEqual([attachment]);
      await expect(modal.getByRole('link', { exact: true, name: attachment })).toBeVisible();
      await expect(modal).toContainText(`a joint ${attachment} à cette carte`);
      expect(
        (await activities(request, alice, card.id)).map((a) => [a.type, a.data, a.actor.id]),
      ).toEqual([
        ['attachment', { name: attachment }, alice.user.id],
        ['created', { list: 'À faire' }, alice.user.id],
      ]);
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
      await expect(cardTile(page, 'Carte du parcours').getByTitle('Pièces jointes')).toHaveText(
        '1',
      );

      // Renommer, puis poursuivre la numérotation sur le même tableau.
      await openCardFromBoard(page, card.id, 'Carte du parcours');
      const renamed = `Carte relue ${suffix()}`;
      const title = modal.getByRole('textbox', { name: 'Titre de la carte' });
      await title.fill(renamed);
      const patched = waitApi(page, 'PATCH', `/api/cards/${card.id}`);
      await title.press('Enter');
      const response = await patched;
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      expect((await response.json()) as CardDetailDto).toMatchObject({
        attachmentCount: 1,
        number: 1,
        title: renamed,
      });
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();

      const added = await addCard('Carte suivante');
      expect(added.number, 'numéro suivant, sans collision').toBe(2);
      expect(added.position).toBe(1);
      const stored = await api<{ items: { number: number }[] }>(
        request,
        alice,
        'GET',
        `/api/lists/${card.listId}/cards?limit=200`,
        200,
      );
      expect(stored.items.map((c) => c.number)).toEqual([1, 2]);
      await reloadBoard(page, board.id);
      await expect(cardHeadings(column(page, 'À faire'))).toHaveText([
        `#1 ${renamed}`,
        '#2 Carte suivante',
      ]);
      await openCardFromBoard(page, card.id, renamed);
      await expect(title).toHaveValue(renamed);
      await expect(modal.getByRole('link', { exact: true, name: attachment })).toBeVisible();
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
      await backHome(board.id, 2);
    },
  );
});

test.describe('Cartes — fichiers glissés et lien direct', () => {
  test(
    'SC-CARD-026 — deux fichiers déposés sur une carte du tableau : barre de progression, deux pièces jointes, compteur à jour',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-026', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Cible');
      const uploadPath = `/api/cards/${card.id}/attachments`;
      let release!: () => void;
      const gate = new Promise<void>((resolve) => (release = resolve));
      // Les envois sont retenus le temps d'observer la progression, puis relâchés intacts.
      await page.route(`**${uploadPath}`, async (route) => {
        await gate;
        await route.continue();
      });

      await openBoard(page, alice, board.id);
      const tile = cardTile(page, 'Cible');
      const files = await page.evaluateHandle(() => {
        const data = new DataTransfer();
        data.items.add(new File(['un'], 'un.txt', { type: 'text/plain' }));
        data.items.add(new File(['deux'], 'deux.txt', { type: 'text/plain' }));
        return data;
      });
      const uploads: number[] = [];
      page.on('response', (r) => {
        if (new URL(r.url()).pathname === uploadPath && r.request().method() === 'POST') {
          expectAttachmentT2Backend(r);
          uploads.push(r.status());
        }
      });
      for (const type of ['dragenter', 'dragover', 'drop'])
        await tile.dispatchEvent(type, { dataTransfer: files });
      await expect(
        tile.getByRole('progressbar', { name: 'Envoi des pièces jointes' }),
      ).toBeVisible();
      release();

      await expect.poll(() => uploads).toEqual([201, 201]);
      await expect(tile.getByRole('progressbar')).toHaveCount(0);
      await expect(tile.getByTitle('Pièces jointes')).toHaveText('2');
      await reloadBoard(page, board.id);
      await expect(tile.getByTitle('Pièces jointes')).toHaveText('2');
      const detail = await getCard(request, alice, card.id);
      expect(detail.attachmentCount).toBe(2);
      expect(detail.attachments.map((a) => a.name).sort()).toEqual(['deux.txt', 'un.txt']);
    },
  );

  test(
    'SC-CARD-028 — lien direct /boards/{id}?card=<id> : fiche ouverte, fermeture, copie du lien ; carte supprimée ou inaccessible : message et tableau',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-028', 'Alice');
      const carla = await createBoardAccount(request, 'SC-CARD-028', 'Carla');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Lien direct');
      const gone = await createCard(request, alice, lists[0].id, 'Supprimée');
      await api(request, alice, 'DELETE', `/api/cards/${gone.id}`, 204);
      const private_ = await boardWithLists(request, carla, ['Privée']);
      const secret = await createCard(request, carla, private_.lists[0].id, `Secret ${suffix()}`);
      // Presse-papiers simulé : indisponible hors origine sûre (pile de test en HTTP).
      await page.addInitScript(() => {
        Object.defineProperty(navigator, 'clipboard', {
          configurable: true,
          value: {
            writeText: (text: string) => {
              document.documentElement.dataset['copied'] = text;
              return Promise.resolve();
            },
          },
        });
      });

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      await expect(modal.getByRole('textbox', { name: 'Titre de la carte' })).toHaveValue(
        'Lien direct',
      );
      await modal.getByTitle('Copier le lien de la carte').click();
      await expectToast(page, `Lien de la carte #${card.number} copié`);
      const origin = new URL(page.url()).origin;
      await expect(page.locator('html')).toHaveAttribute(
        'data-copied',
        `${origin}/boards/${board.id}?card=${card.id}`,
      );
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
      await expect(modal).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}$`));
      await openCardFromBoard(page, card.id, 'Lien direct');
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}\\?card=${card.id}$`));

      for (const [id, message] of [
        [gone.id, IN_TRASH],
        [secret.id, NOT_FOUND],
      ] as const) {
        const detail = waitApi(page, 'GET', `/api/cards/${id}`);
        await page.goto(`/boards/${board.id}?card=${id}`);
        const response = await detail;
        expect(response.status()).toBe(404);
        expectT2Upstream(response);
        await expectToast(page, message);
        await expect(cardModal(page)).toHaveCount(0);
        await expect(page).toHaveURL(new RegExp(`/boards/${board.id}$`));
        await expect(cardTile(page, 'Lien direct')).toBeVisible();
      }
    },
  );

  test(
    'SC-CARD-028 — limite : carte d’un autre tableau (dont l’utilisateur est membre) : message d’erreur et tableau affiché, pas sa fiche',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-028', 'Bea');
      const here = await boardWithLists(request, alice, ['Ici']);
      await createCard(request, alice, here.lists[0].id, 'Carte du tableau');
      const there = await boardWithLists(request, alice, ['Là-bas']);
      const foreign = await createCard(request, alice, there.lists[0].id, 'Carte d’ailleurs');

      await openBoard(page, alice, here.board.id);
      const detail = waitApi(page, 'GET', `/api/cards/${foreign.id}`);
      await page.goto(`/boards/${here.board.id}?card=${foreign.id}`);
      expectT2Upstream(await detail);
      await expect(cardTile(page, 'Carte du tableau')).toBeVisible();
      await expect(page.getByRole('alert'), 'message d’erreur attendu').toBeVisible();
      await expect(cardModal(page), 'la fiche d’un autre tableau ne s’ouvre pas').toHaveCount(0);
      // Même message que pour une carte inexistante (aucune fuite d'existence), `card` retiré.
      await expectToast(page, NOT_FOUND);
      await expect(page).toHaveURL(new RegExp(`/boards/${here.board.id}$`));

      await dismissToast(page, NOT_FOUND);
      const unknown = 999_999_999;
      const missing = waitApi(page, 'GET', `/api/cards/${unknown}`);
      await page.goto(`/boards/${here.board.id}?card=${unknown}`);
      const response = await missing;
      expect(response.status()).toBe(404);
      expectT2Upstream(response);
      await expectToast(page, NOT_FOUND);
      await expect(cardModal(page)).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${here.board.id}$`));
    },
  );

  test(
    'SC-CARD-028 — limite : carte d’une liste archivée d’un autre tableau : « Ressource introuvable. », fiche fermée et `card` retiré de l’URL',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-028', 'Dora');
      const here = await boardWithLists(request, alice, ['Ici']);
      await createCard(request, alice, here.lists[0].id, 'Carte du tableau');
      const there = await boardWithLists(request, alice, ['Rangée']);
      const foreign = await createCard(request, alice, there.lists[0].id, 'Rangée ailleurs');
      await api(request, alice, 'POST', `/api/lists/${there.lists[0].id}/archive`, 200);

      await openBoard(page, alice, here.board.id);
      const detail = waitApi(page, 'GET', `/api/cards/${foreign.id}`);
      await page.goto(`/boards/${here.board.id}?card=${foreign.id}`);
      const response = await detail;
      // Membre des deux tableaux : le serveur rend la carte, c'est la page qui refuse la fiche.
      expect(response.status()).toBe(200);
      expectT2Upstream(response);
      await expectToast(page, NOT_FOUND);
      await expect(cardModal(page)).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${here.board.id}$`));
      await expect(cardTile(page, 'Carte du tableau')).toBeVisible();
    },
  );

  test(
    'SC-CARD-028 — carte d’une liste archivée du même tableau : le lien direct ouvre sa fiche',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-028', 'Eva');
      const { board, lists } = await boardWithLists(request, alice, ['Ouverte', 'Rangée']);
      const card = await createCard(request, alice, lists[1].id, 'Carte rangée');
      await api(request, alice, 'POST', `/api/lists/${lists[1].id}/archive`, 200);

      await openCardByUrl(page, alice, board.id, card.id);

      const modal = cardModal(page);
      await expect(modal.getByRole('textbox', { name: 'Titre de la carte' })).toHaveValue(
        'Carte rangée',
      );
      await expect(
        modal.getByRole('combobox', { name: 'Liste de la carte' }).locator('option:checked'),
      ).toHaveText('Rangée (archivée)');
      await expect(column(page, 'Rangée')).toHaveCount(0);
      await expect(page.getByRole('alert')).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}\\?card=${card.id}$`));
    },
  );

  test(
    'SC-CARD-028 — carte d’une liste créée par l’API depuis le chargement du tableau : sa fiche s’ouvre sans rechargement',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-028', 'Fanny');
      const { board } = await boardWithLists(request, alice, ['Déjà là']);
      await openBoard(page, alice, board.id);
      await expect(column(page, 'Déjà là')).toBeVisible();
      await page.evaluate(() => (document.documentElement.dataset['sameDocument'] = 'oui'));

      const added = await createList(request, alice, board.id, 'Ajoutée ensuite');
      const card = await createCard(request, alice, added.id, 'Carte récente');
      await expect(column(page, 'Ajoutée ensuite')).toHaveCount(0);

      // Navigation interne vers le lien de la carte (comme « Précédent / Suivant ») : le
      // tableau à l'écran n'est pas rechargé et ignore encore la nouvelle liste.
      const detail = waitApi(page, 'GET', `/api/cards/${card.id}`);
      const activity = waitApi(page, 'GET', `/api/cards/${card.id}/activity`);
      await page.evaluate((url) => {
        history.pushState(null, '', url);
        dispatchEvent(new PopStateEvent('popstate'));
      }, `/boards/${board.id}?card=${card.id}`);
      expectT2Upstream(await detail);
      expectT2Upstream(await activity);

      const modal = cardModal(page);
      await expect(modal.getByRole('textbox', { name: 'Titre de la carte' })).toHaveValue(
        'Carte récente',
      );
      // La liste n'est toujours pas à l'écran : la fiche ne doit rien à un rafraîchissement.
      await expect(column(page, 'Ajoutée ensuite')).toHaveCount(0);
      await expect(page.locator('html')).toHaveAttribute('data-same-document', 'oui');
      await expect(page.getByRole('alert')).toHaveCount(0);
      await expect(page).toHaveURL(new RegExp(`/boards/${board.id}\\?card=${card.id}$`));
    },
  );
});
