import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ApiService } from '@taskora/core/api.service';

import { jwt, SERVER } from '../../../testing/fakes';
import { providers, signedIn } from '../../../testing/harness';
import { MobileApi } from './mobile-api.service';
import { SessionService } from './session.service';

describe('Cache HTTP de la webview', () => {
  it('SC-MOB-050 aucune réponse de l’API n’y est gardée : il est en clair sur le téléphone', async () => {
    providers({ secure: signedIn(jwt(), 'jeton-long') });
    await TestBed.inject(SessionService).restore();
    const http = TestBed.inject(HttpTestingController);

    TestBed.inject(ApiService).boards().subscribe();
    TestBed.inject(ApiService).me().subscribe();
    TestBed.inject(MobileApi).snapshot(1, 'W/"a"').subscribe();
    TestBed.inject(MobileApi).refresh('jeton-long').subscribe();

    const requests = http.match(({ url }) => url.startsWith(SERVER));
    expect(requests).toHaveLength(4);
    for (const { request } of requests) {
      expect(request.cache, request.url).toBe('no-store');
    }
  });
});
