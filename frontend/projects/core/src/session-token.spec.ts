import { HttpRequest } from '@angular/common/http';

import { tokenExpiry, withBearer } from './session-token';

const encode = (value: unknown) =>
  btoa(JSON.stringify(value)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const token = (payload: unknown) => ['en-tete-factice', encode(payload), 'signature'].join('.');

describe('Jeton de session', () => {
  it('SC-MOB-010 — échéance en millisecondes', () => {
    expect(tokenExpiry(token({ exp: 1_800_000_000 }))).toBe(1_800_000_000_000);
  });

  it('SC-MOB-010 — sans « exp » : NaN ; illisible : -Infinity', () => {
    expect(tokenExpiry(token({}))).toBeNaN();
    for (const unreadable of ['', 'pas-un-jeton', 'a.b.c', 'a.%%%.c']) {
      expect(tokenExpiry(unreadable), unreadable).toBe(-Infinity);
    }
  });

  it('SC-MOB-010 — en-tête Authorization ajouté à une copie, seulement avec un jeton', () => {
    const request = new HttpRequest('GET', '/api/me');

    expect(withBearer(request, 'abc').headers.get('Authorization')).toBe('Bearer abc');
    expect(request.headers.has('Authorization')).toBe(false);
    expect(withBearer(request, null)).toBe(request);
  });
});
