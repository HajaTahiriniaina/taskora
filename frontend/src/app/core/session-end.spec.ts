import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import {
  ActivatedRouteSnapshot,
  CanActivateFn,
  provideRouter,
  Route,
  Router,
  RouterStateSnapshot,
  UrlTree,
} from '@angular/router';
import { User } from '@taskora/core/models';

import { ENDPOINT, FakeCaches, fakePushManager } from '../../../testing/push';
import { routes } from '../app.routes';
import { DashboardComponent } from '../pages/dashboard/dashboard.component';
import { TrelloAccessComponent } from '../shared/trello-access.component';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { ToastService } from './toast.service';
import { TrelloTransferService } from './trello-transfer.service';

// Fin de session et copie Trello (docs/specs/trello-import.md, SC-IMPORT-067). Vrais services et
// intercepteur. Accès Trello fictifs.

const FILES = '/api/boards/1/trello-files';
const CREDENTIALS = { account: 'Compte de test', key: 'cle-test', token: 'jeton-test' };
const KEY = '0123456789abcdef0123456789abcdef';
const STATUS = { done: 0, failed: 0, failures: [], pending: 2, pendingBytes: 20, total: 2 };
const SLICE = { ...STATUS, done: 1, errors: [], pending: 1, retryAfter: null };
const SESSION_TOAST = 'Votre session a expiré, reconnectez-vous.';
const ALICE: User = { avatarColor: '#6366f1', email: 'alice@example.com', id: 7, name: 'Alice' };
const BOB: User = { avatarColor: '#0ea5e9', email: 'bob@example.com', id: 8, name: 'Bob' };

function fakeToken(delta: number, mark = ''): string {
  const exp = Math.floor(Date.now() / 1000) + delta;
  return ['en-tete-factice', btoa(JSON.stringify({ exp })), `signature${mark}`].join('.');
}

function setup(delta = 3600) {
  localStorage.setItem('taskora.token', fakeToken(delta));
  localStorage.setItem('taskora.user', JSON.stringify(ALICE));
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
  const auth = TestBed.inject(AuthService);
  const http = TestBed.inject(HttpTestingController);
  const trello = TestBed.inject(TrelloTransferService);
  const progressed = vi.fn();
  trello.progressed.subscribe(progressed);
  const tick = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const status = () => http.expectOne({ method: 'GET', url: FILES });
  const slices = () => http.match({ method: 'POST', url: `${FILES}/transfer` });
  const running = async () => {
    trello.setCredentials(CREDENTIALS);
    const done = trello.start(1);
    await tick();
    status().flush(STATUS);
    await tick();
    const [slice] = slices();
    return { done, slice };
  };
  const loginAsBob = () => {
    auth.login(BOB.email, 'motdepasse').subscribe();
    http.expectOne('/api/auth/login').flush({ token: fakeToken(3600, '-bob'), user: BOB });
  };
  /** Rien n'est revenu : ni accès, ni état, ni toast, ni appel, ni rafraîchissement. */
  const expectNothing = async () => {
    await tick(120_000);
    expect(trello.credentials()).toBeNull();
    expect(trello.state()).toBeNull();
    expect(toast.show).not.toHaveBeenCalled();
    expect(progressed).not.toHaveBeenCalled();
    http.verify();
  };
  return {
    auth,
    expectNothing,
    http,
    loginAsBob,
    progressed,
    running,
    slices,
    status,
    tick,
    toast,
    trello,
  };
}

const guards = (route: Route) => (route.canActivate ?? []) as CanActivateFn[];
const run = (route: Route) =>
  guards(route).map((guard) =>
    TestBed.runInInjectionContext(() =>
      guard(
        { fragment: null } as ActivatedRouteSnapshot,
        { url: '/boards' } as RouterStateSnapshot,
      ),
    ),
  );
const SHELL = routes.find((r) => r.path === '' && r.children)!;

describe('Fin de session — accès et copie Trello', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    localStorage.clear();
  });
  afterEach(() => {
    delete (navigator as unknown as Record<string, unknown>)['serviceWorker'];
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('SC-IMPORT-067 — déconnexion pendant une copie : clé, jeton et état vidés tout de suite, la tranche en cours ne relance rien', async () => {
    const ctx = setup();
    const { slice } = await ctx.running();
    ctx.auth.logout();
    expect(ctx.trello.credentials()).toBeNull();
    expect(ctx.trello.state()).toBeNull();

    slice.flush({ ...SLICE, transferred: [{ cardId: 1, name: 'a.txt' }] });
    await ctx.expectNothing();
  });

  it('SC-IMPORT-067 — dernière tranche reçue après la déconnexion : pas de toast de fin', async () => {
    const ctx = setup();
    const { slice } = await ctx.running();
    ctx.auth.logout();
    slice.flush({ ...SLICE, done: 2, pending: 0, transferred: [{ cardId: 1, name: 'a.txt' }] });
    await ctx.expectNothing();
  });

  it.each([401, 422, 500])(
    'SC-IMPORT-067 — tranche refusée (%i) après la déconnexion : aucun effet',
    async (code) => {
      const ctx = setup();
      const { slice } = await ctx.running();
      ctx.auth.logout();
      slice.flush({ error: 'Refus.' }, { status: code, statusText: 'Refus' });
      await ctx.expectNothing();
    },
  );

  it('SC-IMPORT-067 — déconnexion pendant l’attente demandée par Trello : la reprise ne part pas', async () => {
    const ctx = setup();
    const { slice } = await ctx.running();
    slice.flush({ ...SLICE, retryAfter: 30, transferred: [] });
    await ctx.tick(5000);
    ctx.auth.logout();
    await ctx.expectNothing();
  });

  it('SC-IMPORT-067 — 401 pendant une copie : tout est vidé, un seul toast', async () => {
    const ctx = setup();
    const { slice } = await ctx.running();
    slice.flush({ code: 401 }, { status: 401, statusText: 'Unauthorized' });
    await ctx.tick(120_000);
    expect(ctx.trello.credentials()).toBeNull();
    expect(ctx.trello.state()).toBeNull();
    expect(ctx.toast.show.mock.calls).toEqual([[SESSION_TOAST, 'error']]);
    ctx.http.verify();
  });

  it('SC-IMPORT-067 — garde qui trouve un jeton expiré : /login, session, accès et état vidés', async () => {
    const ctx = setup(60);
    const { slice } = await ctx.running();
    expect(ctx.auth.isLoggedIn()).toBe(true);
    // L'expiration survient dans l'onglet ouvert, sans rechargement.
    await ctx.tick(61_000);

    const results = run(SHELL);
    const redirect = results.find((r) => r instanceof UrlTree) as undefined | UrlTree;
    expect(redirect?.toString()).toBe('/login');
    expect(ctx.auth.token()).toBeNull();
    expect(localStorage.getItem('taskora.token')).toBeNull();
    expect(localStorage.getItem('taskora.user')).toBeNull();
    expect(ctx.trello.credentials()).toBeNull();
    expect(ctx.trello.state()).toBeNull();
    slice.flush({ ...SLICE, transferred: [] });
    await ctx.expectNothing();
  });

  it('SC-IMPORT-067 — gardes avec une session valide : rien n’est vidé', () => {
    const ctx = setup();
    ctx.trello.setCredentials(CREDENTIALS);
    expect(run(SHELL).every((r) => r === true)).toBe(true);
    expect(ctx.trello.credentials()).toEqual(CREDENTIALS);
    expect(ctx.auth.token()).not.toBeNull();
  });

  it.each(['', 'login', 'register'])(
    'SC-PUSH-011 — ouverture de /%s avec un jeton expiré : session fermée, navigateur désabonné sans appel d’API',
    async (path) => {
      const pushManager = fakePushManager(true);
      const registration = { pushManager };
      const caches = new FakeCaches();
      Object.defineProperty(navigator, 'serviceWorker', {
        configurable: true,
        value: {
          addEventListener: vi.fn(),
          getRegistration: () => Promise.resolve(registration),
          ready: Promise.resolve(registration),
          register: () => Promise.resolve(registration),
        },
      });
      vi.stubGlobal('caches', caches);
      vi.stubGlobal('isSecureContext', true);
      vi.stubGlobal('Notification', { permission: 'granted' });
      vi.stubGlobal('PushManager', class {});
      const ctx = setup(-60);
      expect(pushManager.current?.endpoint).toBe(ENDPOINT);

      const results = run(routes.find((r) => r.path === path && !r.children)!);
      expect(results.every((r) => r === true)).toBe(true);
      await ctx.tick(100);
      expect(ctx.auth.token()).toBeNull();
      expect(pushManager.current).toBeNull();
      expect(caches.record()).toMatchObject({ account: ALICE.id });
      ctx.http.verify();
    },
  );

  it.each([200, 500])(
    'SC-IMPORT-067 — état attendu par start() reçu (%i) après la déconnexion : aucun effet',
    async (code) => {
      const ctx = setup();
      ctx.trello.setCredentials(CREDENTIALS);
      const done = ctx.trello.start(1);
      await ctx.tick();
      ctx.auth.logout();
      ctx.status().flush(STATUS, { status: code, statusText: 'Réponse' });
      await done;
      await ctx.expectNothing();
    },
  );

  it('SC-IMPORT-067 — refresh() : réponse après la déconnexion, aucun effet', async () => {
    const ctx = setup();
    const done = ctx.trello.refresh(1);
    ctx.auth.logout();
    ctx.status().flush(STATUS);
    await done;
    await ctx.expectNothing();
  });

  it('SC-IMPORT-067 — abandon() : réponse après la déconnexion, aucun effet', async () => {
    const ctx = setup();
    const done = ctx.trello.abandon(1);
    ctx.auth.logout();
    ctx.http.expectOne({ method: 'DELETE', url: FILES }).flush(STATUS);
    await done;
    await ctx.expectNothing();
  });

  it('SC-IMPORT-067 — retryFailed() : réponse après la déconnexion, aucun appel de plus', async () => {
    const ctx = setup();
    ctx.trello.setCredentials(CREDENTIALS);
    void ctx.trello.retryFailed(1);
    ctx.auth.logout();
    ctx.http.expectOne({ method: 'POST', url: `${FILES}/retry` }).flush(STATUS);
    await ctx.expectNothing();
  });

  it.each([200, 422])(
    'SC-IMPORT-067 — vérification de l’accès Trello terminée (%i) après la déconnexion : clé non gardée',
    async (code) => {
      const ctx = setup();
      const access = TestBed.createComponent(TrelloAccessComponent).componentInstance;
      const verified = vi.fn();
      access.verified.subscribe(verified);
      access.key = KEY;
      access.token = 'jetonFactice'.repeat(6);
      const checking = access.verify();
      ctx.auth.logout();
      ctx.http
        .expectOne('/api/import/trello/check')
        .flush(
          { error: 'Refusé.', fullName: 'Alice T.', username: 'alice' },
          { status: code, statusText: 'Réponse' },
        );
      expect(await checking).toBe(false);
      expect(access.account()).toBeNull();
      expect(access.error()).toBeNull();
      expect(verified).not.toHaveBeenCalled();
      await ctx.expectNothing();
    },
  );

  it('SC-IMPORT-067 — autre compte dans le même onglet : état vide, sa copie n’est pas touchée par l’ancienne', async () => {
    const ctx = setup();
    const { slice: old } = await ctx.running();
    ctx.auth.logout();
    ctx.loginAsBob();
    expect(ctx.trello.credentials()).toBeNull();
    expect(ctx.trello.state()).toBeNull();

    // L'ancienne boucle attend encore sa réponse quand Bob lance la sienne.
    ctx.trello.setCredentials({ ...CREDENTIALS, token: 'jeton-de-bob' });
    const done = ctx.trello.start(2);
    await ctx.tick();
    ctx.http.expectOne({ method: 'GET', url: '/api/boards/2/trello-files' }).flush(STATUS);
    await ctx.tick();
    const mine = () =>
      ctx.http.match({ method: 'POST', url: '/api/boards/2/trello-files/transfer' });
    const [first] = mine();
    expect(first.request.body).toMatchObject({ token: 'jeton-de-bob' });

    // 401 de l'ancienne session : ni déconnexion de Bob, ni toast.
    old.flush({ code: 401 }, { status: 401, statusText: 'Unauthorized' });
    await ctx.tick(1000);
    expect(ctx.auth.user()).toEqual(BOB);
    expect(ctx.toast.show).not.toHaveBeenCalled();
    expect(ctx.trello.state()).toMatchObject({ boardId: 2, done: 0, error: null, running: true });
    expect(ctx.slices(), 'aucune tranche pour le tableau d’Alice').toHaveLength(0);

    first.flush({ ...SLICE, done: 2, pending: 0, transferred: [{ cardId: 1, name: 'b.txt' }] });
    await done;
    expect(ctx.trello.state()).toMatchObject({ boardId: 2, done: 2, running: false });
    expect(ctx.toast.show).toHaveBeenCalledTimes(1);
  });

  it.each([201, 400])(
    'SC-IMPORT-067 — import terminé (%i) après la déconnexion : ni toast, ni navigation, ni copie',
    async (code) => {
      const ctx = setup();
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
      const fixture = TestBed.createComponent(DashboardComponent);
      fixture.detectChanges();
      const dashboard = fixture.componentInstance;
      ctx.http.match('/api/boards').forEach((r) => r.flush([]));
      dashboard.importFile.set(new File(['{}'], 'export.json', { type: 'application/json' }));
      dashboard.copyFiles.set(false);
      void dashboard.importTrello();
      const request = ctx.http.expectOne('/api/import/trello');
      ctx.auth.logout();
      const report = { cards: 1, comments: 0, files: 2, lists: 1, membersUnmatched: ['x'] };
      request.flush(
        { boardId: 1, error: 'Refus.', report },
        { status: code, statusText: 'Réponse' },
      );
      expect(navigate).not.toHaveBeenCalled();
      expect(dashboard.importError()).toBeNull();
      await ctx.expectNothing();
    },
  );

  it('SC-IMPORT-067 — jeton expiré ici, reconnexion dans un autre onglet : la nouvelle session stockée est gardée', async () => {
    const ctx = setup(60);
    ctx.trello.setCredentials(CREDENTIALS);
    await ctx.tick(61_000);
    const other = fakeToken(3600, '-autre-onglet');
    localStorage.setItem('taskora.token', other);
    run(SHELL);
    expect(ctx.auth.token()).toBeNull();
    expect(ctx.trello.credentials()).toBeNull();
    expect(localStorage.getItem('taskora.token') === other).toBe(true);
    expect(localStorage.getItem('taskora.user')).not.toBeNull();
  });

  it('SC-IMPORT-067 — profil reçu après la déconnexion : ni remis en mémoire, ni stocké', async () => {
    const ctx = setup();
    ctx.auth.refreshProfile();
    ctx.auth.logout();
    ctx.http.expectOne('/api/me').flush(ALICE);
    expect(ctx.auth.user()).toBeNull();
    expect(localStorage.getItem('taskora.user')).toBeNull();
  });
});
