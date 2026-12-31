import { HttpEventType, provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { ApiService } from '@taskora/core/api.service';

import { AttachmentUploadsService } from './attachment-uploads.service';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

// File d'attente des envois (docs/specs/attachments.md, SC-ATTACH-071). Vrais service et intercepteur.

const URL = '/api/cards/5/attachments';
const REFUSED = { error: 'Trop de requêtes. Réessayez dans quelques secondes.' };

function setup() {
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
  const http = TestBed.inject(HttpTestingController);
  const uploads = TestBed.inject(AttachmentUploadsService);
  const added: string[] = [];
  uploads.added.subscribe(({ attachment }) => added.push(attachment.name));
  const started: TestRequest[] = [];
  /** Envois partis depuis le dernier appel. */
  const sent = () => {
    const now = http.match(() => true);
    started.push(...now);
    return now;
  };
  const store = (r: TestRequest) => r.flush({ id: 1, name: nameOf(r) }, CREATED);
  return { added, http, sent, started, store, toast, uploads };
}

const CREATED = { status: 201, statusText: 'Created' };

function nameOf(r: TestRequest): string {
  return ((r.request.body as FormData).get('file') as File).name;
}

function files(n: number): File[] {
  return Array.from({ length: n }, (_, i) => new File(['x'.repeat(10)], `f${i + 1}.txt`));
}

function refuse(r: TestRequest, status = 429, headers: Record<string, string> = {}) {
  r.flush(REFUSED, { headers, status, statusText: 'Refus' });
}

describe('AttachmentUploadsService — file d’attente', () => {
  beforeEach(() => {
    localStorage.clear();
    vi.useFakeTimers();
  });
  afterEach(() => vi.useRealTimers());

  it('SC-ATTACH-071 — 50 fichiers : trois envois à la fois au plus, dans l’ordre, tous enregistrés', () => {
    const { added, http, sent, started, store, uploads } = setup();
    uploads.upload(5, files(50));

    expect(uploads.pending().map((p) => p.name)).toEqual(files(50).map((f) => f.name));
    const running = sent();
    expect(running).toHaveLength(3);
    while (running.length) {
      store(running.shift()!);
      running.push(...sent());
      expect(running.length).toBeLessThanOrEqual(3);
    }

    expect(started.map(nameOf)).toEqual(files(50).map((f) => f.name));
    expect(added).toHaveLength(50);
    expect(uploads.pending()).toEqual([]);
    http.verify();
  });

  it('SC-ATTACH-071 — limite commune à toutes les cartes', () => {
    const { sent, uploads } = setup();
    uploads.upload(5, files(2));
    uploads.upload(6, files(5));

    expect(sent()).toHaveLength(3);
  });

  it('SC-ATTACH-071 — progression propre à chaque fichier ; un fichier en attente reste à zéro', () => {
    const { sent, uploads } = setup();
    uploads.upload(5, files(4));
    sent()[1].event({ loaded: 5, total: 10, type: HttpEventType.UploadProgress });

    expect(uploads.pending().map((p) => p.progress)).toEqual([0, 50, 0, 0]);
    expect(uploads.progressByCard().get(5)).toBe(12);
  });

  it('SC-ATTACH-071 — annuler un envoi en cours l’interrompt et lance le suivant', () => {
    const { sent, uploads } = setup();
    uploads.upload(5, files(4));
    const running = sent();
    uploads.cancel(uploads.pending()[0].uid);

    expect(running[0].cancelled).toBe(true);
    expect(sent().map(nameOf)).toEqual(['f4.txt']);
    expect(uploads.pending().map((p) => p.name)).toEqual(['f2.txt', 'f3.txt', 'f4.txt']);
  });

  it('SC-ATTACH-071 — annuler un fichier en attente : il ne part jamais', () => {
    const { sent, store, uploads } = setup();
    uploads.upload(5, files(5));
    uploads.cancel(uploads.pending()[3].uid);
    store(sent()[0]);

    expect(sent().map(nameOf)).toEqual(['f5.txt']);
  });

  it.each([
    [429, '7', 7],
    [503, '7', 7],
    [429, '', 5],
  ])(
    'SC-ATTACH-071 — refus %i, Retry-After « %s » : même fichier renvoyé après %i s, sans message',
    (status, after, seconds) => {
      const { added, sent, store, toast, uploads } = setup();
      uploads.upload(5, files(4));
      const first = sent()[0];
      first.event({ loaded: 10, total: 10, type: HttpEventType.UploadProgress });
      refuse(first, status, after ? { 'Retry-After': after } : {});

      // Sa place reste prise : inutile d'envoyer un autre fichier à un serveur saturé.
      vi.advanceTimersByTime(seconds * 1000 - 1);
      expect(sent()).toEqual([]);
      expect(uploads.pending()[0]).toMatchObject({ loaded: 0, progress: 0, saving: false });
      vi.advanceTimersByTime(1001);
      const again = sent();
      expect(again.map(nameOf)).toEqual(['f1.txt']);
      store(again[0]);

      expect(added).toEqual(['f1.txt']);
      expect(toast.show).not.toHaveBeenCalled();
    },
  );

  it('SC-ATTACH-071 — annuler pendant l’attente d’une reprise : rien n’est renvoyé', () => {
    const { http, sent, uploads } = setup();
    uploads.upload(5, files(1));
    refuse(sent()[0]);
    uploads.cancel(uploads.pending()[0].uid);
    vi.advanceTimersByTime(120_000);

    http.expectNone(URL);
    expect(uploads.pending()).toEqual([]);
  });

  it('SC-ATTACH-071 — serveur saturé sans fin : abandon, message du serveur, suite de la file', () => {
    const { sent, toast, uploads } = setup();
    uploads.upload(5, files(4));
    let [mine] = sent();
    let tries = 0;
    while (mine && nameOf(mine) === 'f1.txt' && tries < 100) {
      tries++;
      refuse(mine);
      vi.advanceTimersByTime(60_000);
      [mine] = sent();
    }

    expect(tries).toBeGreaterThan(5);
    expect(tries).toBeLessThan(100);
    expect(nameOf(mine)).toBe('f4.txt');
    expect(toast.show.mock.calls).toEqual([[REFUSED.error, 'error']]);
  });

  it('SC-ATTACH-071 — autre erreur : message affiché, jamais renvoyé, le suivant part', () => {
    const { sent, toast, uploads } = setup();
    uploads.upload(5, files(4));
    sent()[0].flush({ error: 'Erreur interne du serveur.' }, { status: 500, statusText: 'E' });

    expect(sent().map(nameOf)).toEqual(['f4.txt']);
    vi.advanceTimersByTime(120_000);
    expect(sent()).toEqual([]);
    expect(toast.show.mock.calls).toEqual([['Erreur interne du serveur.', 'error']]);
  });

  it('SC-ATTACH-071 — fin de session : file vidée, rien ne part au nom du compte suivant', () => {
    const { sent, uploads } = setup();
    uploads.upload(5, files(10));
    const running = sent();
    TestBed.inject(AuthService).logout();

    expect(running.every((r) => r.cancelled)).toBe(true);
    expect(sent()).toEqual([]);
    expect(uploads.pending()).toEqual([]);
    uploads.upload(5, files(1));
    expect(sent()).toHaveLength(1);
  });

  it('SC-ATTACH-071 — un fichier de l’éditeur passe avant les pièces jointes en attente', () => {
    const { sent, store, uploads } = setup();
    uploads.upload(5, files(5));
    const api = TestBed.inject(ApiService);
    uploads.queued(api.uploadFileEvents(new File(['i'], 'image.png')), true).subscribe();
    const running = sent();
    expect(running).toHaveLength(3);
    store(running[0]);

    expect(sent().map(nameOf)).toEqual(['image.png']);
  });
});
