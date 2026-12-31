import source from '../../../public/push-sw.js' with { loader: 'text' };
import { FakeCaches, fakePushManager, PUSH_CACHE, PUSH_SESSION_URL } from '../../../testing/push';

// Service worker réel (public/push-sw.js) exécuté avec un `self` simulé
// (docs/specs/notifications-push.md, SC-PUSH-011).

const EXPIRED_BODY =
  'Votre session Taskora a expiré. Reconnectez-vous pour recevoir vos notifications.';
const MESSAGE = {
  body: 'Alice vous a assigné la carte « Budget »',
  tag: 'card-12',
  title: 'Tableau confidentiel',
  type: 'card_assigned',
  url: '/boards/3?card=12',
};
const HOUR = 3_600_000;

type Listener = (event: unknown) => void;

function worker({ subscribed = true } = {}) {
  const listeners = new Map<string, Listener>();
  const caches = new FakeCaches();
  const pushManager = fakePushManager(subscribed);
  const tab = { focus: vi.fn(), postMessage: vi.fn(), url: 'http://localhost/boards' };
  const showNotification = vi.fn().mockResolvedValue(undefined);
  const clients = {
    claim: vi.fn(),
    matchAll: vi.fn().mockResolvedValue([tab]),
    openWindow: vi.fn().mockResolvedValue(null),
  };
  const self = {
    addEventListener: (type: string, listener: Listener) => listeners.set(type, listener),
    caches,
    clients,
    location: { origin: 'http://localhost' },
    registration: { pushManager, showNotification },
    skipWaiting: vi.fn(),
  };
  new Function('self', 'caches', 'clients', 'registration', source)(
    self,
    caches,
    clients,
    self.registration,
  );
  const dispatch = async (type: string, event: object) => {
    const pending: Promise<unknown>[] = [];
    listeners.get(type)!({ ...event, waitUntil: (p: Promise<unknown>) => pending.push(p) });
    await Promise.all(pending);
  };
  const push = (data: unknown = MESSAGE) =>
    dispatch('push', { data: { json: () => data, text: () => JSON.stringify(data) } });
  const click = (url: unknown) =>
    dispatch('notificationclick', { notification: { close: vi.fn(), data: { url } } });
  return { caches, click, clients, push, pushManager, self, showNotification, tab };
}

function expectShown(ctx: ReturnType<typeof worker>) {
  expect(ctx.showNotification).toHaveBeenCalledTimes(1);
  expect(ctx.showNotification).toHaveBeenCalledWith(
    MESSAGE.title,
    expect.objectContaining({
      body: MESSAGE.body,
      data: { url: MESSAGE.url },
      tag: MESSAGE.tag,
    }),
  );
  expect(ctx.tab.postMessage).toHaveBeenCalledWith({ payload: MESSAGE, type: 'taskora-push' });
  expect(ctx.pushManager.unsubscribed).toBe(0);
}

function expectNeutral(ctx: ReturnType<typeof worker>) {
  expect(ctx.showNotification).toHaveBeenCalledTimes(1);
  const [title, options] = ctx.showNotification.mock.calls[0];
  expect(title).toBe('Taskora');
  expect(options).toMatchObject({ body: EXPIRED_BODY, data: { url: '/login' } });
  const shown = JSON.stringify(ctx.showNotification.mock.calls);
  for (const secret of [MESSAGE.title, MESSAGE.body, MESSAGE.url, MESSAGE.tag]) {
    expect(shown).not.toContain(secret);
  }
  expect(ctx.tab.postMessage).not.toHaveBeenCalled();
}

describe('push-sw.js — session expirée', () => {
  it('SC-PUSH-011 — sans enregistrement (abonné avant la mise à jour) : bannière et onglets comme avant', async () => {
    const ctx = worker();
    await ctx.push();
    expectShown(ctx);
  });

  it('SC-PUSH-011 — session en cours : bannière et onglets comme avant', async () => {
    const ctx = worker();
    ctx.caches.setRecord({ account: 7, expiresAt: Date.now() + HOUR });
    await ctx.push();
    expectShown(ctx);
  });

  it.each([
    ['illisible', 'pas du JSON'],
    ['null', 'null'],
    ['sans date', '{"account":7}'],
  ])('SC-PUSH-011 — enregistrement %s : traité comme absent', async (_label, raw) => {
    const ctx = worker();
    ctx.caches.setRaw(raw);
    await ctx.push();
    expectShown(ctx);
  });

  it('SC-PUSH-011 — session expirée : contenu ni affiché ni transmis, bannière neutre, désabonnement, enregistrement gardé', async () => {
    const ctx = worker();
    const record = { account: 7, expiresAt: Date.now() - 1000 };
    ctx.caches.setRecord(record);
    await ctx.push();

    expectNeutral(ctx);
    expect(ctx.pushManager.unsubscribed).toBe(1);
    expect(ctx.pushManager.current).toBeNull();
    expect(ctx.caches.record()).toEqual(record);
    expect(ctx.caches.stores.get(PUSH_CACHE)?.has(PUSH_SESSION_URL)).toBe(true);
  });

  it('SC-PUSH-011 — plusieurs messages après l’expiration : la même bannière est remplacée, sans nouvelle alerte', async () => {
    const ctx = worker();
    ctx.caches.setRecord({ account: 7, expiresAt: Date.now() - 1000 });
    await ctx.push();
    await ctx.push({ ...MESSAGE, tag: 'card-13' });

    const options = ctx.showNotification.mock.calls.map(([, o]) => o);
    expect(options).toHaveLength(2);
    expect(options[0].tag).toBeTruthy();
    expect(options[1].tag).toBe(options[0].tag);
    expect(options[1].renotify ?? false).toBe(false);
  });

  it('SC-PUSH-011 — désabonnement impossible : la bannière neutre s’affiche quand même', async () => {
    const ctx = worker();
    ctx.caches.setRecord({ account: 7, expiresAt: Date.now() - 1000 });
    ctx.pushManager.getSubscription.mockRejectedValue(new Error('indisponible'));
    await ctx.push();
    expectNeutral(ctx);
  });

  it('SC-PUSH-011 — Cache Storage refusé : comportement d’avant, sans exception', async () => {
    const ctx = worker();
    vi.spyOn(ctx.caches, 'open').mockRejectedValue(new Error('refusé'));
    vi.spyOn(ctx.caches, 'match').mockRejectedValue(new Error('refusé'));
    await ctx.push();
    expectShown(ctx);
  });

  it('SC-PUSH-011 — clic sur la bannière neutre : /login, dans l’onglet ouvert ou une fenêtre', async () => {
    const ctx = worker();
    await ctx.click('/login');
    expect(ctx.tab.postMessage).toHaveBeenCalledWith({ type: 'taskora-open', url: '/login' });

    ctx.clients.matchAll.mockResolvedValue([]);
    await ctx.click('/login');
    expect(ctx.clients.openWindow).toHaveBeenCalledWith('/login');
  });
});
