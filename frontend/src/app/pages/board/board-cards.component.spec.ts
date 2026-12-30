import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { ToastService } from '../../core/toast.service';
import { BoardComponent } from './board.component';

// Aperçus et colonnes du tableau (docs/specs/cards.md SC-CARD-020, 029 ; docs/specs/lists.md
// SC-LIST-004). Réponses conformes à docs/contracts/openapi/board-service.yaml (Board, CardPage).

function card(listId: number, over: Record<string, unknown> = {}) {
  return {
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
    number: 42,
    position: 0,
    priority: 'none',
    title: 'Carte',
    ...over,
  };
}

function shell(lists: number, over: Record<string, unknown> = {}) {
  return {
    background: 'ocean',
    cardCount: lists,
    createdAt: '2026-12-01T10:00:00+01:00',
    customFields: [],
    description: null,
    favorite: false,
    id: 1,
    invitations: [],
    labels: [],
    listCount: lists,
    lists: Array.from({ length: lists }, (_, i) => ({
      archivedAt: null,
      cardCount: 1,
      color: null,
      id: i + 1,
      position: i,
      title: `Colonne ${i + 1}`,
    })),
    members: [],
    role: 'owner',
    showCardNumbers: true,
    title: 'Tableau',
    trelloFiles: 0,
    ...over,
  };
}

async function setup(board: ReturnType<typeof shell>, cardsOf = (id: number) => [card(id)]) {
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
  http.expectOne({ method: 'GET', url: '/api/boards/1' }).flush(board);
  await fixture.whenStable();

  /** Répond à la page de cartes mise en file par le tableau (donc différée). */
  const answerCards = async () => {
    const request = await vi.waitFor(() =>
      http.expectOne((r) => r.method === 'GET' && r.url === '/api/boards/1/cards'),
    );
    const ids = (request.request.params.get('lists') ?? '').split(',').map(Number);
    request.flush(
      Object.fromEntries(
        ids.map((id) => {
          const items = cardsOf(id);
          return [id, { hasMore: false, items, offset: 0, total: items.length }];
        }),
      ),
    );
    await fixture.whenStable();
  };
  const button = (text: string) =>
    Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === text)!;
  /** Colonnes présentes dans le DOM, avec leur position réelle (espace de gauche compris). */
  const columns = () => {
    const before = parseFloat(root.querySelector<HTMLElement>('.spacer')!.style.width || '0') / 306;
    return Array.from(root.querySelectorAll('section.list h2')).map((h, i) => ({
      position: before + i + 1,
      title: h.textContent!.trim(),
    }));
  };
  return { answerCards, button, columns, fixture, http, root, toast };
}

describe('BoardComponent — déplacer une colonne loin (300 colonnes)', () => {
  const scrolls: number[] = [];

  beforeEach(() => {
    scrolls.length = 0;
    // jsdom ne met rien en page : largeur visible et défilement du canevas sont simulés.
    vi.spyOn(Element.prototype, 'clientWidth', 'get').mockReturnValue(1224);
    Element.prototype.scrollTo = function (this: Element, options?: number | ScrollToOptions) {
      const left = (options as ScrollToOptions).left!;
      scrolls.push(left);
      Object.defineProperty(this, 'scrollLeft', {
        configurable: true,
        value: left,
        writable: true,
      });
      this.dispatchEvent(new Event('scroll'));
    } as Element['scrollTo'];
  });
  afterEach(() => {
    delete (Element.prototype as Partial<Element>).scrollTo;
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('SC-LIST-004 — « Déplacer en position… » 150 sur la colonne 3 : nouvel ordre complet envoyé, colonne en 150e position, la vue y saute', async () => {
    const ctx = await setup(shell(300));
    await ctx.answerCards();
    expect(ctx.columns()[2]).toEqual({ position: 3, title: 'Colonne 3' });

    ctx.root
      .querySelectorAll<HTMLButtonElement>('button[aria-label="Actions de la liste"]')[2]
      .click();
    await ctx.fixture.whenStable();
    ctx.button('Déplacer en position…').click();
    await ctx.fixture.whenStable();
    const input = ctx.root.querySelector<HTMLInputElement>('.move-row input')!;
    input.value = '150';
    ctx.button('OK').click();

    const reorder = ctx.http.expectOne({ method: 'POST', url: '/api/boards/1/lists/reorder' });
    const expected = Array.from({ length: 300 }, (_, i) => i + 1).filter((id) => id !== 3);
    expected.splice(149, 0, 3);
    expect(reorder.request.body).toEqual({ ids: expected });
    reorder.flush(null);

    expect(scrolls, 'saut à la 150e colonne (306 px par colonne)').toEqual([149 * 306]);
    await vi.waitFor(() =>
      expect(ctx.columns()).toContainEqual({ position: 150, title: 'Colonne 3' }),
    );
    expect(ctx.toast.success).toHaveBeenCalledWith('Colonne déplacée en position 150');
  });
});

describe('BoardComponent — aperçus des cartes', () => {
  afterEach(() => vi.unstubAllGlobals());

  const previews = (root: HTMLElement) =>
    Array.from(root.querySelectorAll('tk-card-item h3')).map((h) =>
      h.textContent!.replace(/\s+/g, ' ').trim(),
    );

  it('SC-CARD-029 — showCardNumbers:false : les aperçus n’affichent plus « #n »', async () => {
    const ctx = await setup(shell(2, { showCardNumbers: false }));
    await ctx.answerCards();

    expect(previews(ctx.root)).toEqual(['Carte', 'Carte']);
    expect(ctx.root.querySelector('tk-card-item .num')).toBeNull();
  });

  it('SC-CARD-029 — témoin : showCardNumbers:true : les aperçus affichent « #n »', async () => {
    const ctx = await setup(shell(2));
    await ctx.answerCards();

    expect(previews(ctx.root)).toEqual(['#42 Carte', '#42 Carte']);
  });

  it('SC-CARD-020 — aperçu : la valeur de chaque type de champ showOnCard est affichée, les autres champs jamais', async () => {
    const field = (id: number, name: string, type: string, showOnCard = true) => ({
      id,
      name,
      options: type === 'select' ? [{ color: '#16a34a', id: 'o1', label: 'Validé' }] : [],
      position: id,
      showOnCard,
      type,
    });
    const customFields = [
      field(1, 'Budget', 'number'),
      field(2, 'Livraison', 'date'),
      field(3, 'Urgent', 'checkbox'),
      field(4, 'État', 'select'),
      field(5, 'Site', 'url'),
      field(6, 'Note', 'text'),
      field(7, 'Interne', 'text', false),
    ];
    const customValues = {
      1: 12.5,
      2: '2026-12-01',
      3: true,
      4: 'o1',
      5: 'https://www.exemple.fr/page',
      6: 'Texte libre',
      7: 'Jamais sur l’aperçu',
    };
    const ctx = await setup(shell(1, { customFields }), (id) => [card(id, { customValues })]);
    await ctx.answerCards();

    const chips = Array.from(ctx.root.querySelectorAll('tk-card-item .cf-chip')).map((c) =>
      c.textContent!.replace(/\s+/g, ' ').trim(),
    );
    expect(chips).toEqual([
      'Budget 12,5',
      'Livraison 1 déc.',
      'Urgent ✓ Urgent',
      'État Validé',
      'Site exemple.fr',
      'Note Texte libre',
    ]);
    expect(ctx.root.querySelector('tk-card-item')!.textContent).not.toContain('Jamais');
  });
});
