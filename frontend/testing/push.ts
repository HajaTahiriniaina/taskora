// Navigateur simulé pour les notifications (SC-PUSH-011) : Cache Storage, abonnement Web Push,
// permission. Partagé par les tests de PushService et du service worker.

export const PUSH_CACHE = 'taskora-push';
export const PUSH_SESSION_URL = '/push-session';
export const ENDPOINT = 'https://fcm.googleapis.com/fcm/send/navigateur-de-test';

const path = (request: Request | string | URL) =>
  new URL(request instanceof Request ? request.url : String(request), 'http://localhost').pathname;

/** Cache Storage en mémoire : le contenu est gardé en texte, pour pouvoir l'inspecter. */
export class FakeCaches {
  readonly stores = new Map<string, Map<string, string>>();

  async delete(name: string) {
    return this.stores.delete(name);
  }

  /** Tout ce qui est stocké, pour y chercher ce qui ne doit pas s'y trouver. */
  dump(): string {
    return JSON.stringify(Array.from(this.stores, ([name, store]) => [name, ...store]));
  }

  async has(name: string) {
    return this.stores.has(name);
  }

  async match(request: string, options?: { cacheName?: string }) {
    for (const [name, store] of this.stores) {
      if (options?.cacheName && options.cacheName !== name) continue;
      const body = store.get(path(request));
      if (body !== undefined) return new Response(body);
    }
    return undefined;
  }

  async open(name: string) {
    const store = this.stores.get(name) ?? new Map<string, string>();
    this.stores.set(name, store);
    return {
      delete: async (request: string) => store.delete(path(request)),
      match: async (request: string) => {
        const body = store.get(path(request));
        return body === undefined ? undefined : new Response(body);
      },
      put: async (request: string, response: Response) => {
        store.set(path(request), await response.text());
      },
    };
  }

  /** L'enregistrement « session push », ou `null`. */
  record(): unknown {
    const body = this.stores.get(PUSH_CACHE)?.get(PUSH_SESSION_URL);
    return body === undefined ? null : JSON.parse(body);
  }

  setRaw(body: string) {
    this.stores.set(PUSH_CACHE, new Map([[PUSH_SESSION_URL, body]]));
  }

  setRecord(value: unknown) {
    this.setRaw(JSON.stringify(value));
  }
}

/** Un navigateur : l'abonnement courant, et ce que la page en a fait. */
export function fakePushManager(subscribed: boolean) {
  const browser = {
    current: null as null | PushSubscription,
    getSubscription: vi.fn(async () => browser.current),
    subscribe: vi.fn(async () => (browser.current = subscription())),
    unsubscribed: 0,
  };
  function subscription(): PushSubscription {
    const sub = {
      endpoint: ENDPOINT,
      toJSON: () => ({ endpoint: ENDPOINT, keys: { auth: 'auth-test', p256dh: 'cle-test' } }),
      unsubscribe: async () => {
        browser.unsubscribed += 1;
        if (browser.current === (sub as unknown)) browser.current = null;
        return true;
      },
    };
    return sub as unknown as PushSubscription;
  }
  if (subscribed) browser.current = subscription();
  return browser;
}
