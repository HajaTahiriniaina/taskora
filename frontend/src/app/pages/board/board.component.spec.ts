import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { EMPTY_FILTERS } from '@taskora/core/models';

import { ToastService } from '../../core/toast.service';
import { BoardComponent } from './board.component';

// Échec de l'archivage d'une liste (docs/specs/archives-trash.md, SC-ARCHIVE-005) : la liste et
// ses cartes reviennent sur le tableau sans attendre le rafraîchissement périodique (30 s).
// Réponses conformes à docs/contracts/openapi/board-service.yaml (Board, CardPage, Error).

const LISTS = [
  { archivedAt: null, cardCount: 1, color: null, id: 11, position: 0, title: 'Visée' },
  { archivedAt: null, cardCount: 1, color: null, id: 12, position: 1, title: 'Voisine' },
];

const SHELL = {
  background: 'ocean',
  cardCount: 2,
  createdAt: '2026-12-01T10:00:00+01:00',
  customFields: [],
  description: null,
  favorite: false,
  id: 1,
  invitations: [],
  labels: [],
  listCount: 2,
  lists: LISTS,
  members: [],
  role: 'owner',
  showCardNumbers: true,
  title: 'Tableau',
  trelloFiles: 0,
};

const TITLES: Record<number, string> = { 11: 'Carte visée', 12: 'Carte voisine' };

function page(listId: number) {
  const card = {
    archivedAt: null,
    assignees: [],
    attachmentCount: 0,
    checklistDone: 0,
    checklistTotal: 0,
    commentCount: 0,
    completed: false,
    cover: null,
    coverAttachmentId: null,
    coverImage: null,
    createdAt: '2026-12-01T10:00:00+01:00',
    customValues: {},
    description: null,
    dueDate: null,
    id: listId * 10,
    labelIds: [],
    listId,
    number: listId,
    position: 0,
    priority: 'none',
    title: TITLES[listId],
  };
  return { hasMore: false, items: [card], offset: 0, total: 1 };
}

function requestedLists(request: TestRequest): number[] {
  return (request.request.params.get('lists') ?? '').split(',').map(Number);
}

function answerCards(request: TestRequest) {
  request.flush(Object.fromEntries(requestedLists(request).map((id) => [id, page(id)])));
}

async function setup() {
  // Absents de jsdom. Aucune intersection signalée : le premier chargement vient de la fenêtre
  // de colonnes calculée par le tableau.
  for (const name of ['IntersectionObserver', 'ResizeObserver']) {
    vi.stubGlobal(
      name,
      class {
        disconnect() {}
        observe() {}
        unobserve() {}
      },
    );
  }
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    imports: [BoardComponent],
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  const fixture = TestBed.createComponent(BoardComponent);
  fixture.componentRef.setInput('id', '1');
  await fixture.whenStable();
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;
  http.expectOne({ method: 'GET', url: '/api/boards/1' }).flush(SHELL);
  await fixture.whenStable();

  /** Prochaine requête d'une page de cartes (mise en file par le tableau, donc différée). */
  const nextCards = () =>
    vi.waitFor(() => http.expectOne((r) => r.method === 'GET' && r.url === '/api/boards/1/cards'));
  const columns = () =>
    Array.from(root.querySelectorAll('section.list h2')).map((h) => h.textContent?.trim());
  const cards = () =>
    Array.from(root.querySelectorAll('tk-card-item h3')).map((h) => h.textContent?.trim());
  const archive = async (title: string) => {
    const column = Array.from(root.querySelectorAll('section.list')).find(
      (s) => s.querySelector('h2')?.textContent?.trim() === title,
    )!;
    column.querySelector<HTMLButtonElement>('button[aria-label="Actions de la liste"]')!.click();
    await fixture.whenStable();
    Array.from(root.querySelectorAll('button'))
      .find((b) => b.textContent?.trim() === 'Archiver la liste')!
      .click();
    await fixture.whenStable();
    return http.expectOne({ method: 'POST', url: '/api/lists/11/archive' });
  };
  const fail = async (request: TestRequest) => {
    request.flush(
      { error: 'Erreur interne du serveur.' },
      { status: 500, statusText: 'Internal Server Error' },
    );
    await fixture.whenStable();
  };
  /** Rafraîchissement après l'échec : coquille inchangée côté serveur. */
  const answerShell = async () => {
    http.expectOne({ method: 'GET', url: '/api/boards/1' }).flush(SHELL);
    await fixture.whenStable();
  };
  return { answerShell, archive, cards, columns, fail, fixture, http, nextCards, toast };
}

describe('BoardComponent — échec de l’archivage d’une liste', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('SC-ARCHIVE-005 — limite : archivage en échec (500) : liste réaffichée, ses cartes redemandées et réaffichées', async () => {
    const ctx = await setup();
    answerCards(await ctx.nextCards());
    await ctx.fixture.whenStable();
    expect(ctx.cards()).toEqual(['#11 Carte visée', '#12 Carte voisine']);

    const archiving = await ctx.archive('Visée');
    expect(ctx.columns(), 'retrait immédiat').toEqual(['Voisine']);
    await ctx.fail(archiving);

    // La liste retirée n'est plus rechargée par le rafraîchissement : seule la voisine l'est.
    const others = ctx.http.expectOne((r) => r.url === '/api/boards/1/cards');
    expect(requestedLists(others)).toEqual([12]);
    answerCards(others);
    await ctx.answerShell();
    expect(ctx.columns()).toEqual(['Visée', 'Voisine']);

    const again = await ctx.nextCards();
    expect(requestedLists(again), 'cartes de la liste revenue redemandées').toEqual([11]);
    answerCards(again);
    await ctx.fixture.whenStable();
    expect(ctx.cards()).toEqual(['#11 Carte visée', '#12 Carte voisine']);
    expect(ctx.toast.success).not.toHaveBeenCalled();
    ctx.http.verify();
  });

  it('SC-ARCHIVE-005 — limite : page de cartes reçue entre l’archivage et son échec : cartes tout de même redemandées', async () => {
    const ctx = await setup();
    const first = await ctx.nextCards();
    expect(requestedLists(first)).toEqual([11, 12]);

    const archiving = await ctx.archive('Visée');
    // La page demandée avant l'archivage arrive après le retrait de la liste.
    answerCards(first);
    await ctx.fixture.whenStable();
    await ctx.fail(archiving);

    const others = ctx.http.expectOne((r) => r.url === '/api/boards/1/cards');
    expect(requestedLists(others)).toEqual([12]);
    answerCards(others);
    await ctx.answerShell();
    expect(ctx.columns()).toEqual(['Visée', 'Voisine']);

    const again = await ctx.nextCards();
    expect(requestedLists(again), 'cartes de la liste revenue redemandées').toEqual([11]);
    answerCards(again);
    await ctx.fixture.whenStable();
    expect(ctx.cards()).toEqual(['#11 Carte visée', '#12 Carte voisine']);
    ctx.http.verify();
  });
});

// « Effacer » de la page (.filter-summary) avec le panneau Filtre ouvert (docs/specs/cards.md,
// SC-CARD-023) : une frappe encore en attente (300 ms) ne doit pas être réappliquée, et le panneau
// ne doit plus afficher l'ancien mot-clé. Les tests portent sur ce que voit l'utilisateur, que la
// page ferme le panneau ou le laisse ouvert et vidé.

const DEBOUNCE_MS = 300;

async function filterSetup() {
  const ctx = await setup();
  answerCards(await ctx.nextCards());
  await ctx.fixture.whenStable();
  vi.useFakeTimers();
  const root = ctx.fixture.nativeElement as HTMLElement;
  const page = ctx.fixture.componentInstance;

  const advance = async (ms = 0) => {
    await vi.advanceTimersByTimeAsync(ms);
    ctx.fixture.detectChanges();
  };
  const field = () => root.querySelector<HTMLInputElement>('tk-filter-panel #board-search');
  const filterButton = () =>
    Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find((b) =>
      b.textContent?.includes('Filtrer'),
    )!;
  const openPanel = async () => {
    if (!field()) filterButton().click();
    await advance();
    expect(field(), 'panneau Filtre ouvert').not.toBeNull();
  };
  const type = async (value: string) => {
    const input = field()!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await advance();
  };
  /** Clic sur « Effacer » du bandeau de la page (hors du panneau). */
  const clearFromPage = async () => {
    const button = root.querySelector<HTMLButtonElement>('.filter-summary button');
    expect(button?.textContent?.trim()).toBe('Effacer');
    button!.click();
    await advance();
  };
  /** Mot-clé affiché par le panneau, rouvert au besoin comme le ferait l'utilisateur. */
  const shownKeyword = async () => {
    await openPanel();
    return field()!.value;
  };
  const toggleMine = async () => {
    const label = Array.from(root.querySelectorAll('tk-filter-panel label')).find((l) =>
      l.textContent?.includes('Cartes qui me sont attribuées'),
    )!;
    label.querySelector<HTMLInputElement>('input[type="checkbox"]')!.click();
    await advance();
  };
  /** Mots-clés (q) des pages de cartes demandées depuis le dernier appel ; elles sont répondues. */
  const sentKeywords = () =>
    ctx.http
      .match((r) => r.method === 'GET' && r.url === '/api/boards/1/cards')
      .map((request) => {
        const q = request.request.params.get('q') ?? '';
        answerCards(request);
        return q;
      });
  /** Applique « abc » (frappe puis 300 ms) et sert le rechargement des cartes. */
  const applyAbc = async () => {
    await openPanel();
    await type('abc');
    await advance(DEBOUNCE_MS + 100);
    expect(page.filters().q).toBe('abc');
    expect(sentKeywords()).toContain('abc');
    await advance(DEBOUNCE_MS);
  };
  return {
    ...ctx,
    advance,
    applyAbc,
    clearFromPage,
    field,
    openPanel,
    page,
    root,
    sentKeywords,
    shownKeyword,
    toggleMine,
    type,
  };
}

describe('BoardComponent — « Effacer » de la page et panneau Filtre', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('SC-CARD-023 — frappe en attente puis « Effacer » de la page avant 300 ms : rien n’est réappliqué, champ vide', async () => {
    const s = await filterSetup();
    await s.applyAbc();

    await s.type('abcd');
    await s.advance(DEBOUNCE_MS - 200);
    await s.clearFromPage();
    await s.advance(DEBOUNCE_MS * 3);

    expect(s.page.filters()).toEqual(EMPTY_FILTERS);
    const after = s.sentKeywords();
    expect(after.length, 'cartes rechargées sans filtre').toBeGreaterThan(0);
    expect(
      after.every((q) => q === ''),
      JSON.stringify(after),
    ).toBe(true);
    if (s.field()) expect(s.field()!.value, 'panneau resté ouvert').toBe('');
    expect(await s.shownKeyword()).toBe('');
    await s.advance(DEBOUNCE_MS * 3);
    expect(s.page.filters()).toEqual(EMPTY_FILTERS);
    expect(s.sentKeywords()).toEqual([]);
    s.http.verify();
  });

  it('SC-CARD-023 — filtre « Mes cartes » actif, frappe en attente puis « Effacer » de la page : aucun mot-clé appliqué', async () => {
    const s = await filterSetup();
    await s.openPanel();
    await s.toggleMine();
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, mine: true });
    await s.advance(DEBOUNCE_MS);
    s.sentKeywords();

    await s.type('abcd');
    await s.advance(DEBOUNCE_MS - 200);
    await s.clearFromPage();
    await s.advance(DEBOUNCE_MS * 3);

    expect(s.page.filters()).toEqual(EMPTY_FILTERS);
    expect(s.sentKeywords().every((q) => q === '')).toBe(true);
    expect(await s.shownKeyword()).toBe('');
    s.http.verify();
  });

  it('SC-CARD-023 — mot-clé appliqué puis « Effacer » de la page : champ vide, un filtre du panneau ne ressuscite pas « abc »', async () => {
    const s = await filterSetup();
    await s.applyAbc();

    await s.clearFromPage();
    if (s.field()) expect(s.field()!.value, 'panneau resté ouvert').toBe('');
    expect(await s.shownKeyword()).toBe('');

    await s.toggleMine();
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, mine: true });
    await s.advance(DEBOUNCE_MS * 3);
    const after = s.sentKeywords();
    expect(after.length).toBeGreaterThan(0);
    expect(
      after.every((q) => q === ''),
      JSON.stringify(after),
    ).toBe(true);
    expect(s.page.filters().q).toBe('');
    s.http.verify();
  });

  it('SC-CARD-023 — après « Effacer » de la page, nouvelle frappe « xyz » : seul « xyz » est appliqué, 300 ms plus tard', async () => {
    const s = await filterSetup();
    await s.applyAbc();
    await s.type('abcd');
    await s.advance(DEBOUNCE_MS - 200);
    await s.clearFromPage();
    // Rechargement sans filtre (file d'attente de 90 ms), avant l'échéance de la frappe « abcd ».
    await s.advance(100);
    expect(s.sentKeywords()).toEqual(['']);

    await s.openPanel();
    await s.type('xyz');
    await s.advance(DEBOUNCE_MS - 1);
    expect(s.page.filters()).toEqual(EMPTY_FILTERS);

    await s.advance(1);
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, q: 'xyz' });
    await s.advance(DEBOUNCE_MS * 3);
    const after = s.sentKeywords();
    expect(after.length).toBeGreaterThan(0);
    expect(
      after.every((q) => q === 'xyz'),
      JSON.stringify(after),
    ).toBe(true);
    expect(s.field()!.value).toBe('xyz');
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, q: 'xyz' });
    s.http.verify();
  });

  it('SC-CARD-023 — régression : panneau fermé, « Effacer » de la page vide les filtres', async () => {
    const s = await filterSetup();
    await s.applyAbc();
    s.field()!
      .closest('tk-filter-panel')!
      .querySelector<HTMLButtonElement>('button[aria-label="Fermer"]')!
      .click();
    await s.advance();
    expect(s.field()).toBeNull();

    await s.clearFromPage();
    await s.advance(DEBOUNCE_MS * 3);

    expect(s.page.filters()).toEqual(EMPTY_FILTERS);
    expect(s.sentKeywords()).toEqual(expect.arrayContaining(['']));
    expect(s.root.querySelector('.filter-summary')).toBeNull();
    expect(await s.shownKeyword()).toBe('');
    s.http.verify();
  });

  it('SC-CARD-023 — frappe « abc » puis « Mes cartes » 100 ms plus tard : la frappe survit à l’écho, cartes demandées avec q=abc et mine=1', async () => {
    const s = await filterSetup();
    await s.openPanel();
    await s.type('abc');
    await s.advance(DEBOUNCE_MS - 200);

    await s.toggleMine();
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, mine: true });
    expect(s.field()!.value, 'frappe conservée après l’écho').toBe('abc');

    await s.advance(200);
    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, mine: true, q: 'abc' });

    await s.advance(DEBOUNCE_MS * 3);
    const requests = s.http.match((r) => r.method === 'GET' && r.url === '/api/boards/1/cards');
    expect(requests.length, 'cartes rechargées').toBeGreaterThan(0);
    const last = requests.at(-1)!.request.params;
    expect(last.get('q')).toBe('abc');
    expect(last.get('mine')).toBe('1');
    requests.forEach(answerCards);
    await s.advance(DEBOUNCE_MS * 3);

    expect(s.page.filters()).toEqual({ ...EMPTY_FILTERS, mine: true, q: 'abc' });
    expect(s.field()!.value).toBe('abc');
    expect(s.sentKeywords()).toEqual([]);
    s.http.verify();
  });
});
