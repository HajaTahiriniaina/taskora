import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { TimeoutError } from 'rxjs';

import { loginErrorMessage } from './login-error';

const error = (status: number, body: unknown = null, headers: Record<string, string> = {}) =>
  new HttpErrorResponse({ error: body, headers: new HttpHeaders(headers), status });

const TOO_MANY = 'Trop de tentatives de connexion.';
const UNAVAILABLE = 'Le service est momentanément indisponible. Réessayez plus tard.';
const UNREACHABLE = 'Serveur injoignable. Vérifiez la connexion, puis réessayez.';

describe('loginErrorMessage', () => {
  it('SC-MOB-006 401 : identifiants incorrects', () => {
    expect(loginErrorMessage(error(401, { code: 401, message: 'Invalid credentials.' }))).toBe(
      'E-mail ou mot de passe incorrect.',
    );
  });

  it.each([
    ['1', '1 minute'],
    ['59', '1 minute'],
    ['60', '1 minute'],
    ['61', '2 minutes'],
    ['900', '15 minutes'],
  ])('SC-MOB-006 429, Retry-After %s secondes : %s', (seconds, delay) => {
    expect(loginErrorMessage(error(429, null, { 'Retry-After': seconds }))).toBe(
      `${TOO_MANY} Réessayez dans ${delay}.`,
    );
  });

  it.each([undefined, '', '0', '-30', 'bientôt', 'Wed, 21 Oct 2026 07:28:00 GMT'])(
    'SC-MOB-006 429 sans Retry-After valable (%s) : réessayer plus tard',
    (value) => {
      const headers: Record<string, string> = value === undefined ? {} : { 'Retry-After': value };

      expect(loginErrorMessage(error(429, null, headers))).toBe(`${TOO_MANY} Réessayez plus tard.`);
    },
  );

  it('SC-MOB-006 statut 0 : serveur injoignable', () => {
    expect(loginErrorMessage(error(0, new ProgressEvent('error')))).toBe(UNREACHABLE);
  });

  it('SC-MOB-006 délai dépassé : serveur injoignable', () => {
    expect(loginErrorMessage(new TimeoutError())).toBe(UNREACHABLE);
  });

  it.each([502, 503, 504])('SC-MOB-006 %i : service indisponible', (status) => {
    expect(loginErrorMessage(error(status, { error: 'Erreur interne du serveur.' }))).toBe(
      UNAVAILABLE,
    );
  });

  it('SC-MOB-006 400 : message français du serveur', () => {
    const message = 'Le champ "email" est obligatoire.';

    expect(loginErrorMessage(error(400, { error: message }))).toBe(message);
  });

  it.each<[string, unknown]>([
    ['400 au corps vide (gateway)', error(400)],
    ['500', error(500, { error: 'Erreur interne du serveur.' })],
    ['404', error(404, { error: 'Ressource introuvable.' })],
    ['erreur inconnue', new Error('TypeError: x is undefined')],
    ['rien', undefined],
  ])('SC-MOB-006 %s : message générique, sans détail technique', (_, cause) => {
    expect(loginErrorMessage(cause)).toBe('Une erreur est survenue.');
  });
});
