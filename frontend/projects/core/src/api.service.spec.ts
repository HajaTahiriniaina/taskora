import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ApiService } from './api.service';
import { CardFilters, EMPTY_FILTERS } from './models';

type Call = (api: ApiService, filters: CardFilters) => void;

interface Endpoint {
  call: Call;
  name: string;
  ownParams: Record<string, string>;
  path: string;
}

const ENDPOINTS: Endpoint[] = [
  {
    call: (api, filters) => api.boardCards(3, [11, 12], 30, filters).subscribe(),
    name: 'boardCards',
    ownParams: { limit: '30', lists: '11,12' },
    path: '/api/boards/3/cards',
  },
  {
    call: (api, filters) => api.listCards(11, 60, 30, filters).subscribe(),
    name: 'listCards',
    ownParams: { limit: '30', offset: '60' },
    path: '/api/lists/11/cards',
  },
];

const OTHER_FILTERS: CardFilters = {
  ...EMPTY_FILTERS,
  cf: { 7: ['a1b2c3d4', 'e5f6a7b8'], 9: ['true'] },
  done: true,
  due: ['overdue', 'day'],
  labels: [3, 4],
  members: [5],
  mine: true,
  noLabel: true,
  noMember: true,
};

const OTHER_PARAMS: Record<string, string> = {
  'cf[7]': 'a1b2c3d4,e5f6a7b8',
  'cf[9]': 'true',
  due: 'overdue,day',
  labels: '3,4',
  members: '5',
  mine: '1',
  noLabel: '1',
  noMember: '1',
  status: 'done',
};

describe.each(ENDPOINTS)('ApiService.$name — paramètre q', ({ call, ownParams, path }) => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  function send(filters: CardFilters): TestRequest {
    call(TestBed.inject(ApiService), filters);
    const request = http.expectOne((r) => r.url === path);
    expect(request.request.method).toBe('GET');
    request.flush({});
    return request;
  }

  /** Paramètres tels qu'ils partent sur la ligne de requête, décodés comme par un serveur. */
  function onTheWire(request: TestRequest): URLSearchParams {
    return new URL(request.request.urlWithParams, 'http://localhost').searchParams;
  }

  function sentParams(request: TestRequest): Record<string, null | string> {
    const params = request.request.params;
    return Object.fromEntries(params.keys().map((key) => [key, params.get(key)]));
  }

  it('SC-CARD-023 — mot-clé de 8000 caractères : seuls les 100 premiers partent', () => {
    const request = send({ ...EMPTY_FILTERS, q: 'a'.repeat(8000) });

    expect(request.request.params.get('q')).toBe('a'.repeat(100));
    expect(onTheWire(request).get('q')).toBe('a'.repeat(100));
    expect(request.request.urlWithParams.length).toBeLessThan(200);
  });

  it('SC-CARD-023 — mot-clé de 1000 emojis : 100 emojis entiers partent, requête sous la limite de Tomcat', () => {
    const request = send({ ...EMPTY_FILTERS, q: '😀'.repeat(1000) });

    expect(request.request.params.get('q')).toBe('😀'.repeat(100));
    expect(onTheWire(request).get('q')).toBe('😀'.repeat(100));
    expect(request.request.urlWithParams).toContain(`q=${encodeURIComponent('😀'.repeat(100))}`);
    // 100 emojis × 12 octets encodés, plus le chemin et les autres paramètres.
    expect(request.request.urlWithParams.length).toBeLessThan(1300);
  });

  it('SC-CARD-023 — 100e caractère espace : le caractère suivant part aussi', () => {
    const request = send({ ...EMPTY_FILTERS, q: 'a'.repeat(99) + ' b' + 'c'.repeat(8000) });

    expect(request.request.params.get('q')).toBe('a'.repeat(99) + ' b');
    expect(onTheWire(request).get('q')).toBe('a'.repeat(99) + ' b');
  });

  it('SC-CARD-023 — course de 8000 espaces sur la frontière : 101 points de code partent, requête bornée', () => {
    const request = send({ ...EMPTY_FILTERS, q: 'a'.repeat(99) + ' '.repeat(8000) + 'b' });

    expect(request.request.params.get('q')).toBe('a'.repeat(99) + ' b');
    expect(onTheWire(request).get('q')).toBe('a'.repeat(99) + ' b');
    expect(request.request.urlWithParams.length).toBeLessThan(200);
  });

  it('SC-CARD-023 — course mixte de milliers de blancs avant un emoji : l’emoji entier suit les 100 premiers', () => {
    const q = 'a'.repeat(99) + '\t\x00 '.repeat(2000) + '😀' + 'c'.repeat(50);

    const request = send({ ...EMPTY_FILTERS, q });

    expect(request.request.params.get('q')).toBe('a'.repeat(99) + '\t😀');
    expect(onTheWire(request).get('q')).toBe('a'.repeat(99) + '\t😀');
    expect(request.request.urlWithParams.length).toBeLessThan(200);
  });

  it('SC-CARD-023 — mot-clé court : envoyé inchangé, hormis les blancs autour', () => {
    const request = send({ ...EMPTY_FILTERS, q: '  Paiement #12 é & + 😀  ' });

    expect(request.request.params.get('q')).toBe('Paiement #12 é & + 😀');
    expect(onTheWire(request).get('q')).toBe('Paiement #12 é & + 😀');
  });

  it('SC-CARD-023 — blancs seuls : aucun paramètre q', () => {
    const request = send({ ...EMPTY_FILTERS, q: ' \t\n  ' });

    expect(request.request.params.has('q')).toBe(false);
    expect(onTheWire(request).has('q')).toBe(false);
  });

  it('SC-CARD-023 — NUL seul : aucun paramètre q (absent équivaut à vide pour le serveur)', () => {
    const request = send({ ...EMPTY_FILTERS, q: ' \x00 ' });

    expect(request.request.params.has('q')).toBe(false);
    expect(onTheWire(request).has('q')).toBe(false);
  });

  it('SC-CARD-024 SC-CARD-025 — les autres paramètres restent inchangés avec un mot-clé trop long', () => {
    const request = send({ ...OTHER_FILTERS, q: 'a'.repeat(8000) });

    const expected = { ...OTHER_PARAMS, ...ownParams, q: 'a'.repeat(100) };
    expect(sentParams(request)).toEqual(expected);
    expect(Object.fromEntries(onTheWire(request))).toEqual(expected);
    expect(request.request.urlWithParams).toContain('cf%5B7%5D=');
  });

  it('SC-CARD-024 SC-CARD-025 — sans mot-clé : mêmes autres paramètres, pas de q', () => {
    const request = send(OTHER_FILTERS);

    expect(sentParams(request)).toEqual({ ...OTHER_PARAMS, ...ownParams });
  });
});

describe('ApiService.archivedCards — mot-clé des archives', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  /**
   * Mot-clé tel que le serveur des archives le reçoit (il trime sans couper : BoardController::archived,
   * ArchiveSearch côté board-service). Paramètre absent ou vide : pas de mot-clé.
   */
  function received(q: string, offset = 0): { offset: null | string; q: string } {
    TestBed.inject(ApiService).archivedCards(7, q, offset).subscribe();
    const request = http.expectOne((r) => r.url === '/api/boards/7/archived');
    expect(request.request.method).toBe('GET');
    request.flush({ hasMore: false, items: [], total: 0 });
    const wire = new URL(request.request.urlWithParams, 'http://localhost').searchParams;
    expect(wire.get('q') ?? '', 'q tel qu’il part sur la ligne').toBe(
      request.request.params.get('q') ?? '',
    );
    return {
      offset: request.request.params.get('offset'),
      q: request.request.params.get('q') ?? '',
    };
  }

  it('SC-ARCHIVE-006 SC-CARD-023 — mot-clé de 8000 caractères : seuls les 100 premiers partent', () => {
    expect(received('a'.repeat(8000)).q).toBe('a'.repeat(100));
  });

  it('SC-ARCHIVE-006 SC-CARD-023 — 1000 emojis : 100 emojis entiers partent', () => {
    const { q } = received('😀'.repeat(1000));

    expect(q).toBe('😀'.repeat(100));
    expect(/\p{Surrogate}/u.test(q)).toBe(false);
  });

  it('SC-ARCHIVE-006 SC-CARD-023 — 100e caractère blanc suivi d’autres : 99 caractères, sans le 101e', () => {
    expect(received('a'.repeat(99) + ' b' + 'c'.repeat(8000)).q).toBe('a'.repeat(99));
    expect(received('a'.repeat(99) + ' '.repeat(8000) + 'b').q).toBe('a'.repeat(99));
  });

  it('SC-ARCHIVE-006 — mot-clé court : envoyé inchangé, hormis les blancs autour', () => {
    expect(received('  Paiement #12 é & + 😀  ').q).toBe('Paiement #12 é & + 😀');
  });

  it('SC-ARCHIVE-006 — blancs seuls ou NUL seul : pas de mot-clé', () => {
    expect(received(' \t\n  ').q).toBe('');
    expect(received(' \x00 ').q).toBe('');
  });

  it('SC-ARCHIVE-006 — offset transmis inchangé, avec un mot-clé trop long', () => {
    expect(received('a'.repeat(8000), 40)).toEqual({ offset: '40', q: 'a'.repeat(100) });
    expect(received('', 0).offset).toBe('0');
  });
});
