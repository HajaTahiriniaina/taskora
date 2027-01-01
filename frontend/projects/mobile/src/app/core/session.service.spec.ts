import { HttpClient } from '@angular/common/http';
import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import {
  FakeLocalStore,
  FakeSecureStore,
  jwt,
  PASSWORD,
  SERVER,
  USER,
} from '../../../testing/fakes';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { loginErrorMessage } from './login-error';
import { SessionService } from './session.service';

const LOGIN = `${SERVER}/api/auth/login`;
const ME = `${SERVER}/api/me`;
const PENDING = 'taskora.erase-pending';
const OTHER = { ...USER, email: 'dominique@exemple.fr', id: 9, name: 'Dominique Petit' };

describe('SessionService', () => {
  function create(options: Options = {}) {
    const stores = providers(options);
    return {
      ...stores,
      http: TestBed.inject(HttpTestingController),
      session: TestBed.inject(SessionService),
    };
  }

  async function signIn(app: ReturnType<typeof create>, token = jwt()) {
    const done = app.session.login(USER.email, PASSWORD);
    await settle();
    app.http.expectOne(LOGIN).flush({ token, user: USER });
    await done;
    return token;
  }

  /** Résultat d'une promesse qui doit échouer. */
  const failure = (promise: Promise<unknown>) =>
    promise.then(
      () => {
        throw new Error('la promesse devait échouer');
      },
      (error: unknown) => error,
    );

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    localStorage.clear();
    sessionStorage.clear();
  });

  it('SC-MOB-005 connexion conforme au contrat, sans en-tête Authorization', async () => {
    const app = create({ secure: signedIn() });
    await app.session.restore();

    const done = app.session.login(USER.email, PASSWORD);
    await settle();
    const request = app.http.expectOne(LOGIN);

    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      email: USER.email,
      password: PASSWORD,
      refresh: true,
    });
    expect(request.request.headers.has('Authorization')).toBe(false);
    request.flush({ token: jwt(), user: USER });
    await done;
  });

  it('SC-MOB-005 après connexion, utilisateur exposé et jeton dans le stockage sécurisé seulement', async () => {
    const app = create();
    const web = vi.spyOn(Storage.prototype, 'setItem');

    const token = await signIn(app);

    expect(app.session.user()).toEqual(USER);
    expect(app.session.expired()).toBe(false);
    expect(app.secure.values.get('taskora.token')).toBe(token);
    expect(JSON.parse(app.secure.values.get('taskora.user')!)).toEqual(USER);
    await expect(app.session.hasStoredToken()).resolves.toBe(true);
    expect(web).not.toHaveBeenCalled();
    expect(localStorage.length + sessionStorage.length).toBe(0);
    expect(document.cookie).toBe('');
  });

  it('SC-MOB-005 le jeton et le mot de passe ne sont pas journalisés', async () => {
    const logs = (['debug', 'error', 'info', 'log', 'warn'] as const).map((level) =>
      vi.spyOn(console, level).mockImplementation(() => undefined),
    );
    const app = create();

    const token = await signIn(app);

    const output = JSON.stringify(
      logs.flatMap((spy) => spy.mock.calls),
      String,
    );
    expect(output).not.toContain(token);
    expect(output).not.toContain(PASSWORD);
  });

  it('SC-MOB-005 session retrouvée après redémarrage, sans réseau', async () => {
    const app = create({ secure: signedIn() });

    await app.session.restore();

    expect(app.session.user()).toEqual(USER);
    expect(app.session.expired()).toBe(false);
    await expect(app.session.hasStoredToken()).resolves.toBe(true);
  });

  it('SC-MOB-005 sans session enregistrée : ni utilisateur ni expiration', async () => {
    const app = create();

    await app.session.restore();

    expect(app.session.user()).toBeNull();
    expect(app.session.expired()).toBe(false);
    await expect(app.session.hasStoredToken()).resolves.toBe(false);
  });

  it.each([
    ['expiré', () => jwt(-1)],
    ['illisible', () => 'pas-un-jeton'],
    ['à la charge utile illisible', () => 'a.%%%.c'],
    ['sans expiration', () => `a.${btoa('{}')}.c`],
  ])(
    'SC-MOB-005 jeton %s au démarrage : reconnexion demandée, base conservée',
    async (_, token) => {
      const app = create({ secure: signedIn(token()) });

      await app.session.restore();

      expect(app.session.user()).toBeNull();
      expect(app.session.expired()).toBe(true);
      expect(app.secure.values.has('taskora.token')).toBe(false);
      expect(app.local.destroyed).toBe(0);
    },
  );

  it('SC-MOB-005 le jeton n’est pas exposé par le service', () => {
    const { session } = create();

    // Contrôle à la compilation : la construction échoue si `token` devient public.
    const read = () =>
      // @ts-expect-error le jeton ne sort pas du service
      session.token;

    expect(read).toBeTypeOf('function');
  });

  it('SC-MOB-005 verify appelle /api/me avec le jeton', async () => {
    const app = create();
    const token = await signIn(app);

    const result = app.session.verify();
    await settle();
    const request = app.http.expectOne(ME);

    expect(request.request.method).toBe('GET');
    expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
    request.flush(USER);
    await expect(result).resolves.toBe('ok');
  });

  it.each([
    'JWT Token not found',
    'Invalid JWT Token',
    'Expired JWT Token',
    'Invalid credentials.',
  ])(
    'SC-MOB-005 verify, 401 « %s » : session expirée, jeton effacé, base conservée',
    async (message) => {
      const app = create();
      await signIn(app);

      const result = app.session.verify();
      await settle();
      app.http
        .expectOne(ME)
        .flush({ code: 401, message }, { status: 401, statusText: 'Unauthorized' });

      await expect(result).resolves.toBe('expired');
      expect(app.session.expired()).toBe(true);
      expect(app.session.user()).toBeNull();
      expect(app.secure.values.has('taskora.token')).toBe(false);
      expect(app.local.destroyed).toBe(0);
    },
  );

  it.each([0, 500, 502, 503, 504])(
    'SC-MOB-006 verify, statut %i : serveur injoignable, session conservée',
    async (status) => {
      const app = create();
      const token = await signIn(app);

      const result = app.session.verify();
      await settle();
      const request = app.http.expectOne(ME);
      if (status === 0) {
        request.error(new ProgressEvent('error'));
      } else {
        request.flush({ error: 'Erreur interne du serveur.' }, { status, statusText: 'Erreur' });
      }

      await expect(result).resolves.toBe('unreachable');
      expect(app.session.user()).toEqual(USER);
      expect(app.session.expired()).toBe(false);
      expect(app.secure.values.get('taskora.token')).toBe(token);
    },
  );

  it.each([302, 400, 403, 404, 409, 413, 429])(
    'SC-MOB-005 verify, statut %i : ni 2xx ni 401, injoignable et session conservée',
    async (status) => {
      const app = create();
      const token = await signIn(app);

      const result = app.session.verify();
      await settle();
      app.http.expectOne(ME).flush({ error: 'Refus.' }, { status, statusText: 'Erreur' });

      await expect(result).resolves.toBe('unreachable');
      expect(app.session.user()).toEqual(USER);
      expect(app.session.expired()).toBe(false);
      expect(app.secure.values.get('taskora.token')).toBe(token);
      expect(app.local.destroyed).toBe(0);
    },
  );

  it.each([
    'https://exemple.com/api/me',
    'https://taskora.test.exemple.com/api/me',
    'http://taskora.test/api/me',
    'https://taskora.test:8443/api/me',
  ])('SC-MOB-005 le jeton ne part jamais vers une autre origine : %s', async (url) => {
    const app = create();
    await signIn(app);

    TestBed.inject(HttpClient).get(url).subscribe();
    await settle();
    const request = app.http.expectOne(url);

    expect(request.request.headers.has('Authorization')).toBe(false);
    request.flush({});
  });

  it.each([
    [
      '401',
      401,
      { code: 401, message: 'Invalid credentials.' },
      'E-mail ou mot de passe incorrect.',
    ],
    [
      '429',
      429,
      { error: 'Trop de tentatives de connexion. Réessayez plus tard.' },
      'Trop de tentatives de connexion. Réessayez plus tard.',
    ],
    [
      '503',
      503,
      { error: 'Erreur interne du serveur.' },
      'Le service est momentanément indisponible. Réessayez plus tard.',
    ],
  ])('SC-MOB-006 connexion refusée (%s) : rien n’est enregistré', async (_, status, body, text) => {
    const app = create();

    const error = failure(app.session.login(USER.email, PASSWORD));
    await settle();
    app.http.expectOne(LOGIN).flush(body, { status, statusText: 'Erreur' });

    expect(loginErrorMessage(await error)).toBe(text);
    expect(app.session.user()).toBeNull();
    expect(app.secure.values.size).toBe(0);
  });

  it('SC-MOB-006 sans réponse après 15 secondes : serveur injoignable', async () => {
    vi.useFakeTimers();
    const app = create();
    let error: unknown;
    void app.session.login(USER.email, PASSWORD).catch((e: unknown) => (error = e));
    await vi.advanceTimersByTimeAsync(0);
    const request = app.http.expectOne(LOGIN);

    if (request.request.timeout !== undefined) {
      // Délai confié à HttpClient : le transport simulé ne l'applique pas, on le rejoue.
      expect(request.request.timeout).toBe(15000);
      request.error(new ProgressEvent('timeout'));
      await vi.advanceTimersByTimeAsync(0);
    } else {
      await vi.advanceTimersByTimeAsync(14000);
      expect(error).toBeUndefined();
      await vi.advanceTimersByTimeAsync(1100);
    }

    expect(loginErrorMessage(error)).toBe(
      'Serveur injoignable. Vérifiez la connexion, puis réessayez.',
    );
  });

  it('SC-MOB-006 aucune adresse configurée : message dédié et aucun appel', async () => {
    const app = create({ serverUrl: null });

    const error = failure(app.session.login(USER.email, PASSWORD));

    expect(loginErrorMessage(await error)).toBe(
      'Aucune adresse de serveur n’est configurée dans cette version.',
    );
    app.http.expectNone(() => true);
  });

  it('SC-MOB-009 logout efface la base, le jeton et l’utilisateur', async () => {
    const app = create();
    await signIn(app);

    await app.session.logout();

    expect(app.local.destroyed).toBe(1);
    expect(app.secure.values.has('taskora.token')).toBe(false);
    expect(app.secure.values.has('taskora.user')).toBe(false);
    expect(app.session.user()).toBeNull();
    expect(app.session.expired()).toBe(false);
    await expect(app.session.hasStoredToken()).resolves.toBe(false);
  });

  it.each<[string, (secure: FakeSecureStore, local: FakeLocalStore) => void, string[]]>([
    ['la base', (_, local) => (local.failDestroy = true), ['taskora.erase-pending']],
    [
      'le jeton',
      (secure) => secure.failingRemovals.add('taskora.token'),
      ['taskora.token', 'taskora.erase-pending'],
    ],
    [
      'l’utilisateur',
      (secure) => secure.failingRemovals.add('taskora.user'),
      ['taskora.user', 'taskora.erase-pending'],
    ],
  ])(
    'SC-MOB-009 échec sur %s : le reste est effacé, puis logout échoue',
    async (_, breakIt, left) => {
      const app = create();
      await signIn(app);
      breakIt(app.secure, app.local);

      await expect(app.session.logout()).rejects.toBeDefined();

      expect(app.local.destroyed).toBe(1);
      expect([...app.secure.values.keys()]).toEqual(left);
      expect(app.session.user()).toBeNull();
    },
  );

  /** Déconnexion dont l'effacement de la base échoue : les données restent sur le téléphone. */
  async function failedErasure() {
    const app = create();
    await signIn(app);
    await app.local.write('marqueur', 'donnée du compte précédent');
    app.local.failDestroy = true;
    await failure(app.session.logout());
    return app;
  }

  /** Redémarrage de l'application : services neufs, mêmes stockages. */
  async function restart(app: ReturnType<typeof create>) {
    TestBed.resetTestingModule();
    const next = create({ local: app.local, secure: app.secure });
    await next.session.restore();
    return next;
  }

  /** Connexion du compte donné ; répond à l'appel s'il est émis et rend l'erreur éventuelle. */
  async function attempt(app: ReturnType<typeof create>, user = USER) {
    let error: unknown = null;
    const done = app.session.login(user.email, PASSWORD).catch((e: unknown) => (error = e));
    await settle();
    app.http.match(LOGIN).forEach((request) => request.flush({ token: jwt(), user }));
    await done;
    return error;
  }

  /** Session du premier compte terminée par un 401 : l'utilisateur et la base sont conservés. */
  async function expiredSession() {
    const app = create();
    await signIn(app);
    await app.local.write('marqueur', 'donnée du premier compte');
    const result = app.session.verify();
    await settle();
    app.http.expectOne(ME).flush({ code: 401 }, { status: 401, statusText: 'Unauthorized' });
    await result;
    return app;
  }

  it('SC-MOB-009 effacement de la base en échec : témoin « 1 » gardé, sans donnée sensible', async () => {
    const app = await failedErasure();

    expect([...app.secure.values]).toEqual([[PENDING, '1']]);
  });

  it('SC-MOB-009 le témoin survit au redémarrage', async () => {
    const app = await restart(await failedErasure());

    expect([...app.secure.values]).toEqual([[PENDING, '1']]);
    expect(app.session.user()).toBeNull();
  });

  it.each([
    ['le même compte', USER],
    ['un autre compte', OTHER],
  ])(
    'SC-MOB-009 après un échec et un redémarrage, %s : base effacée avant d’ouvrir la session, témoin retiré',
    async (_, user) => {
      const app = await restart(await failedErasure());
      app.local.failDestroy = false;
      const destroy = app.local.destroy.bind(app.local);
      const openAtErasure: boolean[] = [];
      vi.spyOn(app.local, 'destroy').mockImplementation(() => {
        openAtErasure.push(app.session.user() !== null || app.secure.values.has('taskora.token'));
        return destroy();
      });

      await expect(attempt(app, user)).resolves.toBeNull();

      expect(openAtErasure).toEqual([false]);
      await expect(app.local.read('marqueur')).resolves.toBeNull();
      expect(app.secure.values.has(PENDING)).toBe(false);
      expect(app.secure.values.has('taskora.token')).toBe(true);
      expect(app.session.user()).toEqual(user);
    },
  );

  it.each([
    ['le même compte', USER],
    ['un autre compte', OTHER],
  ])(
    'SC-MOB-009 effacement de nouveau en échec, %s : connexion refusée, rien enregistré, témoin gardé',
    async (_, user) => {
      const app = await restart(await failedErasure());

      await expect(attempt(app, user)).resolves.not.toBeNull();

      // Déconnexion, reprise au redémarrage, puis connexion.
      expect(app.local.destroyed).toBe(3);
      expect([...app.secure.values]).toEqual([[PENDING, '1']]);
      expect(app.session.user()).toBeNull();
      TestBed.inject(HttpClient).get(ME).subscribe();
      await settle();
      const request = app.http.expectOne(ME);
      expect(request.request.headers.has('Authorization')).toBe(false);
      request.flush(user);
    },
  );

  it('SC-MOB-009 sans redémarrage, un autre compte n’accède pas à la base non effacée', async () => {
    const app = await failedErasure();

    await expect(attempt(app, OTHER)).resolves.not.toBeNull();

    expect(app.local.destroyed).toBe(2);
    expect(app.session.user()).toBeNull();
    expect(app.secure.values.has('taskora.token')).toBe(false);
    expect(app.secure.values.has('taskora.user')).toBe(false);
  });

  it('SC-MOB-009 une fois l’effacement réussi, il n’est plus rejoué', async () => {
    const app = await failedErasure();
    app.local.failDestroy = false;
    await attempt(app);
    const next = await restart(app);

    await expect(attempt(next)).resolves.toBeNull();

    expect(next.local.destroyed).toBe(2);
    expect(next.secure.values.has(PENDING)).toBe(false);
  });

  it('SC-MOB-009 une déconnexion réussie ne laisse aucun témoin', async () => {
    const app = create();
    await signIn(app);

    await app.session.logout();

    expect([...app.secure.values.keys()]).toEqual([]);
  });

  it('SC-MOB-009 session expirée puis autre compte : base du précédent effacée avant la session', async () => {
    const app = await expiredSession();
    const destroy = app.local.destroy.bind(app.local);
    const userAtErasure: unknown[] = [];
    vi.spyOn(app.local, 'destroy').mockImplementation(() => {
      userAtErasure.push(app.session.user());
      return destroy();
    });

    await expect(attempt(app, OTHER)).resolves.toBeNull();

    expect(userAtErasure).toEqual([null]);
    await expect(app.local.read('marqueur')).resolves.toBeNull();
    expect(app.session.user()).toEqual(OTHER);
  });

  it('SC-MOB-009 session expirée puis même compte : la base est conservée', async () => {
    const app = await expiredSession();

    await expect(attempt(app)).resolves.toBeNull();

    expect(app.local.destroyed).toBe(0);
    await expect(app.local.read('marqueur')).resolves.toBe('donnée du premier compte');
  });

  it('SC-MOB-009 session expirée, autre compte et effacement en échec : connexion refusée', async () => {
    const app = await expiredSession();
    app.local.failDestroy = true;

    await expect(attempt(app, OTHER)).resolves.not.toBeNull();

    expect(app.session.user()).toBeNull();
    expect(app.secure.values.has('taskora.token')).toBe(false);
    expect(app.secure.values.get('taskora.user')).not.toContain(OTHER.email);
  });
});
