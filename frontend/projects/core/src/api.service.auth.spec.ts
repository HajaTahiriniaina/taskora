// Contrat du lot 1 (docs/specs/mise-en-production.md) : URL, méthode, corps et réponses.
import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ApiService } from './api.service';

describe('ApiService — inscription et mot de passe perdu', () => {
  let api: ApiService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(ApiService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  const wireBody = (body: unknown) => JSON.parse(body as string) as Record<string, unknown>;

  it('SC-PROD-109 — authConfig : GET /api/auth/config', () => {
    let received: unknown;
    api.authConfig().subscribe((config) => (received = config));

    const req = http.expectOne('/api/auth/config');
    expect(req.request.method).toBe('GET');
    req.flush({ registration: 'invitation' });
    expect(received).toEqual({ registration: 'invitation' });
  });

  it('SC-PROD-109 — register sans jeton : corps inchangé, sans clé inviteToken', () => {
    api.register('Camille', 'camille@example.com', 'motdepasse').subscribe();

    const req = http.expectOne('/api/auth/register');
    expect(req.request.method).toBe('POST');
    expect(wireBody(req.request.serializeBody())).toEqual({
      email: 'camille@example.com',
      name: 'Camille',
      password: 'motdepasse',
    });
    req.flush({});
  });

  it('SC-PROD-110 — register avec jeton : inviteToken brut dans le corps', () => {
    api.register('Camille', 'camille@example.com', 'motdepasse', 'charge.signature').subscribe();

    const req = http.expectOne('/api/auth/register');
    expect(wireBody(req.request.serializeBody())).toEqual({
      email: 'camille@example.com',
      inviteToken: 'charge.signature',
      name: 'Camille',
      password: 'motdepasse',
    });
    req.flush({});
  });

  it('SC-PROD-108 (front) — resetPassword : POST /api/auth/password-reset {token, password}, 204 puis 400 transmis', () => {
    const done = vi.fn();
    let status = 0;
    api.resetPassword('charge.signature', 'motdepasse').subscribe({ complete: done });
    const ok = http.expectOne('/api/auth/password-reset');
    expect(ok.request.method).toBe('POST');
    expect(ok.request.body).toEqual({ password: 'motdepasse', token: 'charge.signature' });
    ok.flush(null, { status: 204, statusText: 'No Content' });
    expect(done).toHaveBeenCalled();

    api
      .resetPassword('charge.signature', 'motdepasse')
      .subscribe({ error: (err: HttpErrorResponse) => (status = err.status) });
    http
      .expectOne('/api/auth/password-reset')
      .flush({ error: 'x' }, { status: 400, statusText: 'Bad Request' });
    expect(status).toBe(400);
  });

  it('SC-PROD-111 — addMember : la réponse « invité » porte signupToken', () => {
    let token: string | undefined;
    api
      .addMember(3, 'invite@example.com', 'member')
      .subscribe((response) => (token = response.signupToken));

    const req = http.expectOne('/api/boards/3/members');
    expect(req.request.body).toEqual({ email: 'invite@example.com', role: 'member' });
    req.flush({ signupToken: 'charge.signature', status: 'invited' });
    expect(token).toBe('charge.signature');
  });
});
