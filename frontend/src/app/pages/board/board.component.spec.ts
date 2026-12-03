import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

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
