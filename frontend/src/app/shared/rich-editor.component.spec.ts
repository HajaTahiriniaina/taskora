import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { RichEditorComponent } from './rich-editor.component';

// Contenu stocké rouvert dans l'éditeur (docs/specs/comments-mentions.md, SC-COMMENT-005) : le
// serveur peut avoir gardé un contenu hérité non nettoyé, que Tiptap recopie dans son DOM.

async function open(value: string) {
  TestBed.configureTestingModule({
    providers: [provideHttpClient(), provideHttpClientTesting()],
  });
  const fixture = TestBed.createComponent(RichEditorComponent);
  fixture.componentRef.setInput('value', value);
  await fixture.whenStable();
  const root = fixture.nativeElement as HTMLElement;
  const editable = await vi.waitFor(() => {
    const element = root.querySelector<HTMLElement>('.rich-editable');
    expect(element).not.toBeNull();
    return element!;
  });
  return { editable, editor: fixture.componentInstance };
}

describe('RichEditorComponent — contenu nettoyé avant l’éditeur', () => {
  it.each([
    ['data-color portant une adresse', '<p><mark data-color="url(//evil.test/p)">texte</mark></p>'],
    [
      'surlignage dont le style porte une adresse',
      '<p><mark style="background-color: url(//evil.test/p)">texte</mark></p>',
    ],
    [
      'data-color à deux déclarations',
      '<p><mark data-color="red;background-image:url(//evil.test/p)">texte</mark></p>',
    ],
    [
      'data-color portant une adresse, dans du Markdown hérité',
      'texte <mark data-color="url(//evil.test/p)">surligné</mark>',
    ],
  ])('SC-COMMENT-005 — %s : rien n’atteint le DOM de l’éditeur', async (_case, value) => {
    const { editable, editor } = await open(value);

    expect(editable.textContent).toContain('texte');
    expect(editable.innerHTML).not.toMatch(/evil\.test|url\(/);
    expect(editor.getHTML()).not.toMatch(/evil\.test|url\(/);
  });
});

// Ce que le serveur garde (UrlRules.java, RichText.java) doit ressortir de l'éditeur : sinon,
// rouvrir puis enregistrer un contenu en perd une partie.

/** Contenu de l'éditeur relu comme le ferait un navigateur. */
function parsed(html: string): HTMLElement {
  return new DOMParser().parseFromString(html, 'text/html').body;
}

describe('RichEditorComponent — rien de ce que le serveur garde n’est perdu', () => {
  it.each(['files/a.pdf', '#ancre', '?q=1', '../a', '//hote/a'])(
    'SC-COMMENT-005 — lien %s : ressort tel quel',
    async (href) => {
      const { editor } = await open(`<p><a href="${href}">texte</a></p>`);

      const link = parsed(editor.getHTML()).querySelector('a');
      expect(link?.getAttribute('href')).toBe(href);
      expect(link?.textContent).toBe('texte');
    },
  );

  it.each(['img/a.png', 'a.png', '../a.png', '//hote/a.png'])(
    'SC-COMMENT-005 — image %s : ressort telle quelle',
    async (src) => {
      const { editor } = await open(`<p>texte</p><img src="${src}" alt="i">`);

      expect(parsed(editor.getHTML()).querySelector('img')?.getAttribute('src')).toBe(src);
    },
  );

  it('SC-COMMENT-005 — Markdown hérité : lien et image relatifs ressortent', async () => {
    const { editor } = await open('[doc](docs/x.md) ![i](img/a.png)');

    const content = parsed(editor.getHTML());
    expect(content.querySelector('a')?.getAttribute('href')).toBe('docs/x.md');
    expect(content.querySelector('a')?.textContent).toBe('doc');
    expect(content.querySelector('img')?.getAttribute('src')).toBe('img/a.png');
  });

  it('SC-COMMENT-005 — couleur var(--primary) sur un span : ressort', async () => {
    const { editor } = await open('<p><span style="color: var(--primary)">texte</span></p>');

    const span = parsed(editor.getHTML()).querySelector('span');
    expect(span?.getAttribute('style')).toMatch(/^color: var\(--primary\);?$/);
    expect(span?.textContent).toBe('texte');
  });

  it.each([
    ['data-color', '<p><mark data-color="var(--primary)">texte</mark></p>'],
    ['background-color', '<p><mark style="background-color: var(--primary)">texte</mark></p>'],
  ])('SC-COMMENT-005 — surlignage var(--primary) par %s : ressort', async (_case, value) => {
    const { editor } = await open(value);

    const mark = parsed(editor.getHTML()).querySelector('mark');
    expect(mark?.getAttribute('data-color')).toBe('var(--primary)');
    expect(mark?.getAttribute('style')).toContain('background-color: var(--primary)');
  });
});

describe('RichEditorComponent — ce qui reste refusé dans l’éditeur', () => {
  it.each([
    ['javascript:', '<a href="javascript:alert(1)">texte</a>'],
    ['javascript: coupé par une tabulation', '<a href="java\tscript:alert(1)">texte</a>'],
    ['javascript: coupé par une entité', '<a href="java&#9;script:alert(1)">texte</a>'],
    ['javascript: écrit avec une entité', '<a href="&#106;avascript:alert(1)">texte</a>'],
    ['vbscript:', '<a href="vbscript:msgbox(1)">texte</a>'],
    ['data: sur un lien', '<a href="data:text/html,alert(1)">texte</a>'],
    ['data-color url()', '<mark data-color="url(//evil.test/p)">texte</mark>'],
    ['background-color url()', '<mark style="background-color: url(//evil.test/p)">texte</mark>'],
    [
      'var() avec une adresse en repli',
      '<span style="color: var(--x, url(//evil.test/p))">texte</span>',
    ],
    [
      'déclaration d’une variable CSS',
      '<span style="--x: url(//evil.test/p); color: red">texte</span>',
    ],
  ])('SC-COMMENT-005 — %s : rien n’atteint l’éditeur ni sa sortie', async (_case, inner) => {
    const { editable, editor } = await open(`<p>${inner}</p>`);

    expect(editable.textContent).toContain('texte');
    for (const html of [editable.innerHTML, editor.getHTML()])
      expect(html).not.toMatch(/script:|data:text|evil\.test|url\(|--x/i);
  });
});

/** Sortie de l'éditeur : alignement, couleur, surlignage, liste de tâches, mention, lien, image. */
const PRODUCED = [
  '<h2 style="text-align: center;">Titre</h2>',
  '<p style="text-align: right;"><span style="color: rgb(220, 38, 38);">rouge</span> ',
  '<mark data-color="#fef08a" style="background-color: rgb(254, 240, 138); color: inherit;">surligné</mark> ',
  '<a target="_blank" rel="noopener noreferrer" href="https://exemple.test/x">lien</a></p>',
  '<p style="text-align: justify;"><span data-type="mention" data-id="2" data-label="Bob">@Bob</span> ok</p>',
  '<ul data-type="taskList">',
  '<li data-checked="true" data-type="taskItem"><label><input type="checkbox" checked="checked"><span></span></label><div><p>fait</p></div></li>',
  '<li data-checked="false" data-type="taskItem"><label><input type="checkbox"><span></span></label><div><p>à faire</p></div></li>',
  '</ul>',
  '<img src="/uploads/ab/cd.png" alt="plan.png">',
].join('');

describe('RichEditorComponent — contenu produit par l’éditeur', () => {
  it('SC-COMMENT-005 — témoin : rouvert puis relu sans aucune différence', async () => {
    const { editor } = await open(PRODUCED);

    expect(editor.getHTML()).toBe(PRODUCED);
  });
});

describe('RichEditorComponent — mise en forme légitime conservée', () => {
  it('SC-COMMENT-005 — liste numérotée : le numéro de départ ressort', async () => {
    const { editor } = await open('<ol start="3"><li><p>trois</p></li></ol>');

    const list = new DOMParser().parseFromString(editor.getHTML(), 'text/html').querySelector('ol');
    expect(list?.getAttribute('start')).toBe('3');
    expect(list?.textContent).toBe('trois');
  });

  it('SC-COMMENT-005 — image : la largeur et la hauteur ressortent', async () => {
    const { editor } = await open(
      '<img src="/uploads/ab/cd.png" alt="plan.png" width="320" height="200">',
    );

    const image = new DOMParser()
      .parseFromString(editor.getHTML(), 'text/html')
      .querySelector('img');
    expect(image?.getAttribute('src')).toBe('/uploads/ab/cd.png');
    expect(image?.getAttribute('width')).toBe('320');
    expect(image?.getAttribute('height')).toBe('200');
  });
});

describe('RichEditorComponent — envoi des fichiers', () => {
  function drop(editor: RichEditorComponent, n: number) {
    const list = Array.from({ length: n }, (_, i) => new File(['x'], `f${i + 1}.txt`));
    editor.onFile({ files: list, value: '' } as unknown as HTMLInputElement);
  }

  it('SC-ATTACH-071 — dix fichiers insérés : trois envois à la fois ; annulation par fichier', async () => {
    const { editor } = await open('<p>texte</p>');
    const http = TestBed.inject(HttpTestingController);
    drop(editor, 10);
    const running = http.match('/api/uploads');
    expect(running).toHaveLength(3);
    expect(editor.fileUploads()).toHaveLength(10);

    editor.cancelUpload(editor.fileUploads()[0].uid);
    expect(running[0].cancelled).toBe(true);
    expect(editor.fileUploads()).toHaveLength(9);
    expect(http.match('/api/uploads')).toHaveLength(1);
  });

  it('SC-ATTACH-071 — éditeur fermé : ses envois sont abandonnés, aucun autre ne part', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const fixture = TestBed.createComponent(RichEditorComponent);
    await fixture.whenStable();
    const http = TestBed.inject(HttpTestingController);
    drop(fixture.componentInstance, 10);
    const running = http.match('/api/uploads');
    fixture.destroy();

    expect(running.every((r) => r.cancelled)).toBe(true);
    expect(http.match(() => true).filter((r) => !r.cancelled)).toEqual([]);
  });
});
