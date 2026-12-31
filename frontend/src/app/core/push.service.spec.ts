import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { User } from '@taskora/core/models';

import { ENDPOINT, FakeCaches, fakePushManager } from '../../../testing/push';
import { ShellComponent } from '../pages/shell/shell.component';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { PushService } from './push.service';
import { ToastService } from './toast.service';

// Fin de session et notifications du navigateur (docs/specs/notifications-push.md, SC-PUSH-011).
// Vrais PushService, AuthService et intercepteur ; navigateur et API simulés.

const SUBSCRIPTIONS = '/api/push/subscriptions';
const SESSION_TOAST = 'Votre session a expiré, reconnectez-vous.';
const ALICE: User = { avatarColor: '#6366f1', email: 'alice@example.com', id: 7, name: 'Alice' };
const BOB: User = { avatarColor: '#0ea5e9', email: 'bob@example.com', id: 8, name: 'Bob' };
const HOUR = 3600;

const inSeconds = (delta: number) => Math.floor(Date.now() / 1000) + delta;

// Jeton factice, en-tête volontairement non JSON (cf. auth.service.spec.ts).
function fakeToken(exp: number): string {
  return ['en-tete-factice', btoa(JSON.stringify({ exp })), 'signature'].join('.');
}

interface Options {
  exp?: number;
  permission?: NotificationPermission;
  record?: unknown;
  subscribed?: boolean;
  user?: User;
}

function setup({
  exp = inSeconds(HOUR),
  permission = 'granted',
  record,
  subscribed = true,
  user = ALICE,
}: Options = {}) {
  localStorage.setItem('taskora.token', fakeToken(exp));
  localStorage.setItem('taskora.user', JSON.stringify(user));
  const caches = new FakeCaches();
  if (record) caches.setRecord(record);
  const pushManager = fakePushManager(subscribed);
  const registration = { pushManager };
  const container = {
    addEventListener: vi.fn(),
    getRegistration: vi.fn().mockResolvedValue(registration),
    ready: Promise.resolve(registration),
    register: vi.fn().mockResolvedValue(registration),
  };
  const requestPermission = vi.fn().mockResolvedValue('granted');
  Object.defineProperty(navigator, 'serviceWorker', { configurable: true, value: container });
  vi.stubGlobal('caches', caches);
  vi.stubGlobal('isSecureContext', true);
  vi.stubGlobal('Notification', { permission, requestPermission });
  vi.stubGlobal('PushManager', class {});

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
  const http = TestBed.inject(HttpTestingController);
  const auth = TestBed.inject(AuthService);
  const push = TestBed.inject(PushService);

  /** Attend la requête, puis la rend sans y répondre. */
  const request = (method: string, url: string) =>
    vi.waitFor(() => http.expectOne({ method, url }));
  /** Appel d'API quelconque, dont l'erreur est traitée par l'appelant. */
  const callApi = () =>
    TestBed.inject(HttpClient)
      .get('/api/me')
      .subscribe({ error: () => undefined });
  const expire = async () => {
    callApi();
    (await request('GET', '/api/me')).flush(
      { code: 401 },
      { status: 401, statusText: 'Unauthorized' },
    );
  };
  const login = async (as: User, until = inSeconds(HOUR)) => {
    auth.login(as.email, 'motdepasse').subscribe();
    (await request('POST', '/api/auth/login')).flush({ token: fakeToken(until), user: as });
  };
  /** start() avec un abonnement existant, rattaché par l'API. */
  const started = async () => {
    const done = push.start();
    (await request('POST', SUBSCRIPTIONS)).flush({ id: 1 }, { status: 201, statusText: 'Created' });
    await done;
  };
  return {
    auth,
    caches,
    callApi,
    container,
    exp,
    expire,
    http,
    login,
    push,
    pushManager,
    request,
    requestPermission,
    started,
    toast,
  };
}

/** Laisse finir les promesses en attente (faux navigateur, digest). */
const settle = () => new Promise((resolve) => setTimeout(resolve, 20));

const config = { configured: true, devices: [], publicKey: 'AQAB' };

describe('PushService — session push et expiration', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    delete (navigator as unknown as Record<string, unknown>)['serviceWorker'];
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    localStorage.clear();
  });

  it('SC-PUSH-011 — start() : enregistrement du compte et de l’expiration, rien d’autre', async () => {
    const ctx = setup();
    await ctx.started();

    expect(ctx.push.state()).toBe('on');
    expect(ctx.caches.record()).toEqual({ account: ALICE.id, expiresAt: ctx.exp * 1000 });
    const stored = ctx.caches.dump();
    expect(stored.includes(ctx.auth.token()!), 'jeton stocké').toBe(false);
    expect(stored).not.toContain(ALICE.email);
    expect(stored).not.toContain(ALICE.name);
  });

  it('SC-PUSH-011 — enable() écrit l’enregistrement, « Désactiver » le supprime', async () => {
    const ctx = setup({ permission: 'default', subscribed: false });
    const enabling = ctx.push.enable();
    (await ctx.request('GET', '/api/push')).flush(config);
    (await ctx.request('POST', SUBSCRIPTIONS)).flush({ id: 1 });
    (await ctx.request('GET', '/api/push')).flush(config);
    expect(await enabling).toBe(true);
    expect(ctx.caches.record()).toEqual({ account: ALICE.id, expiresAt: ctx.exp * 1000 });

    const disabling = ctx.push.disable();
    (await ctx.request('DELETE', SUBSCRIPTIONS)).flush(null);
    (await ctx.request('GET', '/api/push')).flush(config);
    await disabling;
    expect(ctx.caches.record()).toBeNull();
    expect(ctx.pushManager.current).toBeNull();
  });

  it('SC-PUSH-011 — Cache Storage indisponible : l’abonnement fonctionne comme avant', async () => {
    const ctx = setup();
    vi.spyOn(ctx.caches, 'open').mockRejectedValue(new Error('refusé'));
    await ctx.started();
    expect(ctx.push.state()).toBe('on');
  });

  it('SC-PUSH-011 — déconnexion volontaire : désabonné par l’API puis localement, enregistrement supprimé', async () => {
    const ctx = setup();
    await ctx.started();
    const forgetting = ctx.push.forget();
    const removal = await ctx.request('DELETE', SUBSCRIPTIONS);
    expect(removal.request.body).toEqual({ endpoint: ENDPOINT });
    expect(ctx.pushManager.unsubscribed, 'API d’abord').toBe(0);
    removal.flush(null);
    await forgetting;

    expect(ctx.pushManager.current).toBeNull();
    expect(ctx.caches.record()).toBeNull();
  });

  it('SC-PUSH-011 — déconnexion volontaire avec un jeton refusé (401) : désabonné, enregistrement supprimé, un seul toast', async () => {
    const ctx = setup();
    await ctx.started();
    const forgetting = ctx.push.forget();
    (await ctx.request('DELETE', SUBSCRIPTIONS)).flush(
      { code: 401 },
      { status: 401, statusText: 'Unauthorized' },
    );
    await forgetting;
    ctx.auth.logout();
    await settle();

    expect(ctx.pushManager.current).toBeNull();
    expect(ctx.caches.record()).toBeNull();
    expect(ctx.toast.show.mock.calls.length).toBeLessThanOrEqual(1);
    ctx.http.verify();
  });

  it('SC-PUSH-011 — 401 : désabonnement local immédiat, aucun appel d’API, un seul toast, enregistrement gardé', async () => {
    const ctx = setup();
    await ctx.started();
    const record = ctx.caches.record();
    await ctx.expire();
    await vi.waitFor(() => expect(ctx.pushManager.current).toBeNull());
    await settle();

    expect(ctx.caches.record()).toEqual(record);
    expect(record).not.toBeNull();
    expect(ctx.push.state()).toBe('off');
    expect(ctx.toast.show.mock.calls).toEqual([[SESSION_TOAST, 'error']]);
    ctx.http.verify();
  });

  it('SC-PUSH-011 — plusieurs 401 simultanés : une seule fin de session, un seul toast', async () => {
    const ctx = setup();
    ctx.callApi();
    ctx.push.loadDevices();
    const answers = [await ctx.request('GET', '/api/me'), await ctx.request('GET', '/api/push')];
    for (const answer of answers) answer.flush({}, { status: 401, statusText: 'Unauthorized' });
    await settle();
    expect(ctx.toast.show.mock.calls).toEqual([[SESSION_TOAST, 'error']]);
  });

  it('SC-PUSH-011 — un message reçu après la fin de session ne déclenche aucun appel d’API', async () => {
    const ctx = setup();
    await ctx.started();
    await ctx.expire();
    await settle();
    const [, listener] = ctx.container.addEventListener.mock.calls.find(([t]) => t === 'message')!;
    listener({ data: { type: 'taskora-push' } });
    await settle();
    ctx.http.verify();
  });

  it('SC-PUSH-011 — reconnexion du même compte dans l’onglet : réabonné sans demander, enregistrement remplacé', async () => {
    const ctx = setup();
    await ctx.started();
    await ctx.expire();
    await vi.waitFor(() => expect(ctx.pushManager.current).toBeNull());
    const until = inSeconds(2 * HOUR);
    await ctx.login(ALICE, until);

    const starting = ctx.push.start();
    (await ctx.request('GET', '/api/push')).flush(config);
    (await ctx.request('POST', SUBSCRIPTIONS)).flush({ id: 2 });
    await starting;

    expect(ctx.push.state()).toBe('on');
    expect(ctx.pushManager.subscribe).toHaveBeenCalledTimes(1);
    expect(ctx.requestPermission).not.toHaveBeenCalled();
    expect(ctx.caches.record()).toEqual({ account: ALICE.id, expiresAt: until * 1000 });
  });

  it('SC-PUSH-011 — reconnexion après un désabonnement par le service worker : réabonné', async () => {
    const ctx = setup({ record: { account: ALICE.id, expiresAt: 1000 }, subscribed: false });
    const starting = ctx.push.start();
    (await ctx.request('GET', '/api/push')).flush(config);
    (await ctx.request('POST', SUBSCRIPTIONS)).flush({ id: 2 });
    await starting;
    expect(ctx.push.state()).toBe('on');
  });

  it('SC-PUSH-011 — geste exigé par le navigateur (Safari) : « off », sans erreur visible', async () => {
    const ctx = setup({ record: { account: ALICE.id, expiresAt: 1000 }, subscribed: false });
    ctx.pushManager.subscribe.mockRejectedValue(new DOMException('geste', 'NotAllowedError'));
    const starting = ctx.push.start();
    (await ctx.request('GET', '/api/push')).flush(config);
    await starting;
    expect(ctx.pushManager.subscribe).toHaveBeenCalled();
    expect(ctx.push.state()).toBe('off');
    expect(ctx.toast.show).not.toHaveBeenCalled();
  });

  it('SC-PUSH-011 — clé du serveur non configurée : « off », aucun abonnement', async () => {
    const ctx = setup({ record: { account: ALICE.id, expiresAt: 1000 }, subscribed: false });
    const starting = ctx.push.start();
    (await ctx.request('GET', '/api/push')).flush({ ...config, configured: false, publicKey: '' });
    await starting;
    expect(ctx.push.state()).toBe('off');
    expect(ctx.pushManager.subscribe).not.toHaveBeenCalled();
    expect(ctx.toast.show).not.toHaveBeenCalled();
  });

  it('SC-PUSH-011 — autre compte sans abonnement : pas de réabonnement, enregistrement supprimé', async () => {
    const ctx = setup({
      record: { account: ALICE.id, expiresAt: 1000 },
      subscribed: false,
      user: BOB,
    });
    await ctx.push.start();
    expect(ctx.caches.record()).toBeNull();
    expect(ctx.push.state()).toBe('off');
    expect(ctx.pushManager.subscribe).not.toHaveBeenCalled();
    ctx.http.verify();
  });

  it('SC-PUSH-011 — permission retirée ou jamais donnée, ou aucun enregistrement : pas de réabonnement', async () => {
    const record = { account: ALICE.id, expiresAt: 1000 };
    for (const options of [{ permission: 'default', record } as const, {}]) {
      TestBed.resetTestingModule();
      const ctx = setup({ ...options, subscribed: false });
      await ctx.push.start();
      expect(ctx.push.state()).toBe('off');
      expect(ctx.pushManager.subscribe).not.toHaveBeenCalled();
      ctx.http.verify();
    }
  });

  it('SC-PUSH-004 SC-PUSH-011 — abonnement encore présent, autre compte : rattaché, enregistrement remplacé', async () => {
    const ctx = setup({ record: { account: ALICE.id, expiresAt: 1000 }, user: BOB });
    await ctx.started();
    expect(ctx.push.state()).toBe('on');
    expect(ctx.pushManager.unsubscribed).toBe(0);
    expect(ctx.caches.record()).toEqual({ account: BOB.id, expiresAt: ctx.exp * 1000 });
  });

  it('SC-PUSH-011 — session plus récente ouverte dans un autre onglet : son abonnement est laissé', async () => {
    const ctx = setup();
    await ctx.started();
    const newer = { account: ALICE.id, expiresAt: (ctx.exp + HOUR) * 1000 };
    ctx.caches.setRecord(newer);
    await ctx.expire();
    await settle();
    expect(ctx.pushManager.unsubscribed).toBe(0);
    expect(ctx.caches.record()).toEqual(newer);
  });

  it.each(['déconnexion', 'expiration'])(
    'SC-PUSH-011 — %s pendant start() : ni abonnement, ni état « on », ni enregistrement remis',
    async (how) => {
      const ctx = setup();
      const starting = ctx.push.start();
      const attach = await ctx.request('POST', SUBSCRIPTIONS);
      if (how === 'déconnexion') {
        const forgetting = ctx.push.forget();
        (await ctx.request('DELETE', SUBSCRIPTIONS)).flush(null);
        await forgetting;
        ctx.auth.logout();
      } else {
        await ctx.expire();
      }
      attach.flush({ id: 1 });
      await starting;
      await settle();

      expect(ctx.push.state()).toBe('off');
      expect(ctx.push.currentHash()).toBeNull();
      expect(ctx.pushManager.current).toBeNull();
      if (how === 'déconnexion') expect(ctx.caches.record()).toBeNull();
    },
  );

  it('SC-PUSH-011 — déconnexion avant la fin de l’enregistrement du worker : ce navigateur est désabonné', async () => {
    const ctx = setup();
    let ready!: (value: unknown) => void;
    ctx.container.register.mockReturnValue(new Promise((resolve) => (ready = resolve)));
    const starting = ctx.push.start();
    const forgetting = ctx.push.forget();
    (await ctx.request('DELETE', SUBSCRIPTIONS)).flush(null);
    await forgetting;
    ctx.auth.logout();
    ready({ pushManager: ctx.pushManager });
    await starting;
    await settle();
    expect(ctx.pushManager.current).toBeNull();
    expect(ctx.push.state()).toBe('off');
    ctx.http.verify();
  });

  it('SC-PUSH-011 — déconnexion pendant enable() : l’abonnement créé trop tard est annulé, rien n’est envoyé', async () => {
    const ctx = setup({ permission: 'default', subscribed: false });
    let create!: () => void;
    const gate = new Promise<void>((resolve) => (create = resolve));
    const subscribe = ctx.pushManager.subscribe.getMockImplementation()!;
    ctx.pushManager.subscribe.mockImplementation(async () => {
      await gate;
      return subscribe();
    });
    const enabling = ctx.push.enable();
    (await ctx.request('GET', '/api/push')).flush(config);
    await vi.waitFor(() => expect(ctx.pushManager.subscribe).toHaveBeenCalled());
    await ctx.push.forget();
    ctx.auth.logout();
    create();

    // Sans annulation, enable() envoie ici un abonnement et attend sa réponse.
    await settle();
    ctx.http.expectNone(SUBSCRIPTIONS);
    expect(await enabling).toBe(false);
    expect(ctx.pushManager.current).toBeNull();
    expect(ctx.caches.record()).toBeNull();
    expect(ctx.push.state()).toBe('off');
    expect(ctx.push.busy()).toBe(false);
  });

  it('SC-PUSH-011 — nouvel onglet avec un jeton expiré : désabonné et enregistrement écrit même sans mise à jour préalable', async () => {
    const exp = inSeconds(-60);
    const ctx = setup({ exp });
    await ctx.expire();
    await vi.waitFor(() => expect(ctx.pushManager.current).toBeNull());
    await settle();
    expect(ctx.caches.record()).toEqual({ account: ALICE.id, expiresAt: exp * 1000 });
  });

  it('SC-PUSH-008 SC-PUSH-011 — bouton « Déconnexion » de la coquille : désabonnement avant la suppression du jeton', async () => {
    const ctx = setup();
    await ctx.started();
    const shell = TestBed.runInInjectionContext(() => new ShellComponent());
    const leaving = shell.logout();
    const removal = await ctx.request('DELETE', SUBSCRIPTIONS);
    expect(removal.request.headers.has('Authorization')).toBe(true);
    removal.flush(null);
    await leaving;
    expect(ctx.auth.token()).toBeNull();
    expect(ctx.caches.record()).toBeNull();
    expect(ctx.pushManager.current).toBeNull();
  });
});
