import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { LegalInfo, LegalInfoService } from './legal-info.service';
import { ToastService } from './toast.service';

// Lot 6 (docs/specs/mise-en-production.md) : GET /legal.json. Valeurs toutes fictives.

const EMPTY: LegalInfo = {
  backupRetention: null,
  contactEmail: null,
  dataCountry: null,
  editorAddress: null,
  editorName: null,
  hostAddress: null,
  hostContact: null,
  hostName: null,
  legalBasis: null,
  logRetention: null,
  publicationDirector: null,
  requestDelay: null,
  supervisoryAuthority: null,
};

const FULL: LegalInfo = {
  backupRetention: 'Sauvegardes : durée fictive',
  contactEmail: 'contact@exemple.invalid',
  dataCountry: 'Pays fictif',
  editorAddress: '1 rue Fictive\n00000 Villefictive',
  editorName: 'Éditeur Fictif',
  hostAddress: '2 rue Inventée',
  hostContact: 'hebergeur@exemple.invalid',
  hostName: 'Hébergeur Fictif',
  legalBasis: 'Base légale fictive',
  logRetention: 'Journaux : durée fictive',
  publicationDirector: 'Direction Fictive',
  requestDelay: 'Délai fictif',
  supervisoryAuthority: 'Autorité fictive',
};

/** Jeton de test non expiré, à signature factice. */
function fakeToken(): string {
  const encode = (value: object) => btoa(JSON.stringify(value));
  return [encode({ alg: 'none' }), encode({ exp: Date.now() / 1000 + 3600 }), 'factice'].join('.');
}

function setup() {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
    ],
  });
  const toast = vi.spyOn(TestBed.inject(ToastService), 'show').mockImplementation(() => undefined);
  const logout = vi
    .spyOn(TestBed.inject(AuthService), 'logout')
    .mockImplementation(() => undefined);
  const values: LegalInfo[] = [];
  const errors: unknown[] = [];
  TestBed.inject(LegalInfoService)
    .load()
    .subscribe({ error: (e: unknown) => errors.push(e), next: (v) => values.push(v) });
  return { errors, http: TestBed.inject(HttpTestingController), logout, toast, values };
}

/** Réponse de /legal.json (texte brut), puis les valeurs et erreurs émises. */
function answer(body: string, status = 200) {
  const ctx = setup();
  ctx.http.expectOne('/legal.json').flush(body, { status, statusText: `statut ${status}` });
  return ctx;
}

describe('LegalInfoService', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it('SC-PROD-602 — GET /legal.json, réponse lue en texte ; les 13 champs rendus tels quels', () => {
    const { errors, http, values } = setup();

    const request = http.expectOne('/legal.json');
    expect(request.request.method).toBe('GET');
    expect(request.request.responseType).toBe('text');
    request.flush(JSON.stringify(FULL));

    expect(values).toEqual([FULL]);
    expect(errors).toEqual([]);
    http.verify();
  });

  it('SC-PROD-602 — connecté : aucun en-tête Authorization sur /legal.json', () => {
    localStorage.setItem('taskora.token', fakeToken());
    const { http } = setup();

    const request = http.expectOne('/legal.json');
    expect(request.request.headers.has('Authorization')).toBe(false);
    request.flush(JSON.stringify(FULL));
  });

  it('SC-PROD-602 — 401 en session : 13 champs null, aucun toast, aucune déconnexion', () => {
    const token = fakeToken();
    localStorage.setItem('taskora.token', token);
    const { errors, logout, toast, values } = answer('{"error":"Non autorisé."}', 401);

    expect(values).toEqual([EMPTY]);
    expect(errors).toEqual([]);
    expect(toast).not.toHaveBeenCalled();
    expect(logout).not.toHaveBeenCalled();
    expect(localStorage.getItem('taskora.token')).toBe(token);
  });

  it.each([404, 500])(
    'SC-PROD-602 — statut %i : 13 champs null, sans erreur émise ni toast',
    (status) => {
      // Corps complet : seul le statut doit décider.
      const { errors, toast, values } = answer(JSON.stringify(FULL), status);

      expect(values).toEqual([EMPTY]);
      expect(errors).toEqual([]);
      expect(toast).not.toHaveBeenCalled();
    },
  );

  it('SC-PROD-602 — erreur réseau : 13 champs null, sans erreur émise ni toast', () => {
    const { errors, http, toast, values } = setup();

    http.expectOne('/legal.json').error(new ProgressEvent('error'));

    expect(values).toEqual([EMPTY]);
    expect(errors).toEqual([]);
    expect(toast).not.toHaveBeenCalled();
  });

  it.each([
    ['index.html en 200', '<!doctype html><html lang="fr"><body><tk-root></tk-root></body></html>'],
    ['JSON invalide', '{"editorName":"Éditeur Fictif",'],
    ['corps vide', ''],
    ['tableau', '[{"editorName":"Éditeur Fictif"}]'],
    ['null', 'null'],
    ['nombre', '42'],
    ['booléen', 'true'],
    ['chaîne', '"Éditeur Fictif"'],
    ['objet vide', '{}'],
  ])('SC-PROD-602 — %s : 13 champs null, sans erreur émise', (_label, body) => {
    const { errors, values } = answer(body);

    expect(values).toEqual([EMPTY]);
    expect(errors).toEqual([]);
  });

  it.each([
    ['absent', undefined],
    ['nombre', 12],
    ['booléen', true],
    ['null', null],
    ['objet', { nom: 'Fictif' }],
    ['tableau', ['Fictif']],
    ['vide', ''],
    ["fait d'espaces", ' \t\n '],
  ])('SC-PROD-602 — champ %s : null pour ce champ seul, les autres gardés', (_label, value) => {
    for (const key of Object.keys(FULL) as (keyof LegalInfo)[]) {
      TestBed.resetTestingModule();
      const { values } = answer(JSON.stringify({ ...FULL, [key]: value }));

      expect(values, key).toEqual([{ ...FULL, [key]: null }]);
    }
  });

  it('SC-PROD-602 — espaces de bord retirés (retours à la ligne internes gardés), clés inconnues ignorées', () => {
    const padded = Object.fromEntries(Object.entries(FULL).map(([k, v]) => [k, `  \n${v}\t `]));
    const { values } = answer(JSON.stringify({ ...padded, inconnue: 'ignorée' }));

    expect(values).toEqual([FULL]);
    expect(Object.keys(values[0] ?? {}).sort()).toEqual(Object.keys(FULL).sort());
  });

  it('SC-PROD-602 — nonProfessionalEditor à true : gardé, les 13 champs inchangés', () => {
    const { values } = answer(JSON.stringify({ ...FULL, nonProfessionalEditor: true }));

    expect(values).toEqual([{ ...FULL, nonProfessionalEditor: true }]);
  });

  it.each([
    ['false', false],
    ['la chaîne « true »', 'true'],
    ['1', 1],
    ['null', null],
    ['un objet', {}],
  ])('SC-PROD-602 — nonProfessionalEditor à %s : ignoré', (_label, value) => {
    const { values } = answer(JSON.stringify({ ...FULL, nonProfessionalEditor: value }));

    expect(values).toEqual([FULL]);
  });
});
