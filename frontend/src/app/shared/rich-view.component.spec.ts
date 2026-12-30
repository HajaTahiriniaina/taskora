import { TestBed } from '@angular/core/testing';

import corpus from '../../../../services/board-service/src/test/resources/rich-text-corpus/inputs.json';
import { RichViewComponent } from './rich-view.component';

// Affichage d'un contenu riche (docs/specs/comments-mentions.md, SC-COMMENT-005 et 011). Le corpus
// est celui du back (lu tel quel) ; les entrées sont rendues BRUTES, comme un contenu hérité que le
// serveur stocke sans le nettoyer. `url(` dans un attribut style n'est pas vérifié ici : écart
// signalé (le rendu le conserve), en attente de correction.

const CASES = (corpus as { cases: { id: string; input?: null | string; scenarios?: string[] }[] })
  .cases;
const VECTORS = CASES.filter((c) => c.scenarios?.includes('SC-COMMENT-005') && c.input).map(
  (c) => [c.id, c.input!] as const,
);

const FORBIDDEN = 'script,iframe,svg,math,object,embed,style,form,button,textarea,select,meta,base';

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
