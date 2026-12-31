import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { SERVER } from '../../../testing/fakes';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { ServerHealthService } from './server-health.service';
import { SessionService } from './session.service';

const HEALTH = `${SERVER}/api/health`;

describe('ServerHealthService', () => {
  async function ask(options: Options = {}) {
    providers(options);
    await TestBed.inject(SessionService).restore();
    const result = TestBed.inject(ServerHealthService).check();
    await settle();
    return { http: TestBed.inject(HttpTestingController), result };
  }

  it('SC-MOB-005 serveur joignable, sans jeton même connecté', async () => {
    const { http, result } = await ask({ secure: signedIn() });
    const request = http.expectOne(HEALTH);

    expect(request.request.method).toBe('GET');
    expect(request.request.headers.has('Authorization')).toBe(false);
    request.flush({ app: 'Taskora', status: 'ok' });
    await expect(result).resolves.toBe('ok');
  });

  it.each([404, 500, 502, 503, 504])(
    'SC-MOB-006 réponse %i : serveur indisponible',
    async (status) => {
      const { http, result } = await ask();

      http
        .expectOne(HEALTH)
        .flush({ error: 'Erreur interne du serveur.' }, { status, statusText: 'Erreur' });

      await expect(result).resolves.toBe('unavailable');
    },
  );

  it('SC-MOB-006 aucune réponse : serveur injoignable', async () => {
    const { http, result } = await ask();

    http.expectOne(HEALTH).error(new ProgressEvent('error'));

    await expect(result).resolves.toBe('unreachable');
  });

  it('SC-MOB-006 aucune adresse : non configuré, aucun appel', async () => {
    const { http, result } = await ask({ serverUrl: null });

    await expect(result).resolves.toBe('not-configured');
    http.expectNone(() => true);
  });
});
