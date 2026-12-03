import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { Board, BoardList, CardDetail } from '../../core/models';
import { ToastService } from '../../core/toast.service';
import { CardModalComponent } from './card-modal.component';

// Fiche d'une carte dont la liste n'est pas à l'écran (docs/specs/cards.md, SC-CARD-028) : elle
// ne s'ouvre que si le serveur place cette liste sur le tableau affiché. Réponses conformes à
// docs/contracts/openapi/board-service.yaml (Board, List, CardDetail, ActivityPage).

const NOT_FOUND = 'Ressource introuvable.';
const TITLE = 'Carte demandée';

function list(id: number, title: string, archivedAt: null | string = null): BoardList {
  // `cards` : propre au front (cartes chargées), absent des réponses du serveur.
  return { archivedAt, cardCount: 1, color: null, id, position: 0, title } as BoardList;
}

function boardOf(lists: BoardList[]): Board {
  return {
    background: 'ocean',
    cardCount: 1,
    createdAt: '2026-12-01T10:00:00+01:00',
    customFields: [],
    description: null,
    favorite: false,
    id: 1,
    invitations: [],
    labels: [],
    listCount: lists.length,
    lists,
    members: [],
    role: 'owner',
    showCardNumbers: true,
    title: 'Tableau affiché',
    trelloFiles: 0,
  };
}

function cardIn(listId: number, listArchived: boolean): CardDetail {
  return {
    archivedAt: null,
    assignees: [],
    attachmentCount: 0,
    attachments: [],
    checklist: [],
    checklistDone: 0,
    checklistTotal: 0,
    commentCount: 0,
    comments: [],
    completed: false,
    cover: null,
    coverAttachmentId: null,
    coverImage: null,
    createdAt: '2026-12-01T10:00:00+01:00',
    createdBy: null,
    customValues: {},
    description: null,
    dueDate: null,
    id: 5,
    labelIds: [],
    listArchived,
    listId,
    listTitle: 'Sa liste',
    number: 7,
    position: 0,
    priority: 'none',
    title: TITLE,
  };
}

const ON_SCREEN = list(10, 'À l’écran');

async function setup(card: CardDetail) {
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    imports: [CardModalComponent],
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  const fixture = TestBed.createComponent(CardModalComponent);
  const closed = vi.fn();
  fixture.componentInstance.closed.subscribe(closed);
  fixture.componentRef.setInput('board', boardOf([ON_SCREEN]));
  fixture.componentRef.setInput('cardId', card.id);
  await fixture.whenStable();
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;
  const answerCard = async () => {
    http.expectOne({ method: 'GET', url: '/api/cards/5' }).flush(card);
    await fixture.whenStable();
  };
  const title = () =>
    root.querySelector<HTMLTextAreaElement>('textarea[aria-label="Titre de la carte"]');
  /** La fiche n'affiche rien de la carte et son historique n'est pas demandé. */
  const expectEmpty = () => {
    expect(title(), 'fiche non alimentée').toBeNull();
    expect(root.textContent).not.toContain(TITLE);
    http.expectNone((r) => r.url === '/api/cards/5/activity');
  };
  const expectOpened = async () => {
    await fixture.whenStable();
    expect(title()?.value, 'titre affiché dans la fiche').toBe(TITLE);
    http
      .expectOne((r) => r.method === 'GET' && r.url === '/api/cards/5/activity')
      .flush({ hasMore: false, items: [] });
    await fixture.whenStable();
    expect(toast.show).not.toHaveBeenCalled();
    expect(closed).not.toHaveBeenCalled();
    http.verify();
  };
  return { answerCard, closed, expectEmpty, expectOpened, fixture, http, toast };
}

describe('CardModalComponent — carte et tableau affiché', () => {
  it('SC-CARD-028 — carte d’une liste à l’écran : fiche ouverte sans requête de vérification', async () => {
    const ctx = await setup(cardIn(ON_SCREEN.id, false));
    await ctx.answerCard();

    ctx.http.expectNone('/api/boards/1');
    ctx.http.expectNone('/api/boards/1/archived-lists');
    await ctx.expectOpened();
  });

  it('SC-CARD-028 — carte d’une liste archivée du même tableau : listes archivées demandées, puis fiche ouverte', async () => {
    const ctx = await setup(cardIn(20, true));
    await ctx.answerCard();

    const lists = ctx.http.expectOne({ method: 'GET', url: '/api/boards/1/archived-lists' });
    ctx.expectEmpty();
    lists.flush([
      list(21, 'Autre archive', '2026-12-02T09:00:00+01:00'),
      list(20, 'Sa liste', '2026-12-02T08:00:00+01:00'),
    ]);

    await ctx.expectOpened();
  });

  it('SC-CARD-028 — carte d’une liste créée depuis le chargement du tableau : tableau relu, puis fiche ouverte', async () => {
    const ctx = await setup(cardIn(30, false));
    await ctx.answerCard();

    const shell = ctx.http.expectOne({ method: 'GET', url: '/api/boards/1' });
    ctx.expectEmpty();
    shell.flush(boardOf([ON_SCREEN, list(30, 'Sa liste')]));

    await ctx.expectOpened();
  });

  for (const [label, listArchived, url, answer] of [
    [
      'liste archivée d’un autre tableau',
      true,
      '/api/boards/1/archived-lists',
      [list(21, 'Autre archive', '2026-12-02T09:00:00+01:00')],
    ],
    ['liste ouverte d’un autre tableau', false, '/api/boards/1', boardOf([ON_SCREEN])],
  ] as const) {
    it(`SC-CARD-028 — limite : carte d’une ${label} : « Ressource introuvable. », fermeture, fiche jamais alimentée`, async () => {
      const ctx = await setup(cardIn(99, listArchived));
      await ctx.answerCard();

      ctx.http.expectOne({ method: 'GET', url }).flush(answer);
      await ctx.fixture.whenStable();

      expect(ctx.toast.show.mock.calls).toEqual([[NOT_FOUND, 'error']]);
      expect(ctx.closed).toHaveBeenCalledTimes(1);
      ctx.expectEmpty();
      ctx.http.verify();
    });
  }

  it('SC-CARD-028 — limite : vérification en échec (500) : fiche fermée, jamais alimentée', async () => {
    const ctx = await setup(cardIn(20, true));
    await ctx.answerCard();

    ctx.http
      .expectOne('/api/boards/1/archived-lists')
      .flush(
        { error: 'Erreur interne du serveur.' },
        { status: 500, statusText: 'Internal Server Error' },
      );
    await ctx.fixture.whenStable();

    expect(ctx.closed).toHaveBeenCalledTimes(1);
    ctx.expectEmpty();
    ctx.http.verify();
  });
});
