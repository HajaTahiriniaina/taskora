import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { Board, CardDetail } from '@taskora/core/models';

import { AttachmentUploadsService } from '../../core/attachment-uploads.service';
import { ToastService } from '../../core/toast.service';
import { BoardComponent } from './board.component';
import { CardItemComponent } from './card-item.component';

// Aperçus et colonnes du tableau (docs/specs/cards.md SC-CARD-020, 029 ; docs/specs/lists.md
// SC-LIST-004, et SC-CARD-027 : re-rendu des aperçus). Réponses conformes à docs/contracts/openapi/board-service.yaml (Board, CardPage).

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

describe('BoardComponent — re-rendu des aperçus', () => {
  afterEach(() => vi.unstubAllGlobals());

  const LABELS = [
    { color: '#dc2626', id: 1, name: 'Urgent' },
    { color: '#16a34a', id: 2, name: 'Devis' },
  ];
  const field = (id: number, name: string, showOnCard: boolean) => ({
    id,
    name,
    options: [],
    position: id,
    showOnCard,
    type: 'text',
  });
  const FIELDS = [field(1, 'Site', true), field(2, 'Interne', false)];
  /** Carte modifiée par les tests (deuxième de la première colonne). */
  const TARGET = 101;

  /** Trois colonnes de 30 cartes (ids 100…, 200…, 300…), étiquette 1 ou 2, deux champs remplis. */
  function cardsOf(listId: number) {
    return Array.from({ length: 30 }, (_, i) =>
      card(listId, {
        customValues: { 1: 'Lyon', 2: 'secret' },
        id: listId * 100 + i,
        labelIds: [(i % 2) + 1],
        number: listId * 100 + i,
        position: i,
        title: `Carte ${listId * 100 + i}`,
      }),
    );
  }

  async function board90() {
    const ctx = await setup(shell(3, { customFields: FIELDS, labels: LABELS }), cardsOf);
    await ctx.answerCards();
    const items = () =>
      ctx.fixture.debugElement.queryAll(By.directive(CardItemComponent)).map((d) => ({
        element: d.nativeElement as HTMLElement,
        instance: d.componentInstance as CardItemComponent,
      }));
    expect(items()).toHaveLength(90);
    return { ...ctx, items };
  }

  /**
   * Compte, carte par carte, les appels que le gabarit de l'aperçu fait à `labels`, `fieldChips` et
   * `hasMeta` : aucun appel = aperçu non re-rendu.
   */
  function watchRenders(items: ReturnType<Awaited<ReturnType<typeof board90>>['items']>) {
    const rendered = new Set<number>();
    for (const { instance } of items) {
      const id = instance.card().id;
      const target = instance as unknown as Record<string, () => unknown>;
      for (const name of ['labels', 'fieldChips', 'hasMeta']) {
        const original = target[name];
        target[name] = () => {
          rendered.add(id);
          return original();
        };
      }
    }
    return () => [...rendered].sort((a, b) => a - b);
  }

  const preview = (ctx: Awaited<ReturnType<typeof board90>>, id: number) =>
    ctx.items().find((i) => i.instance.card().id === id)!.element;

  it('SC-CARD-027 — 90 cartes, une carte cochée terminée : un seul aperçu re-rendu', async () => {
    const ctx = await board90();
    const rendered = watchRenders(ctx.items());

    preview(ctx, TARGET).querySelector<HTMLButtonElement>('button.check')!.click();
    await ctx.fixture.whenStable();

    ctx.http.expectOne({ method: 'PATCH', url: `/api/cards/${TARGET}` }).flush({});
    expect(preview(ctx, TARGET).classList).toContain('done');
    expect(rendered()).toEqual([TARGET]);
  });

  it('SC-CARD-027 — 90 cartes, titre modifié depuis la fiche : un seul aperçu re-rendu', async () => {
    const ctx = await board90();
    const rendered = watchRenders(ctx.items());
    const summary = ctx
      .items()
      .find((i) => i.instance.card().id === TARGET)!
      .instance.card();

    ctx.fixture.componentInstance.onCardChanged({
      ...summary,
      attachments: [],
      checklist: [],
      comments: [],
      createdBy: null,
      listTitle: 'Colonne 1',
      title: 'Nouveau titre',
    } as unknown as CardDetail);
    await ctx.fixture.whenStable();

    expect(preview(ctx, TARGET).querySelector('h3')!.textContent).toContain('Nouveau titre');
    expect(rendered()).toEqual([TARGET]);
  });

  it('SC-CARD-027 — 90 cartes, pièce jointe ajoutée à une carte : un seul aperçu re-rendu', async () => {
    const ctx = await board90();
    const rendered = watchRenders(ctx.items());

    TestBed.inject(AttachmentUploadsService).added.next({
      attachment: { name: 'plan.pdf' },
      cardId: TARGET,
    } as Parameters<AttachmentUploadsService['added']['next']>[0]);
    await ctx.fixture.whenStable();

    expect(
      preview(ctx, TARGET).querySelector('[title="Pièces jointes"]')!.textContent!.trim(),
    ).toBe('1');
    expect(rendered()).toEqual([TARGET]);
  });

  /** Changement des définitions du tableau, tel qu'émis par les paramètres (`boardChange`). */
  async function changeBoard(ctx: Awaited<ReturnType<typeof board90>>, patch: Partial<Board>) {
    const component = ctx.fixture.componentInstance;
    component.onBoardChanged({ ...component.board()!, ...patch });
    await ctx.fixture.whenStable();
  }

  const texts = (element: HTMLElement, selector: string) =>
    Array.from(element.querySelectorAll(selector), (e) =>
      e.textContent!.replace(/\s+/g, ' ').trim(),
    );

  it('SC-CARD-027 — contre-test : étiquette renommée puis recolorée, ses cartes sont mises à jour', async () => {
    const ctx = await board90();
    const withLabel = () => ctx.items().filter((i) => i.instance.card().labelIds.includes(1));
    expect(withLabel()).toHaveLength(45);

    await changeBoard(ctx, { labels: [{ ...LABELS[0], name: 'Bloquant' }, LABELS[1]] });
    for (const { element } of withLabel()) expect(texts(element, '.label')).toEqual(['Bloquant']);

    await changeBoard(ctx, {
      labels: [{ color: '#2563eb', id: 1, name: 'Bloquant' }, LABELS[1]],
    });
    for (const { element } of withLabel())
      expect(element.querySelector<HTMLElement>('.label')!.style.getPropertyValue('--c')).toBe(
        '#2563eb',
      );
    expect(texts(preview(ctx, TARGET), '.label')).toEqual(['Devis']);
  });

  it('SC-CARD-027 — contre-test : champ renommé, masqué puis affiché (showOnCard), les aperçus suivent', async () => {
    const ctx = await board90();
    const chips = () => ctx.items().map((i) => texts(i.element, '.cf-chip'));
    const all = (expected: string[]) => Array.from({ length: 90 }, () => expected);
    expect(chips()).toEqual(all(['Site Lyon']));

    await changeBoard(ctx, {
      customFields: [field(1, 'Chantier', true), FIELDS[1]] as Board['customFields'],
    });
    expect(chips()).toEqual(all(['Chantier Lyon']));

    await changeBoard(ctx, {
      customFields: [field(1, 'Chantier', false), FIELDS[1]] as Board['customFields'],
    });
    expect(chips()).toEqual(all([]));

    await changeBoard(ctx, {
      customFields: [
        field(1, 'Chantier', false),
        field(2, 'Interne', true),
      ] as Board['customFields'],
    });
    expect(chips()).toEqual(all(['Interne secret']));
  });
});

describe('BoardComponent — étiquette créée depuis la fiche', () => {
  afterEach(() => vi.unstubAllGlobals());

  const URGENT = { color: '#dc2626', id: 1, name: 'Urgent' };
  const CREATED = { color: '#16a34a', id: 9, name: 'Chantier' };

  it('SC-CARD-027 — étiquette créée dans la fiche : proposée dans la fiche et affichée sur l’aperçu, sans modifier sur place les étiquettes du tableau', async () => {
    const preview = card(1, { labelIds: [URGENT.id] });
    const detail = {
      ...preview,
      attachments: [],
      checklist: [],
      comments: [],
      createdBy: null,
      listArchived: false,
      listTitle: 'Colonne 1',
    };
    const ctx = await setup(shell(1, { labels: [URGENT] }), () => [preview]);
    await ctx.answerCards();
    const component = ctx.fixture.componentInstance;
    const before = component.board()!.labels;
    const texts = (selector: string) =>
      Array.from(ctx.root.querySelectorAll(selector), (e) =>
        e.textContent!.replace(/\s+/g, ' ').trim(),
      );

    ctx.root.querySelector<HTMLElement>('tk-card-item')!.click();
    // La fiche est chargée à la demande (@defer).
    const request = await vi.waitFor(() =>
      ctx.http.expectOne({ method: 'GET', url: `/api/cards/${preview.id}` }),
    );
    request.flush(detail);
    await ctx.fixture.whenStable();
    ctx.http
      .expectOne((r) => r.url === `/api/cards/${preview.id}/activity`)
      .flush({ hasMore: false, items: [] });
    await ctx.fixture.whenStable();

    ctx.root.querySelector<HTMLButtonElement>('button[aria-label="Gérer les étiquettes"]')!.click();
    await ctx.fixture.whenStable();
    const input = ctx.root.querySelector<HTMLInputElement>('.new-label input')!;
    input.value = CREATED.name;
    input.dispatchEvent(new Event('input'));
    await ctx.fixture.whenStable();
    ctx.button('Créer').click();

    ctx.http.expectOne({ method: 'POST', url: '/api/boards/1/labels' }).flush(CREATED);
    await ctx.fixture.whenStable();
    const patch = ctx.http.expectOne({ method: 'PATCH', url: `/api/cards/${preview.id}` });
    expect(patch.request.body).toEqual({ labelIds: [URGENT.id, CREATED.id] });
    patch.flush({ ...detail, labelIds: [URGENT.id, CREATED.id] });
    await ctx.fixture.whenStable();

    expect(texts('tk-card-modal .popover .menu-item .grow'), 'liste de la fiche').toEqual([
      URGENT.name,
      CREATED.name,
    ]);
    expect(texts('tk-card-modal span.label'), 'étiquettes de la carte, fiche').toEqual([
      URGENT.name,
      CREATED.name,
    ]);
    expect(texts('tk-card-item .label'), 'étiquettes de l’aperçu').toEqual([
      URGENT.name,
      CREATED.name,
    ]);
    expect(before, 'tableau d’étiquettes d’origine non modifié').toEqual([URGENT]);
  });
});
