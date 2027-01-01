import {
  FakeLocalStore,
  FakeSecureStore,
  jwt,
  PASSWORD,
  SERVER,
  USER,
} from '../../../../testing/fakes';
import {
  cleanDocument,
  copiedStore,
  Options,
  signedIn,
  startApp,
} from '../../../../testing/harness';

const LOGIN = `${SERVER}/api/auth/login`;

describe('Page de connexion', () => {
  async function open(options: Options = {}) {
    const app = await startApp('/connexion', options);
    await app.waitFor(() => app.get('login-submit'));
    return app;
  }

  type App = Awaited<ReturnType<typeof open>>;

  async function submit(app: App) {
    await app.fill('login-email', USER.email);
    await app.fill('login-password', PASSWORD);
    await app.click('login-submit');
  }

  const disabled = (app: App) => {
    const button = app.get('login-submit') as HTMLElement & { disabled?: boolean };
    return button.disabled === true || button.getAttribute('aria-disabled') === 'true';
  };

  afterEach(cleanDocument);

  it('SC-MOB-005 titre, champs, boutons et mot de passe masqué', async () => {
    const app = await open();

    expect(document.body.textContent).toContain('Connexion');
    for (const label of ['E-mail', 'Mot de passe']) {
      expect(document.body.innerHTML).toContain(label);
    }
    expect(app.text('login-submit')).toContain('Se connecter');
    expect(app.text('login-settings')).toContain('Réglages');
    const password = app.get('login-password');
    expect(password.getAttribute('type') ?? (password as HTMLInputElement).type).toBe('password');
    expect(app.query('login-error')).toBeNull();
    expect(app.query('login-expired')).toBeNull();
  });

  it('SC-MOB-005 après connexion, les tableaux s’ouvrent et les réglages affichent le nom', async () => {
    const app = await open();

    await submit(app);
    const request = app.http.expectOne(LOGIN);
    expect(request.request.body).toEqual({ email: USER.email, password: PASSWORD, refresh: true });
    request.flush({ token: jwt(), user: USER });

    await app.waitFor(() => expect(app.router.url).toBe('/tableaux'));
    await app.waitFor(() => app.get('open-settings'));
    await app.click('open-settings');
    await app.waitFor(() => expect(app.text('account-name')).toContain(USER.name));
  });

  it('SC-MOB-006 connexion en cours : bouton désactivé, un seul envoi', async () => {
    const app = await open();

    await submit(app);
    await app.click('login-submit');

    expect(disabled(app)).toBe(true);
    const requests = app.http.match(LOGIN);
    expect(requests).toHaveLength(1);
    requests[0].flush(
      { code: 401, message: 'Invalid credentials.' },
      { status: 401, statusText: 'Unauthorized' },
    );
    await app.waitFor(() => expect(disabled(app)).toBe(false));
  });

  it.each<[string, number, Record<string, string>, string]>([
    ['mauvais mot de passe', 401, {}, 'E-mail ou mot de passe incorrect.'],
    [
      'limite atteinte',
      429,
      { 'Retry-After': '120' },
      'Trop de tentatives de connexion. Réessayez dans 2 minutes.',
    ],
    ['serveur injoignable', 0, {}, 'Serveur injoignable. Vérifiez la connexion, puis réessayez.'],
  ])(
    'SC-MOB-006 %s : message propre en alerte, e-mail conservé',
    async (_, status, headers, message) => {
      const app = await open();

      await submit(app);
      const request = app.http.expectOne(LOGIN);
      if (status === 0) {
        request.error(new ProgressEvent('error'));
      } else {
        request.flush({ error: 'refus' }, { headers, status, statusText: 'Erreur' });
      }

      await app.waitFor(() => expect(app.text('login-error')).toBe(message));
      expect(app.get('login-error').getAttribute('role')).toBe('alert');
      expect((app.get('login-email') as HTMLInputElement).value).toBe(USER.email);
      expect(app.router.url).toBe('/connexion');
    },
  );

  it('SC-MOB-006 une nouvelle tentative peut aboutir après un échec', async () => {
    const app = await open();
    await submit(app);
    app.http.expectOne(LOGIN).error(new ProgressEvent('error'));
    await app.waitFor(() => expect(app.query('login-error')).not.toBeNull());

    await submit(app);
    app.http.expectOne(LOGIN).flush({ token: jwt(), user: USER });

    await app.waitFor(() => expect(app.router.url).toBe('/tableaux'));
  });

  it('SC-MOB-006 aucune adresse configurée : message dédié', async () => {
    const app = await open({ serverUrl: null });

    await submit(app);

    await app.waitFor(() =>
      expect(app.text('login-error')).toBe(
        'Aucune adresse de serveur n’est configurée dans cette version.',
      ),
    );
  });

  it('SC-MOB-007 le contrôle du chiffrement s’ouvre depuis la connexion, sans session', async () => {
    const app = await open();

    await app.click('login-settings');

    await app.waitFor(() => {
      expect(app.router.url).toBe('/reglages');
      expect(app.text('control-write')).toContain('Écrire et relire');
    });
  });

  it('création de compte : renvoie vers le site, hors de l’application', async () => {
    const app = await open();

    await app.click('login-register');

    expect(app.links.opened).toEqual([`${SERVER}/register`]);
    expect(app.router.url).toBe('/connexion');
  });

  it('SC-MOB-040 reconnexion : e-mail rempli, retour possible aux tableaux, données gardées', async () => {
    const app = await open({ local: await copiedStore(), secure: signedIn(jwt(-1)) });

    expect(app.get('login-expired').textContent).toContain('restent lisibles');
    expect((app.get('login-email') as HTMLInputElement).value).toBe(USER.email);
    await app.click('login-back');

    await app.waitFor(() => expect(app.text('board-1')).toContain('Tableau 1'));
    expect(app.local.destroyed).toBe(0);
  });

  it('SC-MOB-009 effacement en attente impossible : message dédié, connexion refusée', async () => {
    const secure = new FakeSecureStore();
    secure.values.set('taskora.erase-pending', '1');
    const local = new FakeLocalStore();
    local.failDestroy = true;
    const app = await open({ local, secure });

    await submit(app);
    app.http.match(LOGIN).forEach((request) => request.flush({ token: jwt(), user: USER }));

    await app.waitFor(() =>
      expect(app.text('login-error')).toBe(
        'Les données locales du compte précédent n’ont pas pu être effacées. Réessayez, ou effacez les données de l’application dans les réglages Android.',
      ),
    );
    expect(app.get('login-error').getAttribute('role')).toBe('alert');
    expect(app.router.url).toBe('/connexion');
    expect([...secure.values]).toEqual([['taskora.erase-pending', '1']]);
  });
});
