import { APIRequestContext, expect, test } from '@playwright/test';

import { randomPassword, TestAccount } from './support/accounts';
import { boardEmail, createBoardAccount, waitApi } from './support/boards';
import { call, join, listNotifications, newCard, seedBoard } from './support/notif-attach';
import { storeSession } from './support/session';
import { mentionChip } from './support/t4';

// Catalogue des déclencheurs (docs/specs/notifications-push.md, SC-NOTIF-003 et tableau § 1) :
// chaque type naît d'une action réelle ; destinataires, message, boardId et cardId exacts, en moins
// de 2 s. Aucun comportement du serveur n'est simulé.

interface Expected {
  boardId: null | number;
  cardId: null | number;
  message: string;
  type: string;
}

const DELAY = 2_000;

/** Attend, au plus 2 s après l'action, que le compte ait EXACTEMENT ces notifications. */
async function expectExactly(
  request: APIRequestContext,
  account: TestAccount,
  expected: Expected[],
): Promise<void> {
  const sorted = (list: Expected[]) =>
    [...list].sort((a, b) => `${a.type} ${a.message}`.localeCompare(`${b.type} ${b.message}`));
  await expect
    .poll(
      async () =>
        sorted(
          (await listNotifications(request, account)).items.map((n) => ({
            boardId: n.boardId,
            cardId: n.cardId,
            message: n.message,
            type: n.type,
          })),
        ),
      { intervals: [100], message: `notifications de ${account.name}`, timeout: DELAY },
    )
    .toEqual(sorted(expected));
}

test(
  'SC-NOTIF-003 — les 7 déclencheurs : type, destinataires, message, boardId et cardId, en moins de 2 s',
  { tag: '@notif' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-NOTIF-003', 'Alice');
    const bob = await createBoardAccount(request, 'SC-NOTIF-003', 'Bob');
    const carla = await createBoardAccount(request, 'SC-NOTIF-003', 'Carla');
    const dan = await createBoardAccount(request, 'SC-NOTIF-003', 'Dan');
    const { board, listId } = await seedBoard(request, alice, 'E2E Catalogue');
    const done = await call<{ id: number }>(
      request,
      alice,
      'POST',
      `/api/boards/${board.id}/lists`,
      201,
      { title: 'Fait' },
    );
    const got: Record<'bob' | 'carla' | 'dan', Expected[]> = { bob: [], carla: [], dan: [] };
    const invite = `${alice.name} vous a ajouté au tableau « ${board.title} »`;
    const note = (type: string, message: string, cardId: null | number = null): Expected => ({
      boardId: board.id,
      cardId,
      message,
      type,
    });

    // board_invite (nouveau membre) et member_joined (les autres membres, jamais l'acteur).
    const joined = (who: TestAccount) =>
      note('member_joined', `${who.name} a rejoint le tableau « ${board.title} »`);
    await join(request, alice, board.id, carla);
    got.carla.push(note('board_invite', invite));
    await expectExactly(request, carla, got.carla);
    await join(request, alice, board.id, dan);
    got.dan.push(note('board_invite', invite));
    got.carla.push(joined(dan));
    await expectExactly(request, dan, got.dan);
    await expectExactly(request, carla, got.carla);
    await join(request, alice, board.id, bob);
    got.bob.push(note('board_invite', invite));
    got.carla.push(joined(bob));
    got.dan.push(joined(bob));
    await expectExactly(request, bob, got.bob);
    await expectExactly(request, carla, got.carla);
    await expectExactly(request, dan, got.dan);

    // Carte créée par Carla : elle est « créatrice » pour card_comment.
    const card = await newCard(request, carla, listId, 'Carte du catalogue');

    await call(request, alice, 'POST', `/api/cards/${card.id}/assignees`, 200, {
      userId: bob.user.id,
    });
    got.bob.push(
      note('card_assigned', `${alice.name} vous a assigné la carte « ${card.title} »`, card.id),
    );
    await expectExactly(request, bob, got.bob);

    await call(request, alice, 'PATCH', `/api/cards/${card.id}`, 200, {
      dueDate: '2027-01-15T10:00:00Z',
    });
    got.bob.push(
      note(
        'card_due',
        `${alice.name} a fixé l'échéance de « ${card.title} » au 15/01/2027`,
        card.id,
      ),
    );
    await expectExactly(request, bob, got.bob);

    await call(request, alice, 'POST', `/api/cards/${card.id}/move`, 200, {
      listId: done.id,
      position: 0,
    });
    got.bob.push(
      note('card_moved', `${alice.name} a déplacé « ${card.title} » vers « Fait »`, card.id),
    );
    await expectExactly(request, bob, got.bob);

    // card_comment : assigné (Bob), créatrice (Carla), mentionné (Dan) ; texte coupé à 80.
    const filler = 'a'.repeat(100);
    await call(request, alice, 'POST', `/api/cards/${card.id}/comments`, 201, {
      content: `<p>${mentionChip(dan.user)} ${filler}</p>`,
    });
    const text = `@${dan.user.name} ${filler}`;
    const comment = note(
      'card_comment',
      `${alice.name} a commenté « ${card.title} » : ${text.slice(0, 79)}…`,
      card.id,
    );
    for (const [key, account] of [
      ['bob', bob],
      ['carla', carla],
      ['dan', dan],
    ] as const) {
      got[key].push(comment);
      await expectExactly(request, account, got[key]);
    }

    // member_removed : le membre retiré seulement, sans tableau lié.
    await call(request, alice, 'DELETE', `/api/boards/${board.id}/members/${bob.user.id}`, 204);
    got.bob.push({
      boardId: null,
      cardId: null,
      message: `${alice.name} vous a retiré du tableau « ${board.title} »`,
      type: 'member_removed',
    });
    await expectExactly(request, bob, got.bob);

    // Jamais l'acteur.
    await expectExactly(request, alice, []);

    // board_invite par inscription d'un invité.
    const second = await seedBoard(request, alice, 'E2E Invitation');
    const email = boardEmail('SC-NOTIF-003-eve');
    await call(request, alice, 'POST', `/api/boards/${second.board.id}/members`, 202, {
      email,
      role: 'member',
    });
    const registered = await request.post('/api/auth/register', {
      data: { email, name: 'Eve E2E', password: randomPassword() },
    });
    expect(registered.status(), 'POST /api/auth/register').toBe(201);
    const eve: TestAccount = {
      email,
      name: 'Eve E2E',
      password: '',
      ...((await registered.json()) as Pick<TestAccount, 'token' | 'user'>),
    };
    await expectExactly(request, eve, [
      {
        boardId: second.board.id,
        cardId: null,
        message: `${alice.name} vous a ajouté au tableau « ${second.board.title} »`,
        type: 'board_invite',
      },
    ]);

    // Les messages sont bien ceux que le panneau affiche.
    await storeSession(page, carla);
    const loaded = waitApi(page, 'GET', '/api/notifications');
    await page.goto('/boards');
    await loaded;
    await page.getByRole('button', { exact: true, name: 'Notifications' }).click();
    for (const notification of got.carla) {
      await expect(page.locator('.notif-list')).toContainText(notification.message);
    }
  },
);
