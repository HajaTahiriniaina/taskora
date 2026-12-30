import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';

import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

const SESSION_TOAST = 'Votre session a expiré, reconnectez-vous.';
const DEFAULT_ERROR = 'Une erreur est survenue.';

// Jeton factice valide une heure, construit en mémoire (en-tête non JSON : rien qui
// ressemble à un JWT réel dans les rapports).
function fakeToken(): string {
  const encode = (value: object) =>
    btoa(JSON.stringify(value)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const exp = Math.floor(Date.now() / 1000) + 3600;
  return ['en-tete-factice', encode({ exp }), 'signature'].join('.');
}

function setup() {
  const token = fakeToken();
  localStorage.setItem('taskora.token', token);
  localStorage.setItem(
    'taskora.user',
    JSON.stringify({ avatarColor: '#6366f1', email: 'a@example.com', id: 1, name: 'A' }),
  );
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
  return {
    auth: TestBed.inject(AuthService),
    client: TestBed.inject(HttpClient),
    http: TestBed.inject(HttpTestingController),
    navigate,
    toast,
    token,
  };
}

describe('authInterceptor', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it('SC-IDENT-025 — 401 hors /auth/ : déconnexion, /login, toast de session', () => {
    const { auth, client, http, navigate, toast } = setup();
    let status = 0;
    client.get('/api/boards').subscribe({ error: (e) => (status = e.status) });
    http
      .expectOne('/api/boards')
      .flush(
        { code: 401, message: 'Invalid JWT Token' },
        { status: 401, statusText: 'Unauthorized' },
      );

    expect(status).toBe(401);
    expect(auth.token()).toBeNull();
    expect(localStorage.getItem('taskora.token')).toBeNull();
    expect(localStorage.getItem('taskora.user')).toBeNull();
    expect(navigate).toHaveBeenCalledWith('/login');
    expect(toast.show).toHaveBeenCalledWith(SESSION_TOAST, 'error');
    expect(toast.show).toHaveBeenCalledTimes(1);
    http.verify();
  });

  it('SC-IDENT-025 — 401 sur /api/auth/login : ni déconnexion ni toast', () => {
    const { auth, client, http, navigate, toast, token } = setup();
    let status = 0;
    client
      .post('/api/auth/login', { email: 'a@example.com', password: 'mauvais-mdp' })
      .subscribe({ error: (e) => (status = e.status) });
    http
      .expectOne('/api/auth/login')
      .flush(
        { code: 401, message: 'Invalid credentials.' },
        { status: 401, statusText: 'Unauthorized' },
      );

    expect(status).toBe(401);
    expect(auth.token()).toBe(token);
    expect(localStorage.getItem('taskora.token')).toBe(token);
    expect(navigate).not.toHaveBeenCalled();
    expect(toast.show).not.toHaveBeenCalled();
    http.verify();
  });

  it('SC-IDENT-025 — en-tête Authorization ajouté hors /auth/, jamais sur /auth/', () => {
    const { client, http, token } = setup();
    client.get('/api/boards').subscribe();
    client.get('/api/me').subscribe();
    client.post('/api/auth/login', {}).subscribe();
    client.post('/api/auth/register', {}).subscribe();

    for (const url of ['/api/boards', '/api/me']) {
      const req = http.expectOne(url);
      expect(req.request.headers.get('Authorization'), url).toBe(`Bearer ${token}`);
      req.flush({});
    }
    for (const url of ['/api/auth/login', '/api/auth/register']) {
      const req = http.expectOne(url);
      expect(req.request.headers.has('Authorization'), url).toBe(false);
      req.flush({});
    }
    http.verify();
  });

  it.each<[string, null | object | string, string]>([
    ['`error` textuel', { error: 'Accès refusé.' }, 'Accès refusé.'],
    ['`message` seul', { message: 'Compte indisponible.' }, 'Compte indisponible.'],
    ['`error` prioritaire', { error: 'Refusé.', message: 'Autre.' }, 'Refusé.'],
    ['`error` objet', { error: { code: 1 }, message: 'Valable.' }, 'Valable.'],
    ['`error` nombre', { error: 500, message: 'Valable.' }, 'Valable.'],
    ['`error` tableau', { error: ['a'], message: 'Valable.' }, 'Valable.'],
    ['`error` booléen', { error: true, message: 'Valable.' }, 'Valable.'],
    ['`error` null', { error: null, message: 'Valable.' }, 'Valable.'],
    ['`error` vide', { error: '', message: 'Valable.' }, 'Valable.'],
    ['`error` blanc', { error: '   ', message: 'Valable.' }, 'Valable.'],
    ['rien de textuel', { error: { code: 1 }, message: 12 }, DEFAULT_ERROR],
    ['chaînes blanches', { error: ' ', message: '\n' }, DEFAULT_ERROR],
    ['corps absent', null, DEFAULT_ERROR],
    ['corps non JSON', '<html>502</html>', DEFAULT_ERROR],
  ])('SC-IDENT-025 — toast d’erreur, %s', (_label, body, expected) => {
    const { client, http, toast } = setup();
    let status = 0;
    client.get('/api/boards').subscribe({ error: (e) => (status = e.status) });
    http.expectOne('/api/boards').flush(body, { status: 500, statusText: 'Refus' });

    expect(status, 'erreur toujours propagée').toBe(500);
    expect(toast.show).toHaveBeenCalledTimes(1);
    expect(toast.show).toHaveBeenCalledWith(expected, 'error');
    http.verify();
  });

  it('SC-IDENT-025 — erreur réseau : toast au message par défaut', () => {
    const { client, http, toast } = setup();
    client.get('/api/boards').subscribe({ error: () => undefined });
    http.expectOne('/api/boards').error(new ProgressEvent('error'));

    expect(toast.show).toHaveBeenCalledTimes(1);
    expect(toast.show).toHaveBeenCalledWith(DEFAULT_ERROR, 'error');
    http.verify();
  });

  it('SC-IDENT-025 — compteur de non lues (unread-count) : erreur propagée, aucun toast', () => {
    const { client, http, toast } = setup();
    let status = 0;
    client.get('/api/notifications/unread-count').subscribe({ error: (e) => (status = e.status) });
    http
      .expectOne('/api/notifications/unread-count')
      .flush({ error: 'Indisponible.' }, { status: 503, statusText: 'Service Unavailable' });

    expect(status).toBe(503);
    expect(toast.show).not.toHaveBeenCalled();
    http.verify();
  });

  it('SC-IDENT-025 — erreur d’un appel /auth/ autre que 401 : aucun toast', () => {
    const { client, http, toast } = setup();
    client.post('/api/auth/register', {}).subscribe({ error: () => undefined });
    http
      .expectOne('/api/auth/register')
      .flush({ error: 'E-mail déjà utilisé.' }, { status: 409, statusText: 'Conflict' });

    expect(toast.show).not.toHaveBeenCalled();
    http.verify();
  });
});
