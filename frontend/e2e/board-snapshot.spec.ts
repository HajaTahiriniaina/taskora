import { APIRequestContext, APIResponse, expect, test } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { bearer, createBoardAccount } from './support/boards';
import {
  addMember,
  api,
  boardWithLists,
  call,
  createCards,
  expectT2Upstream,
} from './support/cards';

// SC-MOB-035 et SC-MOB-030 : copie d'un tableau par l'application mobile, à travers la vraie chaîne
// nginx → gateway → board-service. Le web n'utilise pas cette route : requêtes sans page.

const ORIGIN = 'https://localhost';

function snapshot(
  request: APIRequestContext,
  account: TestAccount,
  boardId: number,
  headers: Record<string, string> = {},
): Promise<APIResponse> {
  return request.get(`/api/boards/${boardId}/snapshot`, {
    headers: { 'Accept-Encoding': 'gzip', Origin: ORIGIN, ...bearer(account), ...headers },
  });
}

function expectCors(response: APIResponse) {
  const headers = response.headers();
  expect(headers['access-control-allow-origin']).toBe(ORIGIN);
  expect(headers['access-control-expose-headers']?.toLowerCase()).toContain('etag');
  expect(headers['vary']?.toLowerCase()).toContain('origin');
}

test.describe('Copie d’un tableau @board', () => {
  test('SC-MOB-035 — compressée, ETag affaibli par nginx, 304 et CORS traversent', async ({
    request,
  }) => {
    const owner = await createBoardAccount(request, 'sc-mob-035', 'Alice');
    const { board, lists } = await boardWithLists(request, owner, ['Un', 'Deux']);
    const cards = [
      ...(await createCards(request, owner, lists[0].id, ['Été à Nîmes', 'B', 'C'])),
      ...(await createCards(request, owner, lists[1].id, ['D'])),
    ];
    await api(request, owner, 'POST', `/api/cards/${cards[0].id}/comments`, 201, {
      content: '<p>Bonjour 😀</p>',
    });

    const first = await snapshot(request, owner, board.id);
    expect(first.status()).toBe(200);
    expectT2Upstream(first);
    expectCors(first);
    expect(first.headers()['content-type']).toContain('application/json');
    expect(first.headers()['content-encoding']).toBe('gzip');
    expect(first.headers()['cache-control']).toBe('private, no-cache');
    expect(first.headers()['vary']?.toLowerCase()).toContain('authorization');
    const weak = first.headers()['etag'];
    expect(weak, 'nginx affaiblit l’ETag en compressant').toMatch(/^W\/"[A-Za-z0-9_-]{43}"$/);

    // SC-MOB-030 : mêmes octets que les deux routes existantes.
    const parts = [await call(request, owner, 'GET', `/api/boards/${board.id}`)];
    for (const card of cards) {
      parts.push(await call(request, owner, 'GET', `/api/cards/${card.id}`));
    }
    const [shell, ...details] = await Promise.all(parts.map((part) => part.text()));
    expect(await first.text()).toBe(`{"board":${shell},"cards":[${details.join(',')}]}`);

    // L'ETag fort (réponse non compressée) désigne la même copie.
    const plain = await snapshot(request, owner, board.id, { 'Accept-Encoding': 'identity' });
    const strong = plain.headers()['etag'];
    expect(plain.headers()['content-encoding']).toBeUndefined();
    expect(`W/${strong}`).toBe(weak);

    for (const condition of [weak, strong, `"autre", ${weak}`, '*']) {
      const same = await snapshot(request, owner, board.id, { 'If-None-Match': condition });
      expect(same.status(), condition).toBe(304);
      expect((await same.body()).length, condition).toBe(0);
      expect(same.headers()['etag']?.replace(/^W\//, ''), condition).toBe(strong);
      expectT2Upstream(same);
      expectCors(same);
    }

    await api(request, owner, 'PATCH', `/api/cards/${cards[3].id}`, 200, { title: 'D2' });
    const changed = await snapshot(request, owner, board.id, { 'If-None-Match': weak });
    expect(changed.status()).toBe(200);
    expect(changed.headers()['etag']).not.toBe(weak);
  });

  test('SC-MOB-031 — sans accès : 404 ou 401 à travers la chaîne, jamais 304', async ({
    request,
  }) => {
    const owner = await createBoardAccount(request, 'sc-mob-031', 'Alice');
    const member = await createBoardAccount(request, 'sc-mob-031', 'Bruno');
    const stranger = await createBoardAccount(request, 'sc-mob-031', 'Nadia');
    const { board } = await boardWithLists(request, owner, ['Un']);
    await addMember(request, owner, board.id, member);
    const etag = (await snapshot(request, member, board.id)).headers()['etag'];

    const refused = await snapshot(request, stranger, board.id, { 'If-None-Match': etag });
    expect(refused.status()).toBe(404);
    expectCors(refused);

    await api(request, owner, 'DELETE', `/api/boards/${board.id}/members/${member.user.id}`, 204);
    for (const condition of [etag, '*']) {
      const removed = await snapshot(request, member, board.id, { 'If-None-Match': condition });
      expect(removed.status(), condition).toBe(404);
    }

    const anonymous = await request.get(`/api/boards/${board.id}/snapshot`, {
      headers: { 'If-None-Match': etag, Origin: ORIGIN },
    });
    expect(anonymous.status()).toBe(401);
    expectCors(anonymous);
  });
});
