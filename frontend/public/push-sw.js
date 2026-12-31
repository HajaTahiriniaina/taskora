/*
 * Taskora service worker: browser notifications (Web Push) only — no offline cache.
 * Receives the messages sent by the API (PushSender) and shows them as banners, even when no
 * Taskora tab is open. A click opens the card in an existing tab (or a new one).
 * Once the session of the subscribed account has expired, the content is no longer shown: the
 * browser is unsubscribed and a neutral banner invites to log in again.
 */
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

/** Only paths of this site are opened (never another origin). */
function safePath(url) {
  return typeof url === 'string' && url.startsWith('/') && !url.startsWith('//') ? url : '/boards';
}

/**
 * True when the page left a « push session » record whose date has passed (written by
 * src/app/core/push-session.ts: change both together). No readable record: false.
 */
async function sessionExpired() {
  try {
    const cache = await self.caches.open('taskora-push');
    const response = await cache.match('/push-session');
    const record = response ? await response.json() : null;
    return !!record && typeof record.expiresAt === 'number' && record.expiresAt <= Date.now();
  } catch {
    return false;
  }
}

/** Expired session: nothing of the message is shown or passed on. The record is kept. */
async function endSubscription() {
  try {
    const subscription = await self.registration.pushManager.getSubscription();
    if (subscription) await subscription.unsubscribe(); // the API drops it at its next message (410)
  } catch {
    /* retried at the next message */
  }
  // Browsers require a visible notification for each message
  await self.registration.showNotification('Taskora', {
    body: 'Votre session Taskora a expiré. Reconnectez-vous pour recevoir vos notifications.',
    tag: 'taskora-session-expired',
    icon: '/icon-192.png',
    badge: '/badge-96.png',
    lang: 'fr',
    data: { url: '/login' },
  });
}

self.addEventListener('push', (event) => {
  let data = {};
  try {
    data = event.data ? event.data.json() : {};
  } catch {
    data = { body: event.data ? event.data.text() : '' };
  }
  event.waitUntil(
    (async () => {
      if (await sessionExpired()) {
        await endSubscription();
        return;
      }
      // Open tabs refresh their notification list right away
      const tabs = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
      tabs.forEach((tab) => tab.postMessage({ type: 'taskora-push', payload: data }));
      await self.registration.showNotification(String(data.title || 'Taskora'), {
        body: String(data.body || ''),
        tag: data.tag || undefined,
        renotify: !!data.tag,
        icon: '/icon-192.png',
        badge: '/badge-96.png',
        lang: 'fr',
        data: { url: safePath(data.url) },
      });
    })(),
  );
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const path = safePath(event.notification.data && event.notification.data.url);
  event.waitUntil(
    (async () => {
      const tabs = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
      const tab = tabs.find((t) => new URL(t.url).origin === self.location.origin);
      if (tab) {
        await tab.focus();
        tab.postMessage({ type: 'taskora-open', url: path }); // Angular navigates without reloading
        return;
      }
      await self.clients.openWindow(path);
    })(),
  );
});
