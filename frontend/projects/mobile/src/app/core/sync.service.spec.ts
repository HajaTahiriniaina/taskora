// SC-MOB-041 à 043 : ce que chaque réponse du serveur change, ou non, dans la copie du téléphone.
import { HttpTestingController, TestRequest } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { FakeLocalStore, jwt, PASSWORD, SERVER, USER } from '../../../testing/fakes';
import { board, card, snapshot, summary } from '../../../testing/fixtures';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { LocalStoreUnreadableError } from './local-store';
import { SessionService } from './session.service';
import { SyncService } from './sync.service';

const BOARDS = `${SERVER}/api/boards`;
const snapshotUrl = (id: number) => `${SERVER}/api/boards/${id}/snapshot`;
const boardUrl = (id: number) => `${SERVER}/api/boards/${id}`;

describe('SyncService', () => {
  async function start(options: Options = {}) {
    const stores = providers({ secure: signedIn(), ...options });
    const session = TestBed.inject(SessionService);
    await session.restore();
    const http = TestBed.inject(HttpTestingController);
    return { ...stores, http, session, sync: TestBed.inject(SyncService) };
  }

  type App = Awaited<ReturnType<typeof start>>;

  /** Tableaux 1 et 2 déjà copiés (ETag « a »), plus un fichier de chacun. */
  async function copied(options: Options = {}) {
    const local = new FakeLocalStore();
    await local.saveBoards(local.generation, [summary(1), summary(2)]);
    await local.replaceBoard(local.generation, snapshot(1), 'W/"a"', 1000);
    await local.replaceBoard(local.generation, snapshot(2), 'W/"a"', 1000);
    const app = await start({ local, ...options });
    for (const id of [1, 2]) {
      const path = `kept/${id}/plan.pdf`;
      await app.files.append(path, new Uint8Array(5));
      await local.saveFile(local.generation, {
        boardId: id,
        cardId: id * 100 + 1,
        kind: 'kept',
        mime: 'application/pdf',
        name: 'plan.pdf',
        path,
        size: 5,
        source: `/uploads/plan-${id}.pdf`,
        usedAt: 1,
      });
    }
    return app;
  }

  const state = async (app: App, id: number) => ({
    cards: [
      ...(await app.local.cards(id, id * 10 + 1, { limit: 50, offset: 0, search: '' })),
      ...(await app.local.cards(id, id * 10 + 2, { limit: 50, offset: 0, search: '' })),
    ].map((c) => c.id),
    copy: await app.local.boardCopy(id),
    files: (await app.local.files()).filter((f) => f.boardId === id).map((f) => f.path),
  });

  const answer = (request: TestRequest, status: number, body: object = { error: 'refus' }) =>
    status === 0
      ? request.error(new ProgressEvent('error'))
      : request.flush(status === 304 ? null : body, { status, statusText: `Statut ${status}` });

  async function pending(app: App, url: string): Promise<TestRequest> {
    return vi.waitFor(() => app.http.expectOne(url), { interval: 2, timeout: 1000 });
  }

  /** Lance la copie d'un seul tableau et répond à sa demande. */
  async function syncOne(app: App, reply: (request: TestRequest) => void) {
    const done = app.sync.syncBoard(1);
    reply(await pending(app, snapshotUrl(1)));
    return done;
  }

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('SC-MOB-040 première synchronisation : liste, puis chaque tableau, favoris d’abord', async () => {
    const app = await start();
    const done = app.sync.syncAll();
    expect(app.sync.running()).toBe(true);
    (await pending(app, BOARDS)).flush([summary(1), summary(2, { favorite: true })]);

    const first = await pending(app, snapshotUrl(2));
    expect(first.request.headers.has('If-None-Match')).toBe(false);
    expect(first.request.headers.get('Authorization')).toMatch(/^Bearer /);
    app.http.expectNone(snapshotUrl(1));
    first.flush(snapshot(2), { headers: { ETag: '"b"' } });
    (await pending(app, snapshotUrl(1))).flush(snapshot(1), { headers: { ETag: '"c"' } });
    await done;

    expect((await app.local.boardCopy(2))!.etag).toBe('"b"');
    expect((await app.local.boardCopy(1))!.etag).toBe('"c"');
    expect(app.sync.running()).toBe(false);
    expect(app.sync.problem()).toBeNull();
    expect(app.sync.revision()).toBeGreaterThan(0);
  });

  it('SC-MOB-041 200 complet : la copie est remplacée, avec son nouvel ETag', async () => {
    const app = await copied();
    await syncOne(app, (request) => {
      expect(request.request.headers.get('If-None-Match')).toBe('W/"a"');
      request.flush(snapshot(1, [card(777, 11)]), { headers: { ETag: 'W/"z"' } });
    });

    const after = await state(app, 1);
    expect(after.cards).toEqual([777]);
    expect(after.copy!.etag).toBe('W/"z"');
    expect(after.copy!.syncedAt).toBeGreaterThan(1000);
  });

  it('SC-MOB-041 304 : copie intacte, heure de synchronisation avancée', async () => {
    const app = await copied();
    const before = await state(app, 1);

    await syncOne(app, (request) => answer(request, 304));

    const after = await state(app, 1);
    expect(after.cards).toEqual(before.cards);
    expect(after.copy).toEqual({ ...before.copy, syncedAt: expect.any(Number) });
    expect(after.copy!.syncedAt).toBeGreaterThan(1000);
    expect(app.sync.problem()).toBeNull();
  });

  it('SC-MOB-041 403 : copie, cartes et fichiers de ce tableau effacés, lui seul', async () => {
    const app = await copied();
    const other = await state(app, 2);

    await syncOne(app, (request) => answer(request, 403));

    expect(await state(app, 1)).toEqual({ cards: [], copy: null, files: [] });
    expect([...app.files.values.keys()]).toEqual(['kept/2/plan.pdf']);
    expect(await state(app, 2)).toEqual(other);
  });

  it.each([404, 403])('SC-MOB-041 404 confirmé par le tableau (%i) : effacé', async (status) => {
    const app = await copied();
    const done = app.sync.syncBoard(1);
    answer(await pending(app, snapshotUrl(1)), 404);
    answer(await pending(app, boardUrl(1)), status);
    await done;

    expect(await state(app, 1)).toEqual({ cards: [], copy: null, files: [] });
    expect([...app.files.values.keys()]).toEqual(['kept/2/plan.pdf']);
  });

  it('SC-MOB-041 serveur ancien, route /snapshot inconnue : rien d’effacé, signalé', async () => {
    const app = await copied();
    const before = await state(app, 1);
    const done = app.sync.syncBoard(1);
    answer(await pending(app, snapshotUrl(1)), 404);
    (await pending(app, boardUrl(1))).flush(board(1));
    await done;

    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.problem()).toBe('outdated-server');
  });

  it.each([0, 400, 401, 429, 500, 502, 503, 504])(
    'SC-MOB-041 statut %i : ne touche à rien',
    async (status) => {
      const app = await copied();
      const before = [await state(app, 1), await state(app, 2)];

      await syncOne(app, (request) => answer(request, status));

      expect([await state(app, 1), await state(app, 2)]).toEqual(before);
      expect(app.files.values.size).toBe(2);
      expect(app.sync.problem()).toBe(
        status === 0 ? 'offline' : status === 401 ? 'refused' : 'server',
      );
    },
  );

  it('SC-MOB-041 404 puis panne à la vérification : ne touche à rien', async () => {
    const app = await copied();
    const before = await state(app, 1);
    const done = app.sync.syncBoard(1);
    answer(await pending(app, snapshotUrl(1)), 404);
    answer(await pending(app, boardUrl(1)), 0);
    await done;

    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.problem()).toBe('offline');
  });

  it('SC-MOB-041 sans réponse : abandonné après une minute, rien de touché', async () => {
    const app = await copied();
    const before = await state(app, 1);
    vi.useFakeTimers();
    const done = app.sync.syncBoard(1);
    await vi.advanceTimersByTimeAsync(0);
    const request = app.http.expectOne(snapshotUrl(1));
    await vi.advanceTimersByTimeAsync(60_100);
    await done;

    expect(request.cancelled).toBe(true);
    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.problem()).toBe('offline');
  });

  it.each<[string, unknown]>([
    ['vide', null],
    ['sans cartes', { board: board(1) }],
    ['sans tableau', { cards: [] }],
    ['d’un autre tableau', snapshot(2)],
    ['avec une carte incomplète', { board: board(1), cards: [{ id: 5 }] }],
    ['en HTML', '<html>portail</html>'],
  ])('SC-MOB-041 200 incomplet (%s) : ne remplace rien', async (_, body) => {
    const app = await copied();
    const before = await state(app, 1);

    await syncOne(app, (request) => request.flush(body as object, { headers: { ETag: '"x"' } }));

    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.problem()).toBe('server');
  });

  it('SC-MOB-041 tableau absent de la liste : copie et fichiers effacés', async () => {
    const app = await copied();
    const done = app.sync.syncAll();
    (await pending(app, BOARDS)).flush([summary(2)]);
    answer(await pending(app, snapshotUrl(2)), 304);
    await done;

    expect(await state(app, 1)).toEqual({ cards: [], copy: null, files: [] });
    expect([...app.files.values.keys()]).toEqual(['kept/2/plan.pdf']);
  });

  it.each<[string, (request: TestRequest) => void]>([
    ['panne', (request) => answer(request, 0)],
    ['503', (request) => answer(request, 503)],
    ['403', (request) => answer(request, 403)],
    ['404', (request) => answer(request, 404)],
    ['réponse vide', (request) => request.flush(null)],
    ['objet au lieu d’une liste', (request) => request.flush({ error: 'x' })],
    ['élément invalide', (request) => request.flush([{ title: 'sans id' }])],
  ])('SC-MOB-041 liste des tableaux, %s : aucun tableau effacé', async (_, reply) => {
    const app = await copied();
    const before = [await state(app, 1), await state(app, 2)];
    const done = app.sync.syncAll();
    reply(await pending(app, BOARDS));
    await done;

    expect([await state(app, 1), await state(app, 2)]).toEqual(before);
    expect(app.sync.problem()).not.toBeNull();
  });

  it('SC-MOB-041 erreur sur un tableau : les suivants sont quand même copiés', async () => {
    const app = await copied();
    const done = app.sync.syncAll();
    (await pending(app, BOARDS)).flush([summary(1), summary(2)]);
    answer(await pending(app, snapshotUrl(1)), 500);
    (await pending(app, snapshotUrl(2))).flush(snapshot(2, [card(888, 21)]));
    await done;

    expect((await state(app, 1)).cards).toEqual([101, 102]);
    expect((await state(app, 2)).cards).toEqual([888]);
    expect(app.sync.problem()).toBe('server');
  });

  it('SC-MOB-041 réseau coupé : le travail s’arrête au premier échec', async () => {
    const app = await copied();
    const done = app.sync.syncAll();
    (await pending(app, BOARDS)).flush([summary(1), summary(2)]);
    answer(await pending(app, snapshotUrl(1)), 0);
    await done;

    app.http.expectNone(snapshotUrl(2));
  });

  it('un seul travail à la fois : les demandes simultanées ne lancent pas deux copies', async () => {
    const app = await copied();
    const done = Promise.all([app.sync.syncAll(), app.sync.syncAll(), app.sync.syncBoard(2)]);
    const all = () => app.http.match(() => true);

    for (const url of [BOARDS, snapshotUrl(2), snapshotUrl(1)]) {
      const open = await vi.waitFor(() => {
        const requests = all();
        expect(requests.length).toBeGreaterThan(0);
        return requests;
      });
      expect(open.map((request) => request.request.url)).toEqual([url]);
      if (url === BOARDS) open[0].flush([summary(1), summary(2)]);
      else answer(open[0], 304);
    }
    await done;

    expect(all()).toEqual([]);
  });

  it('le tableau ouvert passe devant les autres', async () => {
    const app = await copied();
    const done = app.sync.syncAll();
    const list = await pending(app, BOARDS);
    void app.sync.syncBoard(2);
    list.flush([summary(1, { favorite: true }), summary(2)]);

    answer(await pending(app, snapshotUrl(2)), 304);
    answer(await pending(app, snapshotUrl(1)), 304);
    await done;
  });

  it('SC-MOB-043 réponse arrivée après une déconnexion : rien d’écrit', async () => {
    const app = await copied();
    const done = app.sync.syncBoard(1);
    const request = await pending(app, snapshotUrl(1));
    await app.session.logout();

    if (!request.cancelled) request.flush(snapshot(1), { headers: { ETag: '"x"' } });
    await done;
    await settle();

    expect(await app.local.boards()).toEqual([]);
    expect(await app.local.boardCopy(1)).toBeNull();
    expect(app.files.values.size).toBe(0);
  });

  it('SC-MOB-043 liste reçue après un changement de compte : rien d’écrit pour le nouveau', async () => {
    const app = await copied();
    const done = app.sync.syncAll();
    const late = await pending(app, BOARDS);
    const login = app.session.login('dominique@exemple.fr', PASSWORD);
    (await pending(app, `${SERVER}/api/auth/login`)).flush({
      token: jwt(7200),
      user: { ...USER, id: 9 },
    });
    await login;

    if (!late.cancelled) late.flush([summary(1)]);
    await done;
    await settle();

    expect(await app.local.boards()).toEqual([]);
  });

  it('SC-MOB-043 annulation : la requête est coupée, rien de touché', async () => {
    const app = await copied();
    const before = await state(app, 1);
    const done = app.sync.syncBoard(1);
    const request = await pending(app, snapshotUrl(1));

    app.sync.cancel();
    await done;

    expect(request.cancelled).toBe(true);
    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.running()).toBe(false);
  });

  it('SC-MOB-042 enregistrement impossible : ancienne copie gardée, signalé', async () => {
    const app = await copied();
    const before = await state(app, 1);
    vi.spyOn(app.local, 'replaceBoard').mockRejectedValue(new Error('disque plein'));

    await syncOne(app, (request) => request.flush(snapshot(1, [card(777, 11)])));

    expect(await state(app, 1)).toEqual(before);
    expect(app.sync.problem()).toBe('storage');
  });

  it('SC-MOB-047 base illisible : signalée, sans appel au serveur', async () => {
    const app = await copied();
    vi.spyOn(app.local, 'boardCopy').mockRejectedValue(new LocalStoreUnreadableError());

    await app.sync.syncBoard(1);

    expect(app.sync.unreadable()).toBe(true);
    app.http.expectNone(() => true);
  });

  it('SC-MOB-047 effacer et resynchroniser : session gardée, tout est recopié', async () => {
    const app = await copied();
    app.sync.report(new LocalStoreUnreadableError());
    expect(app.sync.unreadable()).toBe(true);

    const done = app.sync.resetAndSync();
    (await pending(app, BOARDS)).flush([summary(1)]);
    const request = await pending(app, snapshotUrl(1));
    expect(request.request.headers.has('If-None-Match')).toBe(false);
    request.flush(snapshot(1));
    await done;

    expect(app.sync.unreadable()).toBe(false);
    expect(app.session.user()).toEqual(USER);
    expect((await state(app, 1)).cards).toEqual([101, 102]);
  });

  it('SC-MOB-041 sans session ouverte : aucun appel', async () => {
    const app = await start({ secure: signedIn(jwt(-1)) });

    await app.sync.syncAll();

    app.http.expectNone(() => true);
  });

  it('une panne passée n’est plus affichée après une synchronisation réussie', async () => {
    const app = await copied();
    await syncOne(app, (request) => answer(request, 0));
    expect(app.sync.problem()).toBe('offline');

    await syncOne(app, (request) => answer(request, 304));

    expect(app.sync.problem()).toBeNull();
  });
});
