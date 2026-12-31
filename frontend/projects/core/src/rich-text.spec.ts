import { editorContent, renderRich } from './rich-text';

const onServer = (url: string) =>
  url.startsWith('/uploads/') ? `https://taskora.test${url}` : url;

const CONTENT =
  '<p><img src="/uploads/ab/plan.png" alt="plan"> <a href="/uploads/ab/devis.pdf">devis</a> ' +
  '<a href="https://exemple.com/uploads/x">ailleurs</a></p>';

function attributes(html: string) {
  const page = new DOMParser().parseFromString(html, 'text/html');
  return [...page.querySelectorAll('img, a')].map(
    (el) => el.getAttribute('src') ?? el.getAttribute('href'),
  );
}

describe('Texte riche : adresses des fichiers', () => {
  it('SC-MOB-012 — sans fonction d’adresse (web), adresses relatives inchangées', () => {
    expect(attributes(renderRich(CONTENT))).toEqual([
      '/uploads/ab/plan.png',
      '/uploads/ab/devis.pdf',
      'https://exemple.com/uploads/x',
    ]);
  });

  it('SC-MOB-012 — avec une fonction d’adresse (mobile), images et liens la suivent', () => {
    expect(attributes(renderRich(CONTENT, onServer))).toEqual([
      'https://taskora.test/uploads/ab/plan.png',
      'https://taskora.test/uploads/ab/devis.pdf',
      'https://exemple.com/uploads/x',
    ]);
  });

  it('SC-MOB-012 — la fonction ne vaut que pour cet appel, même s’il échoue', () => {
    const broken = () => {
      throw new Error('adresse impossible');
    };

    expect(() => renderRich(CONTENT, broken)).toThrow('adresse impossible');

    expect(attributes(renderRich(CONTENT))[0]).toBe('/uploads/ab/plan.png');
    expect(attributes(editorContent(CONTENT))[0]).toBe('/uploads/ab/plan.png');
  });

  it('SC-MOB-012 — l’assainissement s’applique avant : aucune adresse interdite n’atteint la fonction', () => {
    const seen: string[] = [];
    renderRich(
      '<p><a href="javascript:alert(1)">a</a><img src="data:text/html,x" onerror="alert(1)"></p>',
      (url) => {
        seen.push(url);
        return url;
      },
    );

    expect(seen.filter((url) => url.startsWith('javascript:'))).toEqual([]);
  });
});
