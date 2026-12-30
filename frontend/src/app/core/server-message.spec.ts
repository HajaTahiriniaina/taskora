import { HttpErrorResponse } from '@angular/common/http';

import { serverMessage } from './server-message';

// Message d'erreur du serveur affiché à l'utilisateur (retrait de Symfony, décision D3) : premier de
// `error`, puis `message`, du corps qui soit une chaîne non vide après trim, sinon le message par
// défaut. Partagé par l'intercepteur et la fenêtre d'import.

const DEFAULT = 'Une erreur est survenue.';
const UNUSABLE: [string, unknown][] = [
  ['objet', { code: 'x' }],
  ['nombre', 500],
  ['zéro', 0],
  ['tableau', ['Refusé.']],
  ['null', null],
  ['booléen true', true],
  ['booléen false', false],
  ['chaîne vide', ''],
  ['chaîne blanche', ' \t\n '],
  ['absent', undefined],
];

const failure = (body: unknown, status = 400) =>
  new HttpErrorResponse({ error: body, status, statusText: 'Refus', url: '/api/boards' });

describe('serverMessage', () => {
  it('SC-RETRAIT-010 — `error` du corps (404 de la gateway ou de nginx en legacy)', () => {
    expect(serverMessage(failure({ error: 'Ressource introuvable.' }, 404))).toBe(
      'Ressource introuvable.',
    );
  });

  it('SC-RETRAIT-012 — `error` du corps (413, borne de 2 Mio)', () => {
    expect(serverMessage(failure({ error: 'Corps de requête trop volumineux.' }, 413))).toBe(
      'Corps de requête trop volumineux.',
    );
  });

  it('SC-IDENT-025 — `message` quand `error` est absent', () => {
    expect(serverMessage(failure({ message: 'Compte indisponible.' }))).toBe(
      'Compte indisponible.',
    );
  });

  it('SC-IDENT-025 — `error` l’emporte sur `message`', () => {
    expect(serverMessage(failure({ error: 'Refusé.', message: 'Autre.' }))).toBe('Refusé.');
  });

  it.each(UNUSABLE)(
    'SC-IDENT-025 — `error` inutilisable (%s) : `message` valable repris',
    (_label, error) => {
      expect(serverMessage(failure({ error, message: 'Message valable.' }))).toBe(
        'Message valable.',
      );
    },
  );

  it.each(UNUSABLE)(
    'SC-IDENT-025 — `error` et `message` inutilisables (%s) : message par défaut',
    (_label, value) => {
      expect(serverMessage(failure({ error: value, message: value }))).toBe(DEFAULT);
    },
  );

  it.each<[string, unknown]>([
    ['corps absent', null],
    ['objet vide', {}],
    ['page HTML d’un proxy', '<html><body>502 Bad Gateway</body></html>'],
    ['texte brut', 'upstream timed out'],
    ['corps tableau', [{ error: 'Refusé.' }]],
    ['corps nombre', 42],
    ['JSON illisible', { error: new SyntaxError('Unexpected token'), text: '<html></html>' }],
    ['erreur réseau', new ProgressEvent('error')],
  ])('SC-IDENT-025 — %s : message par défaut, jamais le texte technique', (_label, body) => {
    expect(serverMessage(failure(body, 502))).toBe(DEFAULT);
  });

  it.each<[string, unknown]>([
    ['undefined', undefined],
    ['null', null],
    ['chaîne', 'échec'],
    ['exception', new Error('détail interne')],
  ])(
    'SC-IDENT-025 — erreur qui n’est pas une réponse HTTP (%s) : message par défaut',
    (_l, err) => {
      expect(serverMessage(err)).toBe(DEFAULT);
    },
  );
});
