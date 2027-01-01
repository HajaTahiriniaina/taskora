import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Board, CardDetail } from '@taskora/core/models';

import { ToastService } from '../../core/toast.service';
import { CardModalComponent } from './card-modal.component';

// Contenu de la fiche avec le VRAI éditeur riche (docs/specs/comments-mentions.md SC-COMMENT-011,
// docs/specs/cards.md SC-CARD-029). Réponses conformes à board-service.yaml (CardDetail).

const MARKDOWN = ['## Contexte', '', 'Texte **hérité**', '', '- un', '- deux'].join('\n');

async function setup(description: null | string, showCardNumbers = true) {
  const card: CardDetail = {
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
    description,
    dueDate: null,
    id: 5,
    labelIds: [],
    listArchived: false,
    listId: 10,
    listTitle: 'À faire',
    number: 7,
    position: 0,
    priority: 'none',
    title: 'Carte',
  };
  const board: Board = {
    background: 'ocean',
    cardCount: 1,
    createdAt: '2026-12-01T10:00:00+01:00',
    customFields: [],
    description: null,
    favorite: false,
    id: 1,
    invitations: [],
    labels: [],
    listCount: 1,
    lists: [{ cardCount: 1, cards: [], color: null, id: 10, position: 0, title: 'À faire' }],
    members: [],
    role: 'owner',
    showCardNumbers,
    title: 'Tableau',
    trelloFiles: 0,
  };
  TestBed.configureTestingModule({
    imports: [CardModalComponent],
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: { show: vi.fn(), success: vi.fn() } },
    ],
  });
  const fixture = TestBed.createComponent(CardModalComponent);
  fixture.componentRef.setInput('board', board);
  fixture.componentRef.setInput('cardId', card.id);
  await fixture.whenStable();
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;
  http.expectOne({ method: 'GET', url: '/api/cards/5' }).flush(card);
  await fixture.whenStable();
  const button = (text: string) =>
    Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === text)!;
  return { button, fixture, http, root };
}

describe('CardModalComponent — description héritée en Markdown', () => {
  it('SC-COMMENT-011 — affichée mise en forme, puis convertie en HTML à la première modification', async () => {
    const ctx = await setup(MARKDOWN);
    const view = () => ctx.root.querySelector('.desc .rich')!;
    expect(view().querySelector('h2')?.textContent).toBe('Contexte');
    expect(view().querySelector('strong')?.textContent).toBe('hérité');
    expect(view().querySelectorAll('li')).toHaveLength(2);

    ctx.button('Modifier').click();
    const editable = await vi.waitFor(() => {
      const element = ctx.root.querySelector('.rich-editable');
      expect(element, 'éditeur prêt').not.toBeNull();
      return element!;
    });
    // L'éditeur reçoit la mise en forme, jamais la source Markdown.
    expect(editable.querySelector('h2')?.textContent).toBe('Contexte');
    expect(editable.querySelector('strong')?.textContent).toBe('hérité');
    expect(editable.textContent).not.toMatch(/##|\*\*/);
    await ctx.fixture.whenStable();
    ctx.button('Enregistrer').click();

    const patch = ctx.http.expectOne({ method: 'PATCH', url: '/api/cards/5' });
    const sent = (patch.request.body as { description: string }).description;
    expect(sent).toMatch(/^<h2>Contexte<\/h2><p>Texte <strong>hérité<\/strong><\/p><ul>/);
    expect(sent).not.toMatch(/##|\*\*/);
  });
});

describe('CardModalComponent — numéro de carte', () => {
  it('SC-CARD-029 — showCardNumbers:false : la fiche affiche toujours « #n »', async () => {
    const ctx = await setup(null, false);

    expect(ctx.root.querySelector('.num-box')?.textContent?.trim()).toBe('#7');
  });
});
