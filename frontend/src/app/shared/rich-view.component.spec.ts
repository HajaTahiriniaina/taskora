import { TestBed } from '@angular/core/testing';

import corpus from '../../../../services/board-service/src/test/resources/rich-text-corpus/inputs.json';
import { RichViewComponent } from './rich-view.component';

// Affichage d'un contenu riche (docs/specs/comments-mentions.md, SC-COMMENT-005 et 011). Le corpus
// est celui du back (lu tel quel) ; les entrées sont rendues BRUTES, comme un contenu hérité que le
// serveur stocke sans le nettoyer. Dans `style`, seules restent les déclarations gardées par le
// serveur (RichText.java, board-service), `var(--nom)` sans repli compris.

const CASES = (corpus as { cases: { id: string; input?: null | string; scenarios?: string[] }[] })
  .cases;
const VECTORS = CASES.filter((c) => c.scenarios?.includes('SC-COMMENT-005') && c.input).map(
  (c) => [c.id, c.input!] as const,
);

const FORBIDDEN = 'script,iframe,svg,math,object,embed,style,form,button,textarea,select,meta,base';

const COLOR = String.raw`(?:#[0-9a-f]{3,8}|rgba?\([\d\s,.%]+\)|var\(--[a-z0-9-]+\)|[a-z]+)`;
const ALLOWED_DECLARATION = new RegExp(
  String.raw`^\s*(?:(?:color|background-color)\s*:\s*${COLOR}|text-align\s*:\s*(?:left|right|center|justify))\s*$`,
  'i',
);
/** `data-color` : l'extension Highlight de l'éditeur le recopie dans `style`. */
const ALLOWED_COLOR = new RegExp(String.raw`^\s*${COLOR}\s*$`, 'i');

/** Valeur d'attribut de mise en forme que le serveur (ou l'éditeur) ne produit pas. */
function unsafeFormatting(name: string, value: string): boolean {
  if (name === 'background') return true; // table, td… : charge une image
  if (name === 'data-color') return !ALLOWED_COLOR.test(value);
  if (name !== 'style') return false;
  return value.split(';').some((d) => d.trim() !== '' && !ALLOWED_DECLARATION.test(d));
}

/** Déclarations telles que le navigateur les lit (les couleurs y sont normalisées). */
function declarations(element: HTMLElement): [string, string][] {
  return Array.from(element.style, (p) => [p, element.style.getPropertyValue(p)]);
}

function expected(style: string): [string, string][] {
  const probe = document.createElement('p');
  probe.setAttribute('style', style);
  return declarations(probe);
}

async function render(content: string): Promise<HTMLElement> {
  const fixture = TestBed.createComponent(RichViewComponent);
  fixture.componentRef.setInput('content', content);
  await fixture.whenStable();
  return (fixture.nativeElement as HTMLElement).querySelector('.rich')!;
}

/** Ce qui ne doit jamais se trouver dans le DOM affiché. */
function violations(root: HTMLElement): string[] {
  const found = Array.from(root.querySelectorAll(FORBIDDEN), (e) => `<${e.localName}>`);
  for (const element of Array.from(root.querySelectorAll('*'))) {
    for (const { name, value } of Array.from(element.attributes)) {
      // Espaces et caractères de contrôle retirés : le navigateur les ignore dans un schéma d'URL.
      const compact = Array.from(value)
        .filter((c) => c > ' ')
        .join('')
        .toLowerCase();
      // `data:` reste permis comme source d'image (une image n'exécute rien), jamais ailleurs.
      const image = element.localName === 'img' && name === 'src';
      if (name.startsWith('on') || /^(javascript|vbscript):/.test(compact))
        found.push(`${element.localName}[${name}]`);
      else if (compact.startsWith('data:') && !image) found.push(`${element.localName}[${name}]`);
      else if (unsafeFormatting(name, value))
        found.push(`${element.localName}[${name}="${value}"]`);
    }
  }
  return found;
}

describe('RichViewComponent — nettoyage XSS à l’affichage', () => {
  it('SC-COMMENT-005 — le corpus partagé contient les vecteurs de la spécification', () => {
    expect(VECTORS.map(([id]) => id)).toEqual(
      expect.arrayContaining(['xss-01', 'xss-02', 'xss-03', 'xss-04', 'xss-05']),
    );
    expect(VECTORS.length).toBeGreaterThanOrEqual(35);
  });

  it.each(VECTORS)(
    'SC-COMMENT-005 — %s : ni balise active, ni gestionnaire, ni URL exécutable',
    async (_id, input) => {
      expect(violations(await render(input))).toEqual([]);
    },
  );

  it('SC-COMMENT-005 — témoin : un contenu sûr reste affiché, liens ouverts hors de la page', async () => {
    const root = await render(
      '<p><a href="https://exemple.test/x" onclick="alert(1)">lien</a> <strong>gras</strong></p>',
    );

    const link = root.querySelector('a')!;
    expect(link.getAttribute('href')).toBe('https://exemple.test/x');
    expect(link.getAttribute('rel')).toBe('noopener noreferrer');
    expect(link.getAttribute('target')).toBe('_blank');
    expect(root.querySelector('strong')?.textContent).toBe('gras');
  });
});

describe('RichViewComponent — mise en forme à l’affichage', () => {
  // [cas, contenu brut, élément visé, déclarations qui doivent rester ('' : plus d'attribut style)]
  it.each([
    ['url()', '<p style="background:url(//evil.test/a)">x</p>', 'p', ''],
    [
      'url() écrit avec un échappement CSS',
      String.raw`<p style="background-image:u\72l(//evil.test/a); color: #dc2626">x</p>`,
      'p',
      'color: #dc2626',
    ],
    [
      'url() écrit avec une entité HTML',
      '<p style="background:&#117;rl(//evil.test/a)">x</p>',
      'p',
      '',
    ],
    [
      'commentaire CSS dans url()',
      '<p style="background-image:u/**/rl(//evil.test/a); color: red">x</p>',
      'p',
      'color: red',
    ],
    [
      'commentaire CSS avant la propriété',
      '<p style="/**/background:url(//evil.test/a); text-align: center">x</p>',
      'p',
      'text-align: center',
    ],
    [
      'majuscules',
      '<p style="BACKGROUND-IMAGE:URL(//evil.test/a); COLOR: #ABCDEF; Text-Align: CENTER">x</p>',
      'p',
      'color: #abcdef; text-align: center',
    ],
    [
      'image-set()',
      `<p style="background-image:image-set('//evil.test/a.png' 1x); color: rgb(1, 2, 3)">x</p>`,
      'p',
      'color: rgb(1, 2, 3)',
    ],
    [
      '@import',
      '<p style="@import url(//evil.test/a.css); color: inherit">x</p>',
      'p',
      'color: inherit',
    ],
    [
      'variable CSS déclarée puis utilisée',
      '<p style="--x:url(//evil.test/a); background-image: var(--x); color: rgba(1, 2, 3, 0.5)">x</p>',
      'p',
      'color: rgba(1, 2, 3, 0.5)',
    ],
    [
      'var() avec une adresse en repli',
      '<p style="background-color: var(--x, url(//evil.test/a)); text-align: right">x</p>',
      'p',
      'text-align: right',
    ],
    [
      'var() seul, comme le serveur : color',
      '<p style="color: var(--marque)">x</p>',
      'p',
      'color: var(--marque)',
    ],
    [
      'var() seul, comme le serveur : background-color',
      '<p><mark style="background-color: var(--marque-2)">x</mark></p>',
      'mark',
      'background-color: var(--marque-2)',
    ],
    [
      'position et dimensions',
      '<p style="position:fixed; top:0; width:100%; height:100%; z-index:99; text-align: justify">x</p>',
      'p',
      'text-align: justify',
    ],
    [
      'adresse à la place d’une couleur',
      '<p style="color: url(//evil.test/a); background-color: rgb(url(//evil.test/b)); text-align: left">x</p>',
      'p',
      'text-align: left',
    ],
    [
      'img',
      '<img src="/uploads/a.png" alt="a" style="width:100%; background:url(//evil.test/a)">',
      'img',
      '',
    ],
    [
      'span',
      '<p><span style="color: #2563eb; background: url(//evil.test/a)">x</span></p>',
      'span',
      'color: #2563eb',
    ],
    [
      'table',
      '<table style="background-image:url(//evil.test/a)"><tbody><tr><td>x</td></tr></tbody></table>',
      'table',
      '',
    ],
    [
      'td',
      '<table><tbody><tr><td style="position:absolute; background-color: #fef08a">x</td></tr></tbody></table>',
      'td',
      'background-color: #fef08a',
    ],
    [
      'Markdown hérité avec HTML en ligne',
      'Texte **gras** <span style="background:url(//evil.test/a); color: red">x</span>',
      'span',
      'color: red',
    ],
  ])('SC-COMMENT-005 — style, %s', async (_case, input, selector, kept) => {
    const root = await render(input);
    const element = root.querySelector<HTMLElement>(selector)!;

    expect(element, 'le contenu reste affiché').not.toBeNull();
    expect(violations(root)).toEqual([]);
    expect(declarations(element)).toEqual(expected(kept));
    expect(element.hasAttribute('style')).toBe(kept !== '');
  });

  it('SC-COMMENT-005 — attribut background retiré (table, td, th)', async () => {
    const root = await render(
      '<table background="//evil.test/a.png"><tbody><tr><th background="//evil.test/b.png">t</th>' +
        '<td background="https://evil.test/c.png">d</td></tr></tbody></table>',
    );

    expect(root.querySelectorAll('[background]')).toHaveLength(0);
    expect(root.querySelector('th')?.textContent).toBe('t');
    expect(root.querySelector('td')?.textContent).toBe('d');
  });

  it.each([
    'red;background-image:url(//evil.test/p)',
    'url(//evil.test/p)',
    '#fef08a; position: fixed',
    'var(--x, url(//evil.test/p))',
  ])('SC-COMMENT-005 — data-color invalide retiré : %s', async (color) => {
    const root = await render(`<p><mark data-color="${color}">x</mark></p>`);
    const mark = root.querySelector('mark')!;

    expect(mark.textContent).toBe('x');
    expect(mark.hasAttribute('data-color')).toBe(false);
  });

  it.each(['#fef08a', '#abc', 'rgb(254, 240, 138)', 'yellow', 'var(--x)'])(
    'SC-COMMENT-005 — témoin : data-color valide gardé : %s',
    async (color) => {
      const root = await render(`<p><mark data-color="${color}">x</mark></p>`);

      expect(root.querySelector('mark')!.getAttribute('data-color')).toBe(color);
    },
  );

  it.each([
    ['couleur du texte', '<p><span style="color: #dc2626">x</span></p>', 'span'],
    [
      'surlignage de l’éditeur',
      '<p><mark data-color="#fef08a" style="background-color: #fef08a; color: inherit">x</mark></p>',
      'mark',
    ],
    ['fond transparent', '<p><span style="background-color: transparent">x</span></p>', 'span'],
    ['alignement à gauche', '<p style="text-align: left">x</p>', 'p'],
    ['alignement centré', '<h2 style="text-align: center">x</h2>', 'h2'],
    ['alignement à droite', '<p style="text-align: right">x</p>', 'p'],
    ['texte justifié', '<p style="text-align: justify">x</p>', 'p'],
  ])('SC-COMMENT-005 — témoin : mise en forme gardée, %s', async (_case, input, selector) => {
    const source = document.createElement('div');
    source.innerHTML = input;
    const wanted = source.querySelector<HTMLElement>(selector)!;

    const element = (await render(input)).querySelector<HTMLElement>(selector)!;

    expect(declarations(element)).toEqual(declarations(wanted));
    expect(element.getAttribute('data-color')).toBe(wanted.getAttribute('data-color'));
  });
});

describe('RichViewComponent — attributs de mise en forme à l’affichage', () => {
  it('SC-COMMENT-005 — liste numérotée : le numéro de départ reste', async () => {
    const root = await render('<ol start="3"><li><p>trois</p></li></ol>');

    expect(root.querySelector('ol')?.getAttribute('start')).toBe('3');
  });

  it('SC-COMMENT-005 — image : la largeur et la hauteur restent', async () => {
    const root = await render(
      '<img src="/uploads/ab/cd.png" alt="plan.png" width="320" height="200">',
    );

    const image = root.querySelector('img');
    expect(image?.getAttribute('src')).toBe('/uploads/ab/cd.png');
    expect(image?.getAttribute('width')).toBe('320');
    expect(image?.getAttribute('height')).toBe('200');
  });
});

describe('RichViewComponent — contenu hérité en Markdown', () => {
  it('SC-COMMENT-011 — une description Markdown s’affiche mise en forme', async () => {
    const root = await render(
      [
        '# Titre',
        '',
        'Texte **gras** et *italique*',
        'à la ligne',
        '',
        '- un',
        '- deux',
        '',
        '[site](https://exemple.test) et `code`',
      ].join('\n'),
    );

    expect(root.querySelector('h1')?.textContent).toBe('Titre');
    expect(root.querySelector('strong')?.textContent).toBe('gras');
    expect(root.querySelector('em')?.textContent).toBe('italique');
    expect(root.querySelector('p br'), 'retour à la ligne conservé').not.toBeNull();
    expect(Array.from(root.querySelectorAll('ul li'), (li) => li.textContent)).toEqual([
      'un',
      'deux',
    ]);
    expect(root.querySelector('a')?.getAttribute('href')).toBe('https://exemple.test');
    expect(root.querySelector('code')?.textContent).toBe('code');
    expect(root.textContent).not.toMatch(/\*\*|^#|\]\(/);
  });
});
