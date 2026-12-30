import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ProfileComponent } from './profile.component';

// États de l'activation des notifications (docs/specs/notifications-push.md, SC-PUSH-001,
// « Limites »). Vrai PushService ; navigateur simulé (PushManager, permission, service worker).
// Le cas nominal est joué par e2e/tranches/push.spec.ts.

const UNSUPPORTED = 'Ce navigateur ne gère pas les notifications push.';
const IPHONE = 'Sur iPhone et iPad : ajoutez Taskora à l’écran d’accueil';

interface Browser {
  configured?: boolean;
  permission?: NotificationPermission;
  push?: boolean;
  userAgent?: string;
}

async function setup({
  configured = true,
  permission = 'granted',
  push = true,
  userAgent,
}: Browser) {
  const register = vi.fn().mockResolvedValue({
    pushManager: { getSubscription: () => Promise.resolve(null), subscribe: vi.fn() },
  });
  const requestPermission = vi.fn().mockResolvedValue(permission);
  Object.defineProperty(navigator, 'serviceWorker', {
    configurable: true,
    value: { addEventListener: vi.fn(), ready: Promise.resolve(), register },
  });
  vi.stubGlobal('isSecureContext', true);
  vi.stubGlobal('Notification', { permission: 'default', requestPermission });
  if (push) vi.stubGlobal('PushManager', class {});
  if (userAgent) vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(userAgent);

  TestBed.configureTestingModule({
    imports: [ProfileComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
  });
  const fixture = TestBed.createComponent(ProfileComponent);
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;
  const answerConfig = async () => {
    const request = await vi.waitFor(() => http.expectOne({ method: 'GET', url: '/api/push' }));
    request.flush({ configured, devices: [], publicKey: configured ? 'AQAB' : '' });
    await fixture.whenStable();
  };
  const activate = () =>
    Array.from(root.querySelectorAll('button')).find(
      (b) => b.textContent?.trim() === 'Activer les notifications',
    );
  const warning = () =>
    root.querySelector('.push-warn')?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
  return { activate, answerConfig, fixture, http, requestPermission, warning };
}

describe('ProfileComponent — états des notifications du navigateur', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    delete (navigator as unknown as Record<string, unknown>)['serviceWorker'];
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('SC-PUSH-001 — permission refusée au clic : état « bloquées » avec explication, aucun abonnement envoyé', async () => {
    const ctx = await setup({ permission: 'denied' });
    await ctx.answerConfig();
    ctx.activate()!.click();
    await ctx.answerConfig();

    await vi.waitFor(() =>
      expect(ctx.warning()).toBe(
        'Les notifications sont bloquées pour Taskora dans ce navigateur. Autorisez-les dans les réglages du site (icône à gauche de l’adresse), puis rechargez la page.',
      ),
    );
    ctx.http.expectNone('/api/push/subscriptions');
  });

  it('SC-PUSH-001 — VAPID absent (configured:false) : état « serveur non configuré », permission jamais demandée', async () => {
    const ctx = await setup({ configured: false });
    await ctx.answerConfig();

    await vi.waitFor(() => expect(ctx.warning()).toMatch(/^Le serveur n’est pas configuré/));
    expect(ctx.activate()).toBeUndefined();
    expect(ctx.requestPermission).not.toHaveBeenCalled();
  });

  it('SC-PUSH-001 — navigateur incompatible : message dédié, sans la consigne iPhone', async () => {
    const ctx = await setup({ push: false });
    await ctx.answerConfig();

    expect(ctx.warning()).toBe(UNSUPPORTED);
    expect(ctx.activate()).toBeUndefined();
  });

  it('SC-PUSH-001 — iPhone hors écran d’accueil : consigne d’ajout à l’écran d’accueil', async () => {
    const ctx = await setup({
      push: false,
      userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) Safari/604.1',
    });
    await ctx.answerConfig();

    expect(ctx.warning()).toContain(UNSUPPORTED);
    expect(ctx.warning()).toContain(IPHONE);
  });
});
