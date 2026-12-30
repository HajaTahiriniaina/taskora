import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ToastService } from './toast.service';
import { TrelloTransferService } from './trello-transfer.service';

// Jeton expiré et limitation de débit (docs/specs/trello-import.md, SC-IMPORT-011), côté front.
// Réponses conformes à docs/contracts/openapi/import-service.yaml. Accès Trello fictifs.

const URL = '/api/boards/1/trello-files';
const CREDENTIALS = { account: 'Compte de test', key: 'cle-test', token: 'jeton-test' };
const STATUS = { done: 0, failed: 0, failures: [], pending: 2, pendingBytes: 20, total: 2 };

async function setup() {
  vi.useFakeTimers();
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      { provide: ToastService, useValue: toast },
    ],
  });
  const service = TestBed.inject(TrelloTransferService);
  const http = TestBed.inject(HttpTestingController);
  const tick = (ms = 0) => vi.advanceTimersByTimeAsync(ms);
  const transfers = () => http.match({ method: 'POST', url: `${URL}/transfer` });
  service.setCredentials(CREDENTIALS);
  const done = service.start(1);
  await tick();
  http.expectOne({ method: 'GET', url: URL }).flush(STATUS);
  await tick();
  return { done, http, service, tick, toast, transfers };
}

describe('TrelloTransferService — jeton refusé et limitation de débit', () => {
  afterEach(() => vi.useRealTimers());

  it('SC-IMPORT-011 — 422 : copie arrêtée avec le message, aucun fichier marqué en échec, accès oublié puis reprise avec un nouveau jeton', async () => {
    const ctx = await setup();
    const [first] = ctx.transfers();
    first.flush(
      { error: 'Accès Trello refusé.' },
      { status: 422, statusText: 'Unprocessable Content' },
    );
    await ctx.done;

    expect(ctx.service.state()).toMatchObject({
      error: 'Accès Trello refusé.',
      failed: 0,
      pending: 2,
      running: false,
    });
    expect(ctx.service.credentials(), 'jeton refusé : à redemander').toBeNull();
    await ctx.tick(120_000);
    expect(ctx.transfers(), 'aucune nouvelle tentative avec le jeton refusé').toHaveLength(0);

    ctx.service.setCredentials({ ...CREDENTIALS, token: 'jeton-neuf' });
    void ctx.service.start(1);
    await ctx.tick();
    ctx.http.expectOne({ method: 'GET', url: URL }).flush(STATUS);
    await ctx.tick();
    const [retry] = ctx.transfers();
    expect(retry.request.body).toMatchObject({ token: 'jeton-neuf' });
    expect(ctx.service.state()).toMatchObject({ error: null, running: true });
  });

  it.each([30, 60, 10])(
    'SC-IMPORT-011 — retryAfter: %i : la tranche suivante ne part qu’au terme de ce délai',
    async (retryAfter) => {
      const ctx = await setup();
      ctx.transfers()[0].flush({ ...STATUS, errors: [], retryAfter, transferred: [] });
      await ctx.tick();
      expect(ctx.service.state()?.waitingSeconds).toBe(retryAfter);

      await ctx.tick(retryAfter * 1000 - 1);
      expect(ctx.transfers(), 'pas avant l’échéance').toHaveLength(0);
      await ctx.tick(1);
      expect(ctx.transfers(), 'à l’échéance').toHaveLength(1);
      expect(ctx.service.state()).toMatchObject({ failed: 0, running: true, waitingSeconds: 0 });
    },
  );
});
