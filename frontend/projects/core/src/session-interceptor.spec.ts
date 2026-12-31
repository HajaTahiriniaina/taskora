import {
  HttpClient,
  HttpErrorResponse,
  provideHttpClient,
  withInterceptors,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { inject, InjectionToken } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { sessionInterceptor, SessionPolicy } from './session-interceptor';

describe('sessionInterceptor', () => {
  function setup(policy: SessionPolicy) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([sessionInterceptor(policy)])),
        provideHttpClientTesting(),
      ],
    });
    return {
      client: TestBed.inject(HttpClient),
      http: TestBed.inject(HttpTestingController),
    };
  }

  it('SC-MOB-011 — la requête envoyée est celle de la règle, lue dans un contexte d’injection', () => {
    const TOKEN = new InjectionToken('TOKEN', { factory: () => 'abc', providedIn: 'root' });
    const { client, http } = setup((request) => ({
      failed: () => undefined,
      request: request.clone({ setHeaders: { 'X-Essai': inject(TOKEN) } }),
    }));

    client.get('/api/me').subscribe();

    const sent = http.expectOne('/api/me');
    expect(sent.request.headers.get('X-Essai')).toBe('abc');
    sent.flush({});
  });

  it.each([0, 401, 500])(
    'SC-MOB-011 — statut %i : la règle décide de la réaction, l’appelant reçoit l’erreur',
    (status) => {
      const failed = vi.fn();
      const { client, http } = setup((request) => ({ failed, request }));
      let received: unknown;

      client.get('/api/boards').subscribe({ error: (e) => (received = e) });
      const sent = http.expectOne('/api/boards');
      if (status) sent.flush({}, { status, statusText: 'Refus' });
      else sent.error(new ProgressEvent('error'));

      expect(received).toBeInstanceOf(HttpErrorResponse);
      expect(failed.mock.calls).toEqual([[received]]);
    },
  );

  it('SC-MOB-011 — réponse réussie : aucune réaction', () => {
    const failed = vi.fn();
    const { client, http } = setup((request) => ({ failed, request }));

    client.get('/api/boards').subscribe();
    http.expectOne('/api/boards').flush([]);

    expect(failed).not.toHaveBeenCalled();
  });
});
