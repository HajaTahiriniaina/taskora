// Mot de passe perdu côté front (docs/specs/mise-en-production.md « Lot 1 », SC-PROD-108) :
// /reset-password#token=… par les vraies routes et la vraie barre d'adresse.
import { APP_BASE_HREF, BrowserPlatformLocation, PlatformLocation } from '@angular/common';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';

import { App } from '../../app';
import { appConfig } from '../../app.config';
import { routes } from '../../app.routes';
import { ToastService } from '../../core/toast.service';

const RESET = '/api/auth/password-reset';
const TOKEN = 'jeton-factice-illisible.signature-factice';
const EXPIRED = "Ce lien n'est plus valable. Demandez-en un nouveau.";
const FALLBACK = 'Impossible de changer le mot de passe pour le moment.';
const INCOMPLETE = 'Ce lien est incomplet. Demandez un nouveau lien à l’administrateur.';
const CHANGED = 'Mot de passe changé.';
const CONSOLE = ['debug', 'error', 'info', 'log', 'warn'] as const;
const SESSION_TOKEN = `h.${btoa(JSON.stringify({ exp: 4102444800 }))}.s`;
const SESSION_USER = JSON.stringify({
  avatarColor: '#6366f1',
  email: 'connecte@example.com',
  id: 3,
  name: 'Alex',
});

let fixture: ComponentFixture<App>;
let toast: { show: ReturnType<typeof vi.fn>; success: ReturnType<typeof vi.fn> };
let written: string[];
let logged: string[];

const root = () => fixture.nativeElement as HTMLElement;
const http = () => TestBed.inject(HttpTestingController);
const router = () => TestBed.inject(Router);
const text = () => (root().textContent ?? '').replace(/\s+/g, ' ');
const alertText = () => root().querySelector('[role="alert"]')?.textContent?.trim() ?? null;
const buttonByText = (label: string) =>
  Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === label);

function password(): HTMLInputElement {
  const found = Array.from(root().querySelectorAll('label')).find(
    (l) => l.textContent?.trim() === 'Nouveau mot de passe',
  );
  if (!found) throw new Error('libellé introuvable : Nouveau mot de passe');
  return root().querySelector<HTMLInputElement>(`#${found.htmlFor}`)!;
}

function submitButton(): HTMLButtonElement {
  // Pendant l'envoi le libellé peut laisser place à un indicateur : repli sur le bouton d'envoi.
  const found =
    buttonByText('Changer le mot de passe') ??
    root().querySelector<HTMLButtonElement>('form button:not([type="button"])');
  if (!found) throw new Error('bouton introuvable : Changer le mot de passe');
  return found;
}

async function settle() {
  for (let i = 0; i < 5; i++) {
    await new Promise((resolve) => setTimeout(resolve, 0));
    TestBed.tick();
  }
}

async function start(url: string, options: { loggedIn?: boolean } = {}) {
  if (options.loggedIn) {
    localStorage.setItem('taskora.token', SESSION_TOKEN);
    localStorage.setItem('taskora.user', SESSION_USER);
  }
  written = [];
  logged = [];
  const setItem = Storage.prototype.setItem;
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (this: Storage, k, v) {
    written.push(`${k}=${v}`);
    setItem.call(this, k, v);
  });
  for (const method of CONSOLE) {
    vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
      logged.push(args.map((a) => (a instanceof Error ? a.stack : JSON.stringify(a))).join(' '));
    });
  }
  toast = { show: vi.fn(), success: vi.fn() };
  // Absent de jsdom, utilisé par l'application connectée.
  vi.stubGlobal('matchMedia', () => ({
    addEventListener: () => undefined,
    matches: false,
    removeEventListener: () => undefined,
  }));
  window.history.replaceState(null, '', url);
  TestBed.configureTestingModule({
    providers: [
      ...appConfig.providers,
      provideHttpClientTesting(),
      { provide: APP_BASE_HREF, useValue: '/' },
      { provide: PlatformLocation, useClass: BrowserPlatformLocation },
      { provide: ToastService, useValue: toast },
    ],
  });
  fixture = TestBed.createComponent(App);
  router().initialNavigation();
  await settle();
}

async function type(value: string) {
  const input = password();
  input.value = value;
  input.dispatchEvent(new Event('input'));
  await settle();
}

async function submit(value = 'nouveau-mot-de-passe') {
  await type(value);
  submitButton().click();
  await settle();
  return http().expectOne(RESET);
}

function expectNoTrace() {
  const stored = JSON.stringify([{ ...localStorage }, { ...sessionStorage }, written]);
  expect(stored).not.toContain(TOKEN);
  expect(document.cookie).not.toContain(TOKEN);
  expect(logged.join('\n')).not.toContain(TOKEN);
  expect(JSON.stringify([toast.show.mock.calls, toast.success.mock.calls])).not.toContain(TOKEN);
}

beforeAll(async () => {
  for (const route of routes) await route.loadComponent?.();
});

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
});

afterEach(() => {
  try {
    http().match('/api/auth/config'); // requête des écrans voisins (/login), sans objet ici
    http().verify();
  } finally {
    // Le TestBed est partagé entre les fichiers : un échec ici ne doit pas contaminer la suite.
    TestBed.resetTestingModule();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
    localStorage.clear();
    sessionStorage.clear();
    window.history.replaceState(null, '', '/');
  }
});

describe('/reset-password', () => {
  it('SC-PROD-108 (front) — écran : titre, champ requis de 8 caractères, bouton désactivé si invalide, Afficher/Masquer', async () => {
    await start(`/reset-password#token=${TOKEN}`);

    expect(root().querySelector('h1')?.textContent?.trim()).toBe('Nouveau mot de passe');
    expect(password().type).toBe('password');
    expect(password().required).toBe(true);
    expect(password().getAttribute('minlength')).toBe('8');
    expect(password().getAttribute('autocomplete')).toBe('new-password');
    expect(submitButton().disabled, 'vide').toBe(true);
    await type('1234567');
    expect(submitButton().disabled, '7 caractères').toBe(true);
    await type('12345678');
    expect(submitButton().disabled, '8 caractères').toBe(false);

    root().querySelector<HTMLButtonElement>('button[aria-label="Afficher"]')!.click();
    await settle();
    expect(password().type).toBe('text');
    root().querySelector<HTMLButtonElement>('button[aria-label="Masquer"]')!.click();
    await settle();
    expect(password().type).toBe('password');
  });

  it('SC-PROD-108 (front) — le jeton quitte la barre d’adresse par remplacement, sans stockage ni journal', async () => {
    const push = vi.spyOn(window.history, 'pushState');
    const entries = window.history.length;
    await start(`/reset-password#token=${TOKEN}`);

    const req = await submit();
    expect(req.request.body, 'jeton lu et gardé en mémoire').toEqual({
      password: 'nouveau-mot-de-passe',
      token: TOKEN,
    });
    expect(window.location.pathname).toBe('/reset-password');
    expect(window.location.href).not.toContain(TOKEN);
    expect(window.location.hash).toBe('');
    expect(JSON.stringify(window.history.state)).not.toContain(TOKEN);
    expect(router().url).toBe('/reset-password');
    expect(window.history.length).toBe(entries);
    expect(JSON.stringify(push.mock.calls)).not.toContain(TOKEN);
    req.flush({ error: EXPIRED }, { status: 400, statusText: 'Bad Request' });
    await settle();
    expectNoTrace();
  });

  it('SC-PROD-108 (front) — 204 : POST, bouton désactivé pendant l’envoi, retour à /login avec « Mot de passe changé. »', async () => {
    await start(`/reset-password#token=${TOKEN}`);

    const req = await submit();
    expect(req.request.method).toBe('POST');
    expect(submitButton().disabled, 'envoi en cours').toBe(true);
    req.flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(() => expect(router().url).toBe('/login'));
    await settle();

    const toasts = [
      ...toast.success.mock.calls.map((call) => call[0]),
      ...toast.show.mock.calls.filter((call) => call[1] === 'success').map((call) => call[0]),
    ];
    expect(toasts.includes(CHANGED) || text().includes(CHANGED), 'message de succès').toBe(true);
    expect(localStorage.getItem('taskora.token'), 'aucune session ouverte').toBeNull();
    expectNoTrace();
  });

  it('SC-PROD-108 (front) — erreur : message du serveur annoncé ou repli, focus au champ, nouvel essai', async () => {
    await start(`/reset-password#token=${TOKEN}`);

    const refused = await submit();
    refused.flush({ error: EXPIRED }, { status: 400, statusText: 'Bad Request' });
    await settle();
    expect(alertText()).toBe(EXPIRED);
    expect(document.activeElement).toBe(password());

    const failed = await submit('un-autre-mot-de-passe');
    expect(failed.request.body).toEqual({ password: 'un-autre-mot-de-passe', token: TOKEN });
    failed.flush(null, { status: 500, statusText: 'Internal Server Error' });
    await settle();
    expect(alertText()).toBe(FALLBACK);
    expect(router().url).toBe('/reset-password');
  });

  it.each([
    ['sans fragment', '/reset-password'],
    ['jeton vide', '/reset-password#token='],
  ])(
    'SC-PROD-108 (front) — lien incomplet (%s) : pas de formulaire, message et lien vers la connexion',
    async (_case, url) => {
      await start(url);

      expect(window.location.pathname).toBe('/reset-password');
      expect(text()).toContain(INCOMPLETE);
      expect(root().querySelector('input')).toBeNull();
      expect(root().querySelector('a[href="/login"]')).not.toBeNull();
      http().expectNone(RESET);
    },
  );

  it('SC-PROD-108 (front) — visiteur connecté : page ouverte, session intacte, même après un refus', async () => {
    await start(`/reset-password#token=${TOKEN}`, { loggedIn: true });

    expect(router().url).toBe('/reset-password');
    const req = await submit();
    expect(req.request.headers.has('Authorization')).toBe(false);
    req.flush({ error: EXPIRED }, { status: 400, statusText: 'Bad Request' });
    await settle();
    expect(alertText()).toBe(EXPIRED);
    expect(window.location.hash).toBe('');
    expect(localStorage.getItem('taskora.token')).toBe(SESSION_TOKEN);
    expect(localStorage.getItem('taskora.user')).toBe(SESSION_USER);
    expectNoTrace();
  });
});

describe('/reset-password : autre lien et visiteur connecté', () => {
  beforeAll(async () => {
    // /boards est chargé d'avance : l'arrivée après le 204 est alors immédiate.
    for (const route of routes) {
      for (const child of route.children ?? []) await child.loadComponent?.();
    }
  });

  it('SC-PROD-108 (front) — lien B collé pendant l’envoi du lien A : envoi de A abandonné, formulaire de B utilisable aussitôt', async () => {
    const other = 'autre-jeton-factice.autre-signature-factice';
    await start(`/reset-password#token=${TOKEN}`);
    const pending = await submit();

    window.location.hash = `token=${other}`;
    await vi.waitFor(() => expect(window.location.hash).toBe(''));
    await settle();

    // Désabonnée : la réponse de A ne peut plus donner ni erreur, ni message, ni navigation.
    expect(pending.cancelled, 'requête de A abandonnée').toBe(true);
    expect(root().querySelector('.spinner'), 'plus d’état d’envoi').toBeNull();
    expect(alertText()).toBeNull();
    expect(toast.success).not.toHaveBeenCalled();
    expect(router().url).toBe('/reset-password');

    const req = await submit('un-autre-mot-de-passe');
    expect(req.request.body).toEqual({ password: 'un-autre-mot-de-passe', token: other });
    req.flush({ error: EXPIRED }, { status: 400, statusText: 'Bad Request' });
    await settle();
    expect(alertText()).toBe(EXPIRED);
  });

  it('SC-PROD-108 (front) — visiteur connecté, 204 : session inchangée, « Mot de passe changé. », arrivée sur /boards', async () => {
    await start(`/reset-password#token=${TOKEN}`, { loggedIn: true });

    const req = await submit();
    req.flush(null, { status: 204, statusText: 'No Content' });
    // /login est refusé par guestGuard à un visiteur connecté, qui arrive sur ses tableaux.
    await vi.waitFor(() => expect(router().url).toBe('/boards'));
    await settle();
    http().match(() => true); // requêtes de l'application connectée

    expect(toast.success).toHaveBeenCalledWith(CHANGED);
    expect(localStorage.getItem('taskora.token')).toBe(SESSION_TOKEN);
    expect(localStorage.getItem('taskora.user')).toBe(SESSION_USER);
    expectNoTrace();
  });
});
