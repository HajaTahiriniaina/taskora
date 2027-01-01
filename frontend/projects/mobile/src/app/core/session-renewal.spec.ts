// SC-MOB-029 : renouvellement de la session longue, côté application.
import { HttpErrorResponse } from '@angular/common/http';
import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ApiService } from '@taskora/core/api.service';
import { firstValueFrom } from 'rxjs';

import { jwt, PASSWORD, SERVER, USER } from '../../../testing/fakes';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { SessionService } from './session.service';

const BOARDS = `${SERVER}/api/boards`;
const LOGIN = `${SERVER}/api/auth/login`;
const LOGOUT = `${SERVER}/api/auth/logout`;
const REFRESH = `${SERVER}/api/auth/refresh`;
const REFUSED = { status: 401, statusText: 'Unauthorized' };
const OLD = 'ancien-jeton-long';
const NEW = 'nouveau-jeton-long';

describe('Renouvellement de la session', () => {
  async function start(options: Options = {}) {
    const stores = providers({ secure: signedIn(jwt(), OLD), ...options });
    const session = TestBed.inject(SessionService);
    await session.restore();
    return {
      ...stores,
      api: TestBed.inject(ApiService),
      http: TestBed.inject(HttpTestingController),
      session,
    };
  }

  type App = Awaited<ReturnType<typeof start>>;

  const pair = (token = jwt(3600), refreshToken = NEW) => ({
    refreshExpiresAt: '2027-04-01T00:00:00+00:00',
    refreshToken,
    token,
    user: USER,
  });
  const stored = (app: App) => [
    app.secure.values.get('taskora.token'),
    app.secure.values.get('taskora.refresh'),
  ];
  const outcome = (promise: Promise<unknown>) => promise.catch((error: unknown) => error);

  /** Une lecture de la liste des tableaux, refusée par le serveur. */
  async function refusedRequest(app: App) {
    const result = outcome(firstValueFrom(app.api.boards()));
    app.http.expectOne(BOARDS).flush({ code: 401, message: 'Expired JWT Token' }, REFUSED);
    await settle();
    return result;
  }

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('la connexion demande une session longue et garde le jeton dans le stockage sécurisé', async () => {
    const app = await start({ secure: undefined });
    await app.session.logout();
    const done = app.session.login(USER.email, PASSWORD);
    await settle();

    const request = app.http.expectOne(LOGIN);
    expect(request.request.body).toMatchObject({ refresh: true });
    const answer = pair();
    request.flush(answer);
    await done;

    expect(stored(app)).toEqual([answer.token, NEW]);
    expect(app.session.longSession()).toBe(true);
    expect(localStorage.length + sessionStorage.length).toBe(0);
  });

  it('serveur ancien sans refreshToken : connexion acceptée, session courte signalée', async () => {
    const app = await start();
    const done = app.session.login(USER.email, PASSWORD);
    await settle();
    app.http.expectOne(LOGIN).flush({ token: jwt(), user: USER });
    await done;

    expect(app.session.user()).toEqual(USER);
    expect(app.session.longSession()).toBe(false);
    expect(app.secure.values.has('taskora.refresh')).toBe(false);
  });

  it('dix requêtes refusées : un seul renouvellement, puis toutes rejouées une fois', async () => {
    const app = await start();
    const results = Array.from({ length: 10 }, () => firstValueFrom(app.api.boards()));
    app.http.match(BOARDS).forEach((request) => request.flush({ code: 401 }, REFUSED));
    await settle();

    const request = app.http.expectOne(REFRESH);
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ refreshToken: OLD });
    expect(request.request.headers.has('Authorization')).toBe(false);
    const answer = pair();
    request.flush(answer);
    await settle();

    const replayed = app.http.match(BOARDS);
    expect(replayed).toHaveLength(10);
    for (const again of replayed) {
      expect(again.request.headers.get('Authorization')).toBe(`Bearer ${answer.token}`);
      again.flush([]);
    }
    await expect(Promise.all(results)).resolves.toEqual(Array(10).fill([]));
    app.http.expectNone(REFRESH);
  });

  it('le nouveau couple est enregistré avant la première requête qui s’en sert', async () => {
    const app = await start();
    void refusedRequest(app);
    await settle();
    const saves: string[] = [];
    let release!: () => void;
    const disk = new Promise<void>((resolve) => (release = resolve));
    const set = app.secure.set.bind(app.secure);
    vi.spyOn(app.secure, 'set').mockImplementation(async (key, value) => {
      await disk;
      saves.push(key);
      await set(key, value);
    });

    app.http.expectOne(REFRESH).flush(pair());
    await settle();
    app.http.expectNone(BOARDS);
    release();
    await settle();

    // Le jeton long d'abord : tuée entre les deux, l'application garde un jeton présentable.
    expect(saves.slice(0, 2)).toEqual(['taskora.refresh', 'taskora.token']);
    app.http.expectOne(BOARDS).flush([]);
  });

  it('enregistrement impossible : ancien jeton gardé, session ouverte, rien de rejoué', async () => {
    const app = await start();
    const result = refusedRequest(app);
    await settle();
    app.secure.failingWrites.add('taskora.refresh');

    app.http.expectOne(REFRESH).flush(pair());

    await expect(result).resolves.toBeInstanceOf(Error);
    app.http.expectNone(BOARDS);
    expect(app.secure.values.get('taskora.refresh')).toBe(OLD);
    expect(app.session.expired()).toBe(false);

    app.secure.failingWrites.clear();
    void refusedRequest(app);
    await settle();
    expect(app.http.expectOne(REFRESH).request.body).toEqual({ refreshToken: OLD });
  });

  it('application tuée avant la réponse : au redémarrage, l’ancien jeton est présenté', async () => {
    const first = await start();
    void refusedRequest(first);
    await settle();
    first.http.expectOne(REFRESH);
    TestBed.resetTestingModule();

    const app = await start({ secure: first.secure });
    void refusedRequest(app);
    await settle();

    expect(app.http.expectOne(REFRESH).request.body).toEqual({ refreshToken: OLD });
  });

  it('jeton d’accès expiré au démarrage : session ouverte, renouvelée avant la première requête', async () => {
    const app = await start({ secure: signedIn(jwt(-1), OLD) });
    expect(app.session.user()).toEqual(USER);
    expect(app.session.expired()).toBe(false);

    const result = firstValueFrom(app.api.boards());
    await settle();
    app.http.expectNone(BOARDS);
    app.http.expectOne(REFRESH).flush(pair());
    await settle();
    app.http.expectOne(BOARDS).flush([]);

    await expect(result).resolves.toEqual([]);
  });

  it.each([0, 429, 500, 502, 503, 504])(
    'renouvellement en échec (%i) : session et jetons gardés, erreur rendue à l’appelant',
    async (status) => {
      const app = await start();
      const before = stored(app);
      const result = refusedRequest(app);
      await settle();
      const request = app.http.expectOne(REFRESH);
      if (status) request.flush({}, { status, statusText: 'Erreur' });
      else request.error(new ProgressEvent('error'));

      expect(((await result) as HttpErrorResponse).status).toBe(status);
      expect(app.session.expired()).toBe(false);
      expect(app.session.user()).toEqual(USER);
      expect(stored(app)).toEqual(before);

      // La fois suivante, un nouveau renouvellement est tenté.
      void refusedRequest(app);
      await settle();
      app.http.expectOne(REFRESH);
    },
  );

  it('renouvellement sans réponse : abandonné après 15 secondes, session gardée', async () => {
    const app = await start();
    vi.useFakeTimers();
    const result = outcome(firstValueFrom(app.api.boards()));
    app.http.expectOne(BOARDS).flush({ code: 401 }, REFUSED);
    await vi.advanceTimersByTimeAsync(0);
    app.http.expectOne(REFRESH);
    await vi.advanceTimersByTimeAsync(15100);

    await expect(result).resolves.toBeInstanceOf(Error);
    expect(app.session.expired()).toBe(false);
    expect(app.secure.values.get('taskora.refresh')).toBe(OLD);
  });

  it.each([
    ['vide', {}],
    ['sans refreshToken', { token: 'a.b.c', user: USER }],
    ['sans token', { refreshToken: NEW, user: USER }],
    ['d’un autre compte', { ...pair(), user: { ...USER, id: 99 } }],
  ])('réponse de renouvellement %s : ignorée, anciens jetons gardés', async (_, body) => {
    const app = await start();
    const before = stored(app);
    const result = refusedRequest(app);
    await settle();

    app.http.expectOne(REFRESH).flush(body);

    await expect(result).resolves.toBeInstanceOf(Error);
    expect(stored(app)).toEqual(before);
    expect(app.session.expired()).toBe(false);
  });

  it('401 de /refresh : reconnexion demandée, données et profil gardés, jetons oubliés', async () => {
    const app = await start();
    await app.local.write('marqueur', 'donnée');
    const result = refusedRequest(app);
    await settle();

    app.http.expectOne(REFRESH).flush({ code: 401, message: 'Invalid refresh token' }, REFUSED);

    expect(((await result) as HttpErrorResponse).status).toBe(401);
    await settle();
    expect(app.session.expired()).toBe(true);
    expect(app.session.user()).toBeNull();
    expect(app.session.account()).toEqual(USER);
    expect(stored(app)).toEqual([undefined, undefined]);
    expect(app.local.destroyed).toBe(0);
    expect(app.files.cleared).toBe(0);
    await expect(app.local.read('marqueur')).resolves.toBe('donnée');
  });

  it('jeton neuf refusé à son tour : reconnexion demandée, sans boucle', async () => {
    const app = await start();
    const result = refusedRequest(app);
    await settle();
    app.http.expectOne(REFRESH).flush(pair());
    await settle();

    app.http.expectOne(BOARDS).flush({ code: 401 }, REFUSED);

    expect(((await result) as HttpErrorResponse).status).toBe(401);
    app.http.expectNone(REFRESH);
    expect(app.session.expired()).toBe(true);
  });

  it('401 tardif d’un jeton déjà remplacé : rejoué avec le jeton courant, sans renouveler', async () => {
    const app = await start();
    const late = firstValueFrom(app.api.boards());
    const lateRequest = app.http.expectOne(BOARDS);
    void refusedRequest2(app);
    await settle();
    const answer = pair();
    app.http.expectOne(REFRESH).flush(answer);
    await settle();
    app.http.expectOne(`${SERVER}/api/me`).flush(USER);

    lateRequest.flush({ code: 401 }, REFUSED);
    await settle();

    app.http.expectNone(REFRESH);
    const again = app.http.expectOne(BOARDS);
    expect(again.request.headers.get('Authorization')).toBe(`Bearer ${answer.token}`);
    again.flush([]);
    await expect(late).resolves.toEqual([]);
  });

  async function refusedRequest2(app: App) {
    const result = outcome(firstValueFrom(app.api.me()));
    app.http.expectOne(`${SERVER}/api/me`).flush({ code: 401 }, REFUSED);
    return result;
  }

  it('déconnexion pendant un renouvellement : la réponse tardive n’enregistre rien', async () => {
    const app = await start();
    const result = refusedRequest(app);
    await settle();
    const renewal = app.http.expectOne(REFRESH);
    await app.session.logout();

    renewal.flush(pair());

    await expect(result).resolves.toBeInstanceOf(Error);
    await settle();
    expect([...app.secure.values.keys()]).toEqual([]);
    expect(app.session.account()).toBeNull();
    app.http.expectNone(BOARDS);
  });

  it('déconnexion pendant l’enregistrement du nouveau couple : aucun jeton ne reste', async () => {
    const app = await start();
    void refusedRequest(app);
    await settle();
    const set = app.secure.set.bind(app.secure);
    vi.spyOn(app.secure, 'set').mockImplementation(async (key, value) => {
      await new Promise((resolve) => setTimeout(resolve, 5));
      await set(key, value);
    });
    app.http.expectOne(REFRESH).flush(pair());
    await Promise.resolve();

    await app.session.logout();
    await new Promise((resolve) => setTimeout(resolve, 30));

    expect([...app.secure.values.keys()]).toEqual([]);
  });

  it('déconnexion : jeton long révoqué au serveur, sans attendre sa réponse', async () => {
    const app = await start();

    await app.session.logout();

    const request = app.http.expectOne(LOGOUT);
    expect(request.request.body).toEqual({ refreshToken: OLD });
    expect(request.request.headers.has('Authorization')).toBe(false);
    expect([...app.secure.values.keys()]).toEqual([]);
    request.error(new ProgressEvent('error'));
    await settle();
    expect(app.session.erasureFailed()).toBe(false);
  });

  it('les jetons ne sont jamais journalisés ni exposés', async () => {
    const logs = (['debug', 'error', 'info', 'log', 'warn'] as const).map((level) =>
      vi.spyOn(console, level).mockImplementation(() => undefined),
    );
    const app = await start();
    void refusedRequest(app);
    await settle();
    const answer = pair();
    app.http.expectOne(REFRESH).flush(answer);
    await settle();

    const output = JSON.stringify(
      logs.flatMap((spy) => spy.mock.calls),
      String,
    );
    for (const secret of [OLD, NEW, answer.token]) expect(output).not.toContain(secret);
    // Contrôle à la compilation : la construction échoue si `refreshToken` devient public.
    const read = () =>
      // @ts-expect-error le jeton ne sort pas du service
      app.session.refreshToken;
    expect(read).toBeTypeOf('function');
  });
});
