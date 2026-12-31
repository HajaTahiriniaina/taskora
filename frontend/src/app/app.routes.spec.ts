import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal, Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Route, Router } from '@angular/router';

import { routes } from './app.routes';
import { AuthService } from './core/auth.service';
import { LegalNoticeComponent } from './pages/legal/legal-notice.component';
import { PrivacyComponent } from './pages/legal/privacy.component';
import { NotFoundComponent } from './pages/not-found/not-found.component';

const LEGAL: [string, Type<unknown>][] = [
  ['mentions-legales', LegalNoticeComponent],
  ['confidentialite', PrivacyComponent],
];

const load = (route: Route | undefined) => Promise.resolve(route?.loadComponent?.());

describe('app.routes — pages légales', () => {
  it.each(LEGAL)(
    'SC-PROD-601 — /%s : route de premier niveau sans garde, chargée à la demande, avant **',
    async (path, component) => {
      const index = routes.findIndex((r) => r.path === path);
      const wildcard = routes.findIndex((r) => r.path === '**');

      expect(index, `route ${path}`).toBeGreaterThanOrEqual(0);
      expect(index).toBeLessThan(wildcard);
      const route = routes[index];
      expect(route.canActivate).toBeUndefined();
      expect(route.canActivateChild).toBeUndefined();
      expect(route.canMatch).toBeUndefined();
      expect(route.redirectTo).toBeUndefined();
      expect(route.component, 'pas de chargement immédiat').toBeUndefined();
      expect(await load(route)).toBe(component);
    },
  );

  describe.each([
    ['sans session', false],
    ['avec une session', true],
  ])('%s', (label, loggedIn) => {
    it.each(LEGAL)(
      `SC-PROD-601 — /%s ${label} : la page s'ouvre, sans redirection`,
      async (path, component) => {
        TestBed.configureTestingModule({
          providers: [
            provideRouter(routes),
            provideHttpClient(),
            provideHttpClientTesting(),
            { provide: AuthService, useValue: { isLoggedIn: signal(loggedIn) } },
          ],
        });
        const router = TestBed.inject(Router);

        await router.navigateByUrl(`/${path}`);

        expect(router.url).toBe(`/${path}`);
        expect(
          await load(router.routerState.snapshot.root.firstChild?.routeConfig ?? undefined),
        ).toBe(component);
      },
    );
  });
});

describe('app.routes — adresse inconnue', () => {
  it.each([
    ['sans session', false],
    ['avec une session', true],
  ])('SC-PROD-212 — %s : page « introuvable », adresse conservée', async (_label, loggedIn) => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: { isLoggedIn: signal(loggedIn) } },
      ],
    });
    const router = TestBed.inject(Router);

    await router.navigateByUrl('/adresse/inconnue?x=1');

    expect(router.url).toBe('/adresse/inconnue?x=1');
    const route = router.routerState.snapshot.root.firstChild?.routeConfig ?? undefined;
    expect(route?.path).toBe('**');
    expect(await load(route)).toBe(NotFoundComponent);
  });
});
