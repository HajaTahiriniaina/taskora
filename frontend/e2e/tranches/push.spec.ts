import { APIRequestContext, expect, Page } from '@playwright/test';

import { TestAccount } from '../support/accounts';
import { createBoardAccount, expectToast, waitApi } from '../support/boards';
import { call, raw } from '../support/notif-attach';
import { storeSession, TOKEN_KEY } from '../support/session';
import {
  expectServedBy,
  pushEndpoint,
  pushProbe,
  sha256Hex,
  simulatePushManager,
  test,
} from '../support/tranches';

// Notifications du navigateur (docs/specs/notifications-push.md, SC-PUSH-001, 007, 008).
// Simulés : PushManager et la permission (navigateur, cf. simulatePushManager) et le service push
// (doublure fcm.googleapis.com). Service worker, API et envoi chiffré sont réels.

const REFUSED = 'Le service de notification du navigateur a refusé le message.';
const SENT = 'Notification de test envoyée : elle doit apparaître en bannière.';

interface PushConfig {
  configured: boolean;
  devices: { endpointHash: string; id: number }[];
  publicKey: string;
}

async function pushConfig(request: APIRequestContext, account: TestAccount): Promise<PushConfig> {
  const response = await raw(request, account, 'GET', '/api/push');
  expect(response.status(), 'GET /api/push').toBe(200);
  expectServedBy(response, 'notification');
  return (await response.json()) as PushConfig;
}

async function openProfile(page: Page, account: TestAccount): Promise<void> {
  await storeSession(page, account);
  const loaded = waitApi(page, 'GET', '/api/push');
  await page.goto('/profile');
  expectServedBy(await loaded, 'notification');
  await expect(page.getByText('Désactivées sur ce navigateur')).toBeVisible();
}

/** Clique « Activer les notifications » dans le profil et attend l'abonnement persisté. */
async function enable(page: Page): Promise<void> {
  const subscribed = waitApi(page, 'POST', '/api/push/subscriptions');
  await page.getByRole('main').getByRole('button', { name: 'Activer les notifications' }).click();
  const response = await subscribed;
  expect(response.status(), 'POST /api/push/subscriptions').toBe(201);
  expectServedBy(response, 'notification');
  await expect(page.getByText('Activées sur ce navigateur')).toBeVisible();
}

function devices(page: Page) {
  return page.getByRole('listitem').filter({
    has: page.getByRole('button', { name: 'Ne plus notifier cet appareil' }),
  });
}

test(
  'SC-PUSH-001 SC-PUSH-007 SC-PUSH-008 — activer, « cet appareil » persisté, envoyer un test, désactiver',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-PUSH-001', 'Alice');
    const endpoint = pushEndpoint('e2e');
    await simulatePushManager(page, endpoint);
    await openProfile(page, alice);
    await enable(page);

    await expect(devices(page)).toHaveCount(1);
    await expect(devices(page)).toContainText('cet appareil');
    await expect(devices(page)).toContainText('Chrome');
    const config = await pushConfig(request, alice);
    expect(config.configured).toBe(true);
    expect(config.devices.map((d) => d.endpointHash)).toEqual([await sha256Hex(endpoint)]);
    const probe = await pushProbe(page);
    expect(probe.applicationServerKey, 'applicationServerKey = clé publique du serveur').toBe(
      config.publicKey.replace(/=+$/, ''),
    );

    const tested = waitApi(page, 'POST', '/api/push/test');
    await page.getByRole('button', { name: 'Envoyer un test' }).click();
    const response = await tested;
    expect(response.status(), 'POST /api/push/test').toBe(200);
    expectServedBy(response, 'notification');
    expect(await response.json()).toEqual({ sent: true });
    await expectToast(page, SENT);

    const removed = waitApi(page, 'DELETE', '/api/push/subscriptions');
    await page.getByRole('button', { exact: true, name: 'Désactiver' }).click();
    const deletion = await removed;
    expect(deletion.status(), 'DELETE /api/push/subscriptions').toBe(204);
    expectServedBy(deletion, 'notification');
    await expect(page.getByText('Désactivées sur ce navigateur')).toBeVisible();
    await expect(devices(page)).toHaveCount(0);
    expect((await pushConfig(request, alice)).devices).toEqual([]);
    expect((await pushProbe(page)).unsubscribed).toBe(1);
  },
);

test(
  'SC-PUSH-007 — le service push refuse le message : 400 et message exact',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-PUSH-007', 'Alice');
    await simulatePushManager(page, pushEndpoint('refuse'));
    await openProfile(page, alice);
    await enable(page);

    const tested = waitApi(page, 'POST', '/api/push/test');
    await page.getByRole('button', { name: 'Envoyer un test' }).click();
    const response = await tested;
    expect(response.status(), 'POST /api/push/test').toBe(400);
    expectServedBy(response, 'notification');
    expect(((await response.json()) as { error: string }).error).toBe(REFUSED);
    await expectToast(page, REFUSED);
  },
);

test(
  'SC-PUSH-008 — retirer un autre appareil ; l’appareil d’autrui est introuvable ; la déconnexion désabonne',
  { tag: '@tranches' },
  async ({ page, request }) => {
    const bob = await createBoardAccount(request, 'SC-PUSH-008', 'Bob');
    const alice = await createBoardAccount(request, 'SC-PUSH-008', 'Alice');
    const endpoint = pushEndpoint('e2e');
    await simulatePushManager(page, endpoint);

    // Second appareil de Bob et appareil d'Alice, abonnés par l'API avec de vraies clés.
    await page.goto('/');
    const keys = await page.evaluate(async () => {
      const encode = (data: ArrayBuffer | Uint8Array) =>
        btoa(String.fromCharCode(...new Uint8Array(data)))
          .replace(/\+/g, '-')
          .replace(/\//g, '_')
          .replace(/=+$/, '');
      const pair = await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, [
        'deriveBits',
      ]);
      return {
        auth: encode(crypto.getRandomValues(new Uint8Array(16))),
        p256dh: encode(await crypto.subtle.exportKey('raw', pair.publicKey)),
      };
    });
    const subscribe = (account: TestAccount, device: string) =>
      call<{ id: number }>(request, account, 'POST', '/api/push/subscriptions', 201, {
        device,
        endpoint: pushEndpoint('e2e'),
        keys,
      });
    await subscribe(bob, 'Autre appareil');
    const foreign = await subscribe(alice, 'Appareil d’Alice');

    await openProfile(page, bob);
    await enable(page);
    await expect(devices(page)).toHaveCount(2);

    const removed = waitApi(page, 'DELETE', /^\/api\/push\/devices\/\d+$/);
    await devices(page)
      .filter({ hasText: 'Autre appareil' })
      .getByRole('button', { name: 'Ne plus notifier cet appareil' })
      .click();
    const deletion = await removed;
    expect(deletion.status(), 'DELETE /api/push/devices/{id}').toBe(204);
    expectServedBy(deletion, 'notification');
    await expect(devices(page)).toHaveCount(1);
    await expect(devices(page)).toContainText('cet appareil');

    const refused = await raw(request, bob, 'DELETE', `/api/push/devices/${foreign.id}`);
    expect(refused.status(), 'appareil d’Alice').toBe(404);
    expectServedBy(refused, 'notification');
    expect(((await refused.json()) as { error: string }).error).toBe('Appareil introuvable.');
    expect((await pushConfig(request, alice)).devices).toHaveLength(1);

    const unsubscribed = waitApi(page, 'DELETE', '/api/push/subscriptions');
    await page.getByRole('button', { name: 'Menu utilisateur' }).click();
    await page.getByRole('button', { name: 'Déconnexion' }).click();
    const logout = await unsubscribed;
    expect(logout.status(), 'DELETE /api/push/subscriptions').toBe(204);
    // Désabonnement avant la suppression du jeton : la requête portait encore la session.
    expect(logout.request().headers()['authorization'] !== undefined).toBe(true);
    await expect(page).toHaveURL(/\/login$/);
    expect(await page.evaluate((key) => localStorage.getItem(key) === null, TOKEN_KEY)).toBe(true);
    expect((await pushProbe(page)).unsubscribed).toBe(1);
    expect((await pushConfig(request, bob)).devices).toEqual([]);
  },
);
