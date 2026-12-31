// Lot 1 production (docs/specs/mise-en-production.md, SC-PROD-109, 110 et 112) : accueil, connexion
// et /register, par les vraies routes et la vraie barre d'adresse (window.location et history).
import { APP_BASE_HREF, BrowserPlatformLocation, PlatformLocation } from '@angular/common';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';

import vectors from '../../../../../docs/contracts/fixtures/signup-token/vectors.json';
import { base64url, inviteToken, signSegment } from '../../../../e2e/support/invite-token';
import { App } from '../../app';
import { appConfig } from '../../app.config';
import { routes } from '../../app.routes';
import { ToastService } from '../../core/toast.service';

const CONFIG = '/api/auth/config';
const REGISTER = '/api/auth/register';
const REFUSED =
  "L'inscription se fait sur invitation. Demandez un nouveau lien à la personne qui vous a invité.";
const ON_INVITATION = 'L’inscription se fait sur invitation.';
const FORGOTTEN = 'Mot de passe oublié ? Demandez un lien à l’administrateur.';
const CONSOLE = ['debug', 'error', 'info', 'log', 'warn'] as const;

/** Session ouverte factice : jeton au format JWT, non expiré. */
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

const root = () => fixture.nativeElement as HTMLElement;
const http = () => TestBed.inject(HttpTestingController);
const router = () => TestBed.inject(Router);
const text = () => (root().textContent ?? '').replace(/\s+/g, ' ');
const heading = () => root().querySelector('h1')?.textContent?.trim();
const registerLinks = () =>
  Array.from(root().querySelectorAll<HTMLAnchorElement>('a[href="/register"]'), (a) =>
    (a.textContent ?? '').trim(),
  );
const link = (label: string) =>
  Array.from(root().querySelectorAll('a')).find((a) => a.textContent?.trim() === label);
const alertText = () => root().querySelector('[role="alert"]')?.textContent?.trim() ?? null;

function field(label: string): HTMLInputElement {
  const found = Array.from(root().querySelectorAll('label')).find(
    (l) => l.textContent?.trim() === label,
  );
  if (!found) throw new Error(`libellé introuvable : ${label}`);
  return root().querySelector<HTMLInputElement>(`#${found.htmlFor}`)!;
}

function submitButton(): HTMLButtonElement {
  const found = Array.from(root().querySelectorAll('button')).find(
    (b) => b.textContent?.trim() === 'Créer mon compte',
  );
  if (!found) throw new Error('bouton introuvable : Créer mon compte');
  return found;
}

/** Laisse passer navigation et rendu sans attendre la stabilité (une requête peut rester ouverte). */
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
  const setItem = Storage.prototype.setItem;
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (this: Storage, k, v) {
    written.push(`${k}=${v}`);
    setItem.call(this, k, v);
  });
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

async function go(url: string) {
  await router().navigateByUrl(url);
  await settle();
}

async function answerConfig(registration: string) {
  http().expectOne(CONFIG).flush({ registration });
  await settle();
}

async function type(label: string, value: string) {
  const input = field(label);
  input.value = value;
  input.dispatchEvent(new Event('input'));
  await settle();
}

/** Remplit le formulaire (sans l'e-mail s'il est verrouillé), envoie et rend la requête. */
async function register(email?: string) {
  await type('Nom complet', 'Camille');
  if (email !== undefined) await type('Adresse e-mail', email);
  await type('Mot de passe', 'motdepasse');
  submitButton().click();
  await settle();
  return http().expectOne(REGISTER);
}

const wireBody = (req: { request: { serializeBody(): unknown } }) =>
  JSON.parse(req.request.serializeBody() as string) as Record<string, unknown>;

/** Le jeton n'est ni dans la barre d'adresse, ni dans l'historique, ni dans l'URL du routeur. */
function expectNoTokenInAddress(token: string) {
  expect(window.location.href).not.toContain(token);
  expect(window.location.hash).toBe('');
  expect(JSON.stringify(window.history.state)).not.toContain(token);
  expect(router().url).not.toContain(token);
  expect(router().url).not.toContain('invite');
}

/** Pose un nouveau fragment sans rechargement, comme un lien collé dans la barre d'adresse. */
async function paste(hash: string) {
  window.location.hash = hash;
}

beforeAll(async () => {
  // Composants des routes chargés d'avance : les navigations des tests sont alors immédiates.
  const load = async (list: typeof routes): Promise<void> => {
    for (const route of list) {
      await route.loadComponent?.();
      await load(route.children ?? []);
    }
  };
  await load(routes);
});

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
});

afterEach(() => {
  vi.useRealTimers();
  try {
    // La configuration est facultative avec un jeton : seule requête tolérée sans réponse.
    http().match(CONFIG);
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

describe('Accueil et connexion', () => {
  const OPEN_LANDING = ['Commencer gratuitement', 'Créer mon espace', 'Démarrer avec Taskora'];

  it('SC-PROD-109 — accueil, configuration en attente : pas encore de lien vers /register', async () => {
    await start('/');

    expect(heading()).toContain('enfin limpide');
    expect(registerLinks()).toEqual([]);
    expect(link('J’ai déjà un compte'), 'connexion toujours proposée').toBeDefined();
    http().expectOne(CONFIG);
  });

  it('SC-PROD-109 — accueil, mode public : les trois liens d’inscription, sans mention d’invitation', async () => {
    await start('/');
    await answerConfig('public');

    expect(registerLinks()).toEqual(OPEN_LANDING);
    expect(text()).toContain('30 secondes');
    expect(text()).not.toContain(ON_INVITATION);
  });

  it('SC-PROD-109 — accueil, mode invitation : aucun lien vers /register, inscription sur invitation expliquée, plus de promesse en 30 secondes', async () => {
    await start('/');
    await answerConfig('invitation');

    expect(registerLinks()).toEqual([]);
    expect(text()).toContain(ON_INVITATION);
    expect(text()).not.toContain('30 secondes');
    expect(link('J’ai déjà un compte')).toBeDefined();
  });

  it('SC-PROD-109 — connexion en attente puis public : lien « Créer un compte » après la réponse, mot de passe oublié expliqué', async () => {
    await start('/login');
    expect(heading()).toBe('Connexion');
    expect(registerLinks()).toEqual([]);
    expect(text()).toContain(FORGOTTEN);

    await answerConfig('public');
    expect(registerLinks()).toEqual(['Créer un compte']);
    expect(text()).toContain('Pas encore de compte ? Créer un compte');
    expect(text()).toContain(FORGOTTEN);
    expect(text()).not.toContain(ON_INVITATION);
  });

  it('SC-PROD-109 — connexion, mode invitation : aucun lien vers /register, invitation et mot de passe oublié expliqués', async () => {
    await start('/login');
    await answerConfig('invitation');

    expect(registerLinks()).toEqual([]);
    expect(text()).not.toContain('Créer un compte');
    expect(text()).toContain(ON_INVITATION);
    expect(text()).toContain(FORGOTTEN);
  });

  it('SC-PROD-109 — une seule requête de configuration réussie, partagée entre accueil, connexion et /register', async () => {
    await start('/');
    await answerConfig('invitation');

    await go('/login');
    http().expectNone(CONFIG);
    expect(text()).toContain(ON_INVITATION);

    await go('/register');
    http().expectNone(CONFIG);
    expect(heading()).toBe('Inscription sur invitation');
  });

  it('SC-PROD-112 — un échec de configuration n’est pas mis en cache : nouvelle requête à l’écran suivant', async () => {
    await start('/');
    http().expectOne(CONFIG).flush(null, { status: 503, statusText: 'Service Unavailable' });
    await settle();
    expect(registerLinks()).toEqual(OPEN_LANDING);

    await go('/login');
    await answerConfig('invitation');
    expect(registerLinks()).toEqual([]);
    expect(text()).toContain(ON_INVITATION);
  });

  it('SC-PROD-112 — échec de configuration : liens présents sur la connexion, aucun toast', async () => {
    await start('/login');
    http().expectOne(CONFIG).flush(null, { status: 500, statusText: 'Internal Server Error' });
    await settle();

    expect(registerLinks()).toEqual(['Créer un compte']);
    expect(toast.show).not.toHaveBeenCalled();
  });
});

describe('/register sans jeton', () => {
  it('SC-PROD-109 — en attente : état de chargement annoncé, ni formulaire ni explication', async () => {
    await start('/register');

    expect(root().querySelector('[role="status"]')).not.toBeNull();
    expect(root().querySelector('input')).toBeNull();
    expect(text()).not.toContain('sur invitation');
    http().expectOne(CONFIG);
  });

  it('SC-PROD-109 — mode invitation : pas de formulaire, titre, explication et lien « Se connecter »', async () => {
    await start('/register');
    await answerConfig('invitation');

    expect(heading()).toBe('Inscription sur invitation');
    expect(root().querySelector('input')).toBeNull();
    expect(text()).toContain('personne qui vous a invité');
    expect(text()).toContain('lien complet');
    expect(link('Se connecter')?.getAttribute('href')).toBe('/login');
  });

  it('SC-PROD-109 — mode public : formulaire d’aujourd’hui, corps d’inscription sans clé inviteToken', async () => {
    await start('/register');
    await answerConfig('public');
    expect(heading()).toBe('Créer un compte');
    expect(field('Adresse e-mail').readOnly).toBe(false);
    expect(text()).not.toContain('Adresse fixée par l’invitation.');

    const req = await register('camille@example.com');
    expect(wireBody(req)).toEqual({
      email: 'camille@example.com',
      name: 'Camille',
      password: 'motdepasse',
    });
    req.flush(null, { status: 500, statusText: 'Internal Server Error' });
  });

  it('SC-PROD-109 — #invite= vide : comme sans jeton (explication en mode invitation)', async () => {
    await start('/register#invite=');
    await answerConfig('invitation');

    expect(heading()).toBe('Inscription sur invitation');
    expect(root().querySelector('input')).toBeNull();
  });

  it('SC-PROD-112 — #invite= vide en mode public : formulaire libre, corps sans clé inviteToken', async () => {
    await start('/register#invite=');
    await answerConfig('public');

    const req = await register('camille@example.com');
    expect(Object.keys(wireBody(req)).sort()).toEqual(['email', 'name', 'password']);
    req.flush(null, { status: 500, statusText: 'Internal Server Error' });
  });

  it.each([
    ['erreur 500', 500, null],
    ['route absente 404', 404, null],
    ['réseau coupé', 0, null],
    ['valeur inconnue', 200, { registration: 'closed' }],
    ['réponse vide', 200, null],
  ])(
    'SC-PROD-112 — configuration (%s) : formulaire utilisable, le serveur tranche, aucun toast',
    async (_case, status, body) => {
      await start('/register');
      const config = http().expectOne(CONFIG);
      if (status === 0) config.error(new ProgressEvent('error'));
      else config.flush(body, { status, statusText: 'x' });
      await settle();

      const req = await register('camille@example.com');
      req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(alertText()).toBe(REFUSED);
      expect(toast.show).not.toHaveBeenCalled();
      expect(localStorage.getItem('taskora.token')).toBeNull();
    },
  );

  it('SC-PROD-112 — pas de réponse en 5 s : le chargement cède la place au formulaire', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    await start('/register');
    http().expectOne(CONFIG);

    await vi.advanceTimersByTimeAsync(4000);
    TestBed.tick();
    expect(root().querySelector('input'), 'encore en attente avant 5 s').toBeNull();
    expect(root().querySelector('[role="status"]')).not.toBeNull();

    await vi.advanceTimersByTimeAsync(1100);
    TestBed.tick();
    expect(field('Adresse e-mail').readOnly).toBe(false);
    expect(submitButton()).toBeDefined();
    expect(toast.show).not.toHaveBeenCalled();
  });

  it('SC-PROD-109 — visiteur connecté sans jeton : redirection vers /boards', async () => {
    await start('/register', { loggedIn: true });

    expect(router().url).toBe('/boards');
    http().match(() => true); // requêtes de l'application connectée
  });
});

describe('/register#invite=', () => {
  const EMAIL = 'camille@example.com';

  it('SC-PROD-110 — lien valide : formulaire sans attendre la configuration, e-mail prérempli en lecture seule avec son aide, jeton brut envoyé', async () => {
    const token = await inviteToken(EMAIL);
    await start(`/register#invite=${token}`);

    const email = field('Adresse e-mail');
    expect(email.value).toBe(EMAIL);
    expect(email.readOnly).toBe(true);
    expect(email.disabled).toBe(false);
    const hints = (email.getAttribute('aria-describedby') ?? '')
      .split(/\s+/)
      .map((id) => (id ? (root().querySelector(`#${id}`)?.textContent ?? '').trim() : ''));
    expect(hints).toContain('Adresse fixée par l’invitation.');

    const req = await register();
    expect(req.request.method).toBe('POST');
    expect(wireBody(req)).toEqual({
      email: EMAIL,
      inviteToken: token,
      name: 'Camille',
      password: 'motdepasse',
    });
    req.flush(
      { token: SESSION_TOKEN, user: JSON.parse(SESSION_USER) },
      { status: 201, statusText: 'Created' },
    );
    await vi.waitFor(() => expect(router().url).toBe('/boards'));
    expect(written.join('\n')).toContain(SESSION_TOKEN);
    expect(written.join('\n')).not.toContain(token);
    await settle();
    http().match(() => true);
  });

  it('SC-PROD-110 — mode invitation : le formulaire reste affiché après la réponse de configuration', async () => {
    const token = await inviteToken(EMAIL);
    await start(`/register#invite=${token}`);
    for (const config of http().match(CONFIG)) config.flush({ registration: 'invitation' });
    await settle();

    expect(heading()).toBe('Créer un compte');
    expect(field('Adresse e-mail').value).toBe(EMAIL);
  });

  it('SC-PROD-110 — adresse UTF-8 en base64url, refusée par la validation d’Angular : préremplie telle quelle et envoyable', async () => {
    const address = 'zoé???????@example.com';
    const token = await inviteToken(address);
    expect(token.split('.')[0], 'le cas couvre bien l’alphabet base64url').toMatch(/[-_]/);
    await start(`/register#invite=${token}`);

    expect(field('Adresse e-mail').value).toBe(address);
    await type('Nom complet', 'Zoé');
    await type('Mot de passe', 'motdepasse');
    expect(submitButton().disabled).toBe(false);
    submitButton().click();
    await settle();
    const req = http().expectOne(REGISTER);
    expect(wireBody(req)['email']).toBe(address);
    req.flush(null, { status: 500, statusText: 'Internal Server Error' });
  });

  it('SC-PROD-110 — jeton expiré : l’expiration n’est pas jugée par le front', async () => {
    const token = await inviteToken(EMAIL, { x: 1 });
    await start(`/register#invite=${token}`);

    expect(field('Adresse e-mail').value).toBe(EMAIL);
    expect(field('Adresse e-mail').readOnly).toBe(true);
  });

  it('SC-PROD-110 — le jeton quitte la barre d’adresse et l’historique par remplacement, et n’est ni stocké ni journalisé', async () => {
    const token = await inviteToken(EMAIL);
    const logged: string[] = [];
    for (const method of CONSOLE) {
      vi.spyOn(console, method).mockImplementation((...args: unknown[]) => {
        logged.push(args.map((a) => (a instanceof Error ? a.stack : JSON.stringify(a))).join(' '));
      });
    }
    const push = vi.spyOn(window.history, 'pushState');
    const entries = window.history.length;
    await start(`/register#invite=${token}`);

    // Le jeton a bien été lu avant de vérifier son absence.
    expect(field('Adresse e-mail').value).toBe(EMAIL);
    expectNoTokenInAddress(token);
    expect(window.location.pathname).toBe('/register');
    expect(window.history.length, 'entrée remplacée, pas ajoutée').toBe(entries);
    expect(JSON.stringify(push.mock.calls)).not.toContain(token);

    const req = await register();
    expect(wireBody(req)['inviteToken'], 'gardé en mémoire après le retrait').toBe(token);
    req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
    await settle();

    const stored = JSON.stringify([{ ...localStorage }, { ...sessionStorage }, written]);
    expect(stored).not.toContain(token);
    expect(document.cookie).not.toContain(token);
    expect(logged.join('\n')).not.toContain(token);
    expect(JSON.stringify([toast.show.mock.calls, toast.success.mock.calls])).not.toContain(token);
  });

  it('SC-PROD-110 — refus 403 : message du serveur annoncé, focus au mot de passe, nouvel essai avec le même jeton', async () => {
    const token = await inviteToken(EMAIL);
    await start(`/register#invite=${token}`);

    const req = await register();
    req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
    await settle();

    expect(alertText()).toBe(REFUSED);
    expect(document.activeElement).toBe(field('Mot de passe'));

    submitButton().click();
    await settle();
    const retry = http().expectOne(REGISTER);
    expect(wireBody(retry)['inviteToken']).toBe(token);
    retry.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
  });

  const json = (value: string) => base64url(new TextEncoder().encode(value));

  it.each([
    ['autre version', () => inviteToken(EMAIL, { v: 2 })],
    ['autre usage', () => inviteToken(EMAIL, { p: 'reset' })],
    ['adresse vide', () => inviteToken('')],
    ['adresse qui n’est pas une chaîne', () => inviteToken(EMAIL, { e: 12 })],
    ['base64 cassé', () => signSegment('@@@@')],
    ['JSON cassé', () => signSegment(json('{"v":1,'))],
    ['JSON qui n’est pas un objet', () => signSegment(json('null'))],
    ['sans point', async () => (await inviteToken(EMAIL)).split('.')[0]],
  ])(
    'SC-PROD-110 — jeton illisible (%s) : e-mail libre, jeton envoyé quand même, message du serveur',
    async (_case, make) => {
      const token = await make();
      await start(`/register#invite=${token}`);

      const email = field('Adresse e-mail');
      expect(email.value).toBe('');
      expect(email.readOnly).toBe(false);
      expect(alertText()).toBeNull();
      expect(text()).not.toContain('Adresse fixée par l’invitation.');
      expectNoTokenInAddress(token);

      const req = await register('saisie@example.com');
      expect(wireBody(req)['inviteToken']).toBe(token);
      expect(wireBody(req)['email']).toBe('saisie@example.com');
      req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(alertText()).toBe(REFUSED);
    },
  );

  it('SC-PROD-110 — autre lien collé sur /register déjà ouvert : nouvel e-mail, nouveau jeton, retiré à son tour', async () => {
    const first = await inviteToken(EMAIL);
    const second = await inviteToken('dominique@example.com');
    await start(`/register#invite=${first}`);
    expect(field('Adresse e-mail').value).toBe(EMAIL);

    await paste(`invite=${second}`);
    await vi.waitFor(() => {
      expect(field('Adresse e-mail').value).toBe('dominique@example.com');
      expect(window.location.hash).toBe('');
    });
    await settle();
    expectNoTokenInAddress(second);

    const req = await register();
    expect(wireBody(req)['email']).toBe('dominique@example.com');
    expect(wireBody(req)['inviteToken']).toBe(second);
    req.flush(null, { status: 500, statusText: 'Internal Server Error' });
  });

  it('SC-PROD-110 — lien collé sur l’écran « Inscription sur invitation » : le formulaire apparaît', async () => {
    const token = await inviteToken(EMAIL);
    await start('/register');
    await answerConfig('invitation');
    expect(heading()).toBe('Inscription sur invitation');

    await paste(`invite=${token}`);
    await vi.waitFor(() => {
      expect(field('Adresse e-mail').value).toBe(EMAIL);
      expect(window.location.hash).toBe('');
    });
  });

  it('SC-PROD-110 — visiteur connecté : « Vous êtes déjà connecté », les deux adresses, session intacte, jeton retiré, aucune inscription', async () => {
    const token = await inviteToken(EMAIL);
    await start(`/register#invite=${token}`, { loggedIn: true });
    for (const config of http().match(CONFIG)) config.flush({ registration: 'invitation' });
    await settle();

    expect(heading()).toBe('Vous êtes déjà connecté');
    expect(text()).toContain('connecte@example.com');
    expect(text()).toContain(EMAIL);
    expect(text()).toMatch(/déconnect/i);
    expect(text()).toContain('fenêtre privée');
    expect(link('Aller à mes tableaux')?.getAttribute('href')).toBe('/boards');
    expect(root().querySelector('input')).toBeNull();
    expectNoTokenInAddress(token);
    expect(window.location.pathname).toBe('/register');
    http().expectNone(REGISTER);
    expect(localStorage.getItem('taskora.token')).toBe(SESSION_TOKEN);
    expect(localStorage.getItem('taskora.user')).toBe(SESSION_USER);
    expect(JSON.stringify([{ ...sessionStorage }, written])).not.toContain(token);
  });

  it('SC-PROD-110 — visiteur connecté, jeton illisible : même écran, sans adresse invitée, session intacte', async () => {
    const token = await inviteToken(EMAIL, { v: 2 });
    await start(`/register#invite=${token}`, { loggedIn: true });

    expect(heading()).toBe('Vous êtes déjà connecté');
    expect(text()).toContain('connecte@example.com');
    expect(text()).not.toContain(EMAIL);
    expectNoTokenInAddress(token);
    expect(localStorage.getItem('taskora.token')).toBe(SESSION_TOKEN);
  });
});

// Vecteur commun à identity, board et au front : lu depuis le contrat, aucune valeur recopiée ici.
describe('/register#invite= : vecteur commun du jeton', () => {
  const signups = vectors.valid.filter((v) => v.usage === 'signup');
  const resets = vectors.valid.filter((v) => v.usage === 'reset');

  it('SC-PROD-110 — vecteur commun : des jetons valides signup et reset et des cas refusés sont bien présents', () => {
    // Aucun écran ici : seul le contrôle des requêtes, commun au fichier, a besoin du TestBed.
    TestBed.configureTestingModule({ providers: [provideHttpClientTesting()] });
    // Sans ce contrôle, les tableaux de cas ci-dessous pourraient être vides et ne rien tester.
    expect(signups.length, 'valid, usage signup').toBeGreaterThan(0);
    expect(resets.length, 'valid, usage reset').toBeGreaterThan(0);
    expect(vectors.rejected.length, 'rejected').toBeGreaterThan(0);
    for (const vector of [...signups, ...resets]) {
      expect(vector.email).toContain('@');
      expect(vector.token.split('.')).toHaveLength(2);
    }
    for (const vector of vectors.rejected) {
      expect(typeof vector.case).toBe('string');
      expect(typeof vector.token).toBe('string');
    }
    expect(vectors.rejected.some((v) => v.token !== '')).toBe(true);
  });

  it.each(signups)(
    'SC-PROD-110 — vecteur commun, jeton signup valide (%#) : adresse préremplie et verrouillée, jeton brut envoyé',
    async ({ email, token }) => {
      await start(`/register#invite=${token}`);

      expect(field('Adresse e-mail').value).toBe(email);
      expect(field('Adresse e-mail').readOnly).toBe(true);
      expectNoTokenInAddress(token);

      const req = await register();
      expect(wireBody(req)['email']).toBe(email);
      expect(wireBody(req)['inviteToken']).toBe(token);
      req.flush(null, { status: 500, statusText: 'Internal Server Error' });
    },
  );

  it.each(resets)(
    'SC-PROD-110 — vecteur commun, jeton reset valide présenté à l’inscription (%#) : e-mail libre',
    async ({ token }) => {
      await start(`/register#invite=${token}`);

      expect(field('Adresse e-mail').value).toBe('');
      expect(field('Adresse e-mail').readOnly).toBe(false);
      expectNoTokenInAddress(token);

      const req = await register('saisie@example.com');
      expect(wireBody(req)['inviteToken']).toBe(token);
      req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
    },
  );

  // Le front ne juge pas la signature : certains refusés restent lisibles (adresse verrouillée).
  it.each(vectors.rejected)(
    'SC-PROD-110 — vecteur commun, cas refusé « $case » : écran utilisable, le serveur tranche',
    async ({ token }) => {
      await start(`/register#invite=${token}`);
      // Fragment vide : comme sans jeton, le formulaire attend la configuration.
      if (token === '') await answerConfig('public');

      expect(heading()).toBe('Créer un compte');
      expect(alertText()).toBeNull();
      const email = field('Adresse e-mail');
      const locked = email.readOnly;
      expect(email.value !== '', 'verrouillée si et seulement si préremplie').toBe(locked);
      if (token !== '') expectNoTokenInAddress(token);

      const req = await register(locked ? undefined : 'saisie@example.com');
      expect(wireBody(req)['inviteToken']).toBe(token === '' ? undefined : token);
      req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
      await settle();
      expect(alertText()).toBe(REFUSED);
    },
  );
});

describe('/register#invite= : autre lien pendant l’envoi', () => {
  it('SC-PROD-110 — lien B collé pendant l’envoi du lien A : envoi de A abandonné, formulaire de B utilisable aussitôt', async () => {
    const first = await inviteToken('camille@example.com');
    const second = await inviteToken('dominique@example.com');
    await start(`/register#invite=${first}`);
    const pending = await register();

    await paste(`invite=${second}`);
    await vi.waitFor(() => {
      expect(field('Adresse e-mail').value).toBe('dominique@example.com');
      expect(window.location.hash).toBe('');
    });
    await settle();

    // Désabonnée : la réponse de A ne peut plus donner ni erreur, ni session, ni navigation.
    expect(pending.cancelled, 'requête de A abandonnée').toBe(true);
    expect(root().querySelector('.spinner'), 'plus d’état d’envoi').toBeNull();
    expect(alertText()).toBeNull();
    expect(localStorage.getItem('taskora.token')).toBeNull();
    expect(router().url).toBe('/register');

    const req = await register();
    expect(wireBody(req)['email']).toBe('dominique@example.com');
    expect(wireBody(req)['inviteToken']).toBe(second);
    req.flush({ error: REFUSED }, { status: 403, statusText: 'Forbidden' });
  });
});
