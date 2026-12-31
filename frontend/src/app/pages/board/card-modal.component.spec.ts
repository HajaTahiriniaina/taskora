import { HttpRequest, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
  TestRequest,
} from '@angular/common/http/testing';
import { Component, input, OnDestroy, OnInit, output, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import {
  Attachment,
  Board,
  BoardList,
  CardDetail,
  Comment,
  Member,
  User,
} from '@taskora/core/models';
import { config } from 'rxjs';

import { AuthService } from '../../core/auth.service';
import { ToastService } from '../../core/toast.service';
import { RichEditorComponent } from '../../shared/rich-editor.component';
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

// ---------------------------------------------------------------------------------------------
// D-T4-6 (ordre de travail T4 §7.1) : un envoi de commentaire en échec ne perd pas le texte saisi.
// Le compositeur se ferme pendant la requête ; après l'échec, il est rouvert avec le contenu
// envoyé, sauf si l'utilisateur a rouvert le compositeur entre-temps ou a changé de carte. Le
// message d'erreur reste celui de l'intercepteur (absent ici) : le composant n'en affiche aucun.
// Réponses conformes à board-service.yaml (addComment : 201 CommentCreated, 400, 404, 503).
// ---------------------------------------------------------------------------------------------

/** Doublure de `tk-rich-editor` : mêmes entrées et sorties, contenu réglable par le test. */
@Component({ selector: 'tk-rich-editor', template: '' })
class FakeRichEditorComponent implements OnDestroy, OnInit {
  static made: FakeRichEditorComponent[] = [];
  autofocus = input(false);
  cancelled = output<void>();
  compact = input(false);
  destroyed = false;
  html = '';
  insertMention = vi.fn();
  isEmpty = signal(true);
  mentionables = input<User[]>([]);
  /** Numéro d'instance (1, 2, …) : une nouvelle instance = un compositeur recréé. */
  readonly n: number;
  placeholder = input('Écrivez ici…');
  submitted = output<void>();
  value = input<null | string>('');

  constructor() {
    this.n = FakeRichEditorComponent.made.push(this);
  }

  getHTML(): string {
    return this.html;
  }

  ngOnDestroy() {
    this.destroyed = true;
  }

  ngOnInit() {
    this.setHTML(this.value() ?? '');
  }

  setHTML(html: string) {
    this.html = html;
    this.isEmpty.set(!html);
  }
}

const ME: User = { avatarColor: '#0079bf', email: 'moi@exemple.test', id: 1, name: 'Moi Test' };
const OTHER: User = {
  avatarColor: '#d29034',
  email: 'autre@exemple.test',
  id: 2,
  name: 'Autre Membre',
};
const CONTENT = '<p>Revue t4-secret-ü 😀</p>';
const OLD_COMMENT: Comment = {
  author: OTHER,
  content: '<p>Ancien commentaire</p>',
  createdAt: '2026-12-02T09:00:00+01:00',
  id: 40,
};
const OLD_ATTACHMENT: Attachment = {
  commentId: null,
  createdAt: '2026-12-02T09:00:00+01:00',
  ext: 'pdf',
  id: 70,
  image: false,
  mime: 'application/pdf',
  name: 'plan.pdf',
  size: 1200,
  thumbUrl: null,
  uploader: OTHER,
  url: '/uploads/plan-0001.pdf',
};

function member(u: User, role: Member['role']): Member {
  return { ...u, joinedAt: '2026-12-01T10:00:00+01:00', role };
}

function commentedCard(id = 5): CardDetail {
  return {
    ...cardIn(ON_SCREEN.id, false),
    attachmentCount: 1,
    attachments: [OLD_ATTACHMENT],
    commentCount: 1,
    comments: [OLD_COMMENT],
    id,
    title: `Carte ${id}`,
  };
}

function created(id: number, content: string, attachments: Attachment[] = []) {
  return { attachments, author: ME, content, createdAt: '2026-12-08T10:00:00+01:00', id };
}

const FAILURES = [
  { error: 'Le commentaire est vide.', label: '400 « Le commentaire est vide. »', status: 400 },
  {
    error: 'Service de fichiers indisponible, réessayez.',
    label: '503 « Service de fichiers indisponible, réessayez. » (U10)',
    status: 503,
  },
  {
    error: 'Cet élément est dans la corbeille.',
    label: '404 « Cet élément est dans la corbeille. »',
    status: 404,
  },
  { error: null, label: 'erreur réseau (statut 0)', status: 0 },
] as const;

type Failure = (typeof FAILURES)[number];

async function setupComposer(card = commentedCard()) {
  FakeRichEditorComponent.made = [];
  /** Erreurs d'abonnement sans gestionnaire (`subscribe` sans `error`) : jamais permises. */
  const unhandled: unknown[] = [];
  config.onUnhandledError = (e) => unhandled.push(e);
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
  TestBed.overrideComponent(CardModalComponent, {
    add: { imports: [FakeRichEditorComponent] },
    remove: { imports: [RichEditorComponent] },
  });
  TestBed.inject(AuthService).user.set(ME);
  const fixture = TestBed.createComponent(CardModalComponent);
  const cmp = fixture.componentInstance;
  const changed = vi.fn();
  cmp.changed.subscribe(changed);
  fixture.componentRef.setInput('board', {
    ...boardOf([ON_SCREEN]),
    members: [member(ME, 'owner'), member(OTHER, 'member')],
  });
  fixture.componentRef.setInput('cardId', card.id);
  const http = TestBed.inject(HttpTestingController);
  const root = fixture.nativeElement as HTMLElement;

  /** Minuteries simulées : laisse passer celles à 0 ms (recréation du compositeur, rendu). */
  const settle = async () => {
    for (let i = 0; i < 3; i++) {
      await vi.advanceTimersByTimeAsync(0);
      fixture.detectChanges();
    }
  };
  const isActivity = (r: HttpRequest<unknown>, id: number) =>
    r.method === 'GET' && r.url === `/api/cards/${id}/activity`;
  const openCard = async (c: CardDetail) => {
    await settle();
    http.expectOne({ method: 'GET', url: `/api/cards/${c.id}` }).flush(c);
    await settle();
    http.expectOne((r) => isActivity(r, c.id)).flush({ hasMore: false, items: [] });
    await settle();
  };
  await openCard(card);

  /** Doublures vivantes ; leur nombre est celui des éditeurs affichés. */
  const editors = () => {
    const live = FakeRichEditorComponent.made.filter((e) => !e.destroyed);
    expect(live.length, 'instances vivantes = éditeurs affichés').toBe(
      root.querySelectorAll('tk-rich-editor').length,
    );
    return live;
  };
  const editor = () => {
    const live = editors();
    expect(live.length, 'un compositeur ouvert').toBe(1);
    return live[0];
  };
  const button = (text: string) =>
    Array.from(root.querySelectorAll('button')).find((b) => b.textContent?.trim() === text);
  const openComposer = async () => {
    const fake = button('Écrivez un commentaire…');
    expect(fake, 'compositeur replié').toBeTruthy();
    fake!.click();
    await settle();
    return editor();
  };
  /** Saisit `html` dans le compositeur ouvert et l'envoie (⌘/Ctrl + Entrée de l'éditeur). */
  const send = async (html: string) => {
    const ed = editor();
    ed.setHTML(html);
    ed.submitted.emit();
    await settle();
    return ed;
  };
  const posts = (id = 5) =>
    http.match((r) => r.method === 'POST' && r.url === `/api/cards/${id}/comments`);
  const fail = async (req: TestRequest, f: Failure) => {
    if (f.status === 0) req.error(new ProgressEvent('error'), { status: 0, statusText: '' });
    else req.flush({ error: f.error }, { status: f.status, statusText: 'Erreur' });
    await settle();
    expect(unhandled, 'échec d’envoi non géré par le composant').toEqual([]);
  };
  const expectClosed = () => {
    expect(cmp.composing(), 'compositeur fermé').toBe(false);
    expect(editors().length, 'aucun éditeur affiché').toBe(0);
  };
  /** Aucune relecture de l'historique (anti-rebond de 400 ms dépassé). */
  const expectNoActivityRefresh = async (id = 5) => {
    await vi.advanceTimersByTimeAsync(1000);
    fixture.detectChanges();
    http.expectNone((r) => isActivity(r, id));
  };
  /** Relecture de l'historique attendue après un commentaire créé. */
  const expectActivityRefresh = async (id = 5) => {
    await vi.advanceTimersByTimeAsync(1000);
    fixture.detectChanges();
    http.expectOne((r) => isActivity(r, id)).flush({ hasMore: false, items: [] });
    await settle();
  };
  return {
    button,
    changed,
    cmp,
    editor,
    expectActivityRefresh,
    expectClosed,
    expectNoActivityRefresh,
    fail,
    fixture,
    http,
    openCard,
    openComposer,
    posts,
    root,
    send,
    settle,
    toast,
  };
}

describe('CardModalComponent — compositeur (D-T4-6)', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    config.onUnhandledError = null;
    vi.useRealTimers();
  });

  for (const f of FAILURES) {
    it(`D-T4-6 — envoi en échec, ${f.label} : une seule requête, compositeur fermé pendant l’envoi, puis rouvert avec le contenu envoyé ; un nouvel envoi 201 le referme`, async () => {
      const ctx = await setupComposer();
      const first = await ctx.openComposer();

      await ctx.send(CONTENT);

      const [req, ...more] = ctx.posts();
      expect(more, 'une seule requête').toEqual([]);
      expect(req.request.body).toEqual({ content: CONTENT });
      ctx.expectClosed();

      await ctx.fail(req, f);

      const again = ctx.editor();
      expect(again.n, 'nouvelle instance d’éditeur').toBeGreaterThan(first.n);
      expect(again.value(), 'contenu envoyé rendu à l’éditeur').toBe(CONTENT);
      expect(again.getHTML()).toBe(CONTENT);
      expect(ctx.cmp.composing()).toBe(true);
      expect(ctx.cmp.card()?.comments, 'commentaires inchangés').toEqual([OLD_COMMENT]);
      expect(ctx.cmp.card()?.attachments, 'pièces jointes inchangées').toEqual([OLD_ATTACHMENT]);
      expect(ctx.changed).not.toHaveBeenCalled();
      await ctx.expectNoActivityRefresh();
      expect(ctx.toast.show, 'aucun toast du composant').not.toHaveBeenCalled();
      expect(ctx.posts(), 'aucun renvoi automatique').toEqual([]);

      // Nouvel essai, réussi.
      await ctx.send(again.getHTML());
      const [retry, ...others] = ctx.posts();
      expect(others).toEqual([]);
      expect(retry.request.body).toEqual({ content: CONTENT });
      ctx.expectClosed();
      retry.flush(created(91, CONTENT), { status: 201, statusText: 'Created' });
      await ctx.settle();

      ctx.expectClosed();
      expect(ctx.cmp.card()?.comments.map((c) => c.id)).toEqual([91, OLD_COMMENT.id]);
      expect(ctx.root.querySelector('article.comment')?.id, 'commentaire en tête').toBe(
        'comment-91',
      );
      expect(ctx.changed).toHaveBeenCalledTimes(1);
      await ctx.expectActivityRefresh();
      expect(ctx.toast.show).not.toHaveBeenCalled();
      ctx.http.verify();
    });
  }

  it('D-T4-6 — non-régression : 201 avec une pièce jointe : compositeur fermé, commentaire et fichier en tête, historique relu', async () => {
    const ctx = await setupComposer();
    await ctx.openComposer();
    const html = `${CONTENT}<p><img src="/uploads/t4-image-0001.png" alt="capture.png"></p>`;

    await ctx.send(html);
    const [req, ...more] = ctx.posts();
    expect(more).toEqual([]);
    expect(req.request.body).toEqual({ content: html });
    ctx.expectClosed();
    const file: Attachment = {
      ...OLD_ATTACHMENT,
      commentId: 92,
      createdAt: '2026-12-08T10:00:00+01:00',
      ext: 'png',
      id: 71,
      image: true,
      mime: 'image/png',
      name: 'capture.png',
      uploader: ME,
      url: '/uploads/t4-image-0001.png',
    };
    req.flush(created(92, html, [file]), { status: 201, statusText: 'Created' });
    await ctx.settle();

    ctx.expectClosed();
    expect(ctx.cmp.card()?.comments).toEqual([
      { author: ME, content: html, createdAt: '2026-12-08T10:00:00+01:00', id: 92 },
      OLD_COMMENT,
    ]);
    expect(ctx.cmp.card()?.attachments).toEqual([file, OLD_ATTACHMENT]);
    expect(ctx.root.querySelector('article.comment')?.id).toBe('comment-92');
    expect(ctx.changed).toHaveBeenCalledTimes(1);
    expect(ctx.cmp.composerSeed()).toBe('');
    await ctx.expectActivityRefresh();
    expect(ctx.toast.show).not.toHaveBeenCalled();
    ctx.http.verify();
  });

  for (const how of ['rouvert', 'ouvert par « Répondre »'] as const) {
    it(`D-T4-6 — limite : compositeur ${how} et modifié pendant l’envoi : l’échec n’y touche pas`, async () => {
      const ctx = await setupComposer();
      await ctx.openComposer();
      await ctx.send(CONTENT);
      const [req] = ctx.posts();
      ctx.expectClosed();

      if (how === 'rouvert') {
        await ctx.openComposer();
      } else {
        ctx.button('Répondre')!.click();
        await ctx.settle();
      }
      const open = ctx.editor();
      const seed = ctx.cmp.composerSeed();
      if (how !== 'rouvert') expect(seed, 'mention de l’auteur').toContain('data-id="2"');
      open.setHTML('<p>Autre texte en cours</p>');

      await ctx.fail(req, FAILURES[1]);

      expect(ctx.editor(), 'même instance').toBe(open);
      expect(open.getHTML(), 'saisie en cours intacte').toBe('<p>Autre texte en cours</p>');
      expect(ctx.cmp.composerSeed(), 'composerSeed inchangé').toBe(seed);
      expect(ctx.cmp.composing()).toBe(true);
      expect(ctx.cmp.card()?.comments).toEqual([OLD_COMMENT]);
      expect(ctx.changed).not.toHaveBeenCalled();
      await ctx.expectNoActivityRefresh();
      expect(ctx.toast.show).not.toHaveBeenCalled();
      ctx.http.verify();
    });
  }

  it('D-T4-6 — limite : deux envois en vol qui échouent : le premier rouvre le compositeur, le second ne fait rien', async () => {
    const ctx = await setupComposer();
    const second = '<p>Second envoi t4-secret-2</p>';
    await ctx.openComposer();
    await ctx.send(CONTENT);
    await ctx.openComposer();
    await ctx.send(second);
    const [r1, r2, ...more] = ctx.posts();
    expect(more).toEqual([]);
    expect(r1.request.body).toEqual({ content: CONTENT });
    expect(r2.request.body).toEqual({ content: second });
    ctx.expectClosed();

    await ctx.fail(r1, FAILURES[1]);
    const reopened = ctx.editor();
    expect(reopened.value(), 'premier contenu rendu').toBe(CONTENT);
    const seed = ctx.cmp.composerSeed();

    await ctx.fail(r2, FAILURES[3]);
    expect(ctx.editor(), 'même instance après le second échec').toBe(reopened);
    expect(reopened.getHTML()).toBe(CONTENT);
    expect(ctx.cmp.composerSeed()).toBe(seed);
    expect(ctx.cmp.card()?.comments).toEqual([OLD_COMMENT]);
    expect(ctx.changed).not.toHaveBeenCalled();
    await ctx.expectNoActivityRefresh();
    expect(ctx.toast.show).not.toHaveBeenCalled();
    ctx.http.verify();
  });

  it('D-T4-6 — limite : carte affichée changée (6) avant l’échec de l’envoi sur la carte 5 : rien rouvert, rien appliqué à la carte 6', async () => {
    const ctx = await setupComposer();
    await ctx.openComposer();
    await ctx.send(CONTENT);
    const [req] = ctx.posts(5);
    ctx.expectClosed();

    const six: CardDetail = { ...commentedCard(6), attachments: [], comments: [] };
    ctx.fixture.componentRef.setInput('cardId', 6);
    await ctx.openCard(six);
    expect(ctx.cmp.card()?.id).toBe(6);

    await ctx.fail(req, FAILURES[1]);

    ctx.expectClosed();
    expect(ctx.cmp.composerSeed(), 'aucun contenu préparé pour la carte 6').toBe('');
    expect(ctx.cmp.card()?.comments).toEqual([]);
    expect(ctx.cmp.card()?.attachments).toEqual([]);
    expect(ctx.changed).not.toHaveBeenCalled();
    await ctx.expectNoActivityRefresh(6);
    expect(ctx.toast.show).not.toHaveBeenCalled();
    // Le compositeur de la carte 6 s'ouvre vide.
    const ed = await ctx.openComposer();
    expect(ed.value()).toBe('');
    ctx.http.verify();
  });

  it('D-T4-6 — limite : contenu vide (getHTML() = "") : aucune requête, compositeur laissé ouvert', async () => {
    const ctx = await setupComposer();
    const ed = await ctx.openComposer();

    await ctx.send('');

    ctx.http.expectNone((r) => r.method === 'POST');
    expect(ctx.editor()).toBe(ed);
    expect(ctx.cmp.composing()).toBe(true);
    expect(ctx.changed).not.toHaveBeenCalled();
    expect(ctx.toast.show).not.toHaveBeenCalled();
    ctx.http.verify();
  });
});

// ---------------------------------------------------------------------------------------------
// Historique relu 400 ms après une modification (SC-ACTIVITY-001 : la modification est
// journalisée) : une fiche détruite entre-temps ne relit plus rien.
// ---------------------------------------------------------------------------------------------

describe('CardModalComponent — relecture de l’historique après modification', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    config.onUnhandledError = null;
    vi.useRealTimers();
  });

  it('SC-ACTIVITY-001 — limite : fiche détruite moins de 400 ms après une modification : historique jamais relu', async () => {
    const ctx = await setupComposer();
    ctx.root
      .querySelector<HTMLButtonElement>('button[aria-label="Marquer comme terminée"]')!
      .click();
    const patch = ctx.http.expectOne({ method: 'PATCH', url: '/api/cards/5' });
    expect(patch.request.body).toEqual({ completed: true });
    patch.flush({ ...commentedCard(), completed: true });
    await ctx.settle();
    expect(ctx.changed, 'modification appliquée').toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(100);
    ctx.fixture.destroy();
    await vi.advanceTimersByTimeAsync(1000);

    ctx.http.expectNone((r) => r.url === '/api/cards/5/activity');
    ctx.http.verify();
  });
});
