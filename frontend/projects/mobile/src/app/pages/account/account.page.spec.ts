import { jwt, SERVER, USER } from '../../../../testing/fakes';
import { cleanDocument, Options, signedIn, startApp } from '../../../../testing/harness';

describe('Page Mon compte et routes', () => {
  const open = (url: string, options: Options = {}) => startApp(url, options);

  type App = Awaited<ReturnType<typeof startApp>>;

  async function account(options: Options = {}) {
    const app = await open('/compte', { secure: signedIn(), ...options });
    await app.waitFor(() => expect(app.text('account-name')).toContain(USER.name));
    return app;
  }

  const alert = () =>
    [...document.querySelectorAll<HTMLElement>('ion-alert')].find(
      (el) => !el.classList.contains('overlay-hidden'),
    ) ?? null;

  /** Ouvre la confirmation puis presse un de ses boutons. */
  async function logout(app: App, choice: 'Annuler' | 'Se déconnecter') {
    await app.click('account-logout');
    let button: HTMLElement | undefined;
    await app.waitFor(() => {
      expect(alert()?.textContent).toContain('Se déconnecter ?');
      button = [...alert()!.querySelectorAll<HTMLElement>('button')].find(
        (b) => b.textContent?.trim() === choice,
      );
      expect(button).toBeDefined();
    });
    button!.click();
    await app.settle();
  }

  /** La vérification du compte lancée à l'entrée sur la page. */
  async function verification(app: App) {
    let request!: ReturnType<App['http']['expectOne']>;
    await app.waitFor(() => {
      request = app.http.expectOne(`${SERVER}/api/me`);
    });
    expect(request.request.method).toBe('GET');
    return request;
  }

  afterEach(cleanDocument);

  it('SC-MOB-005 après redémarrage, l’application rouvre sur Mon compte', async () => {
    const app = await open('/', { secure: signedIn() });

    await app.waitFor(() => {
      expect(app.router.url).toBe('/compte');
      expect(app.text('account-name')).toContain(USER.name);
    });
  });

  it('SC-MOB-005 sans session, la route par défaut et /compte mènent à la connexion', async () => {
    const app = await open('/');
    await app.waitFor(() => expect(app.router.url).toBe('/connexion'));

    await app.router.navigateByUrl('/compte');
    await app.settle();

    expect(app.router.url).toBe('/connexion');
    expect(app.query('account-name')).toBeNull();
  });

  it('SC-MOB-005 jeton expiré au démarrage : connexion avec avertissement, base conservée', async () => {
    const app = await open('/', { secure: signedIn(jwt(-1)) });

    await app.waitFor(() => {
      expect(app.router.url).toBe('/connexion');
      expect(app.get('login-expired')).toBeTruthy();
    });
    expect(app.local.destroyed).toBe(0);
  });

  it('SC-MOB-005 nom, e-mail, présence du jeton et serveur, jamais le jeton', async () => {
    const token = jwt();
    const app = await account({ secure: signedIn(token) });

    await app.waitFor(() => {
      expect(app.text('account-token')).toContain('Jeton présent dans le stockage sécurisé');
      expect(app.text('account-server')).toContain(SERVER);
    });
    expect(document.body.textContent).toContain('Mon compte');
    expect(app.text('account-email')).toContain(USER.email);
    expect(app.text('account-logout')).toContain('Se déconnecter');
    expect(document.body.innerHTML).not.toContain(token);
  });

  it('SC-MOB-005 à l’entrée, compte vérifié auprès du serveur', async () => {
    const app = await account();

    (await verification(app)).flush(USER);

    await app.waitFor(() =>
      expect(app.text('account-server')).toContain('Compte vérifié auprès du serveur'),
    );
    expect(app.router.url).toBe('/compte');
  });

  it('SC-MOB-005 à l’entrée, session refusée : retour à la connexion avec avertissement', async () => {
    const app = await account();

    (await verification(app)).flush(
      { code: 401, message: 'Expired JWT Token' },
      { status: 401, statusText: 'Unauthorized' },
    );

    await app.waitFor(() => {
      expect(app.router.url).toBe('/connexion');
      expect(app.get('login-expired')).toBeTruthy();
    });
    expect(app.secure.values.has('taskora.token')).toBe(false);
    expect(app.local.destroyed).toBe(0);
  });

  it('SC-MOB-005 à l’entrée, serveur injoignable : nom conservé et état indiqué', async () => {
    const app = await account();

    (await verification(app)).error(new ProgressEvent('error'));

    await app.waitFor(() => expect(app.text('account-server')).toContain('Serveur injoignable'));
    expect(app.text('account-server')).not.toContain('Compte vérifié');
    expect(app.text('account-name')).toContain(USER.name);
    expect(app.router.url).toBe('/compte');
    expect(app.secure.values.has('taskora.token')).toBe(true);
  });

  it('SC-MOB-007 la page de contrôle s’ouvre depuis Mon compte', async () => {
    const app = await account();

    await app.click('account-control');

    await app.waitFor(() => expect(app.router.url).toBe('/controle'));
  });

  it('SC-MOB-009 annuler la confirmation n’efface rien', async () => {
    const app = await account();

    await logout(app, 'Annuler');

    expect(app.router.url).toBe('/compte');
    expect(app.local.destroyed).toBe(0);
    expect(app.secure.values.has('taskora.token')).toBe(true);
    expect(app.secure.values.has('taskora.user')).toBe(true);
  });

  it('SC-MOB-009 confirmer efface tout et revient à la connexion', async () => {
    const app = await account();

    await logout(app, 'Se déconnecter');

    await app.waitFor(() => expect(app.router.url).toBe('/connexion'));
    expect(app.local.destroyed).toBe(1);
    expect(app.secure.values.size).toBe(0);
  });

  it('SC-MOB-009 effacement partiel : message visible et retour à la connexion possible', async () => {
    const app = await account();
    app.local.failDestroy = true;

    await logout(app, 'Se déconnecter');

    // Le message est soit sur Mon compte, soit déjà sur la connexion : jamais un échec muet.
    await app.waitFor(() =>
      expect(app.query('account-error') ?? app.query('login-error')).not.toBeNull(),
    );
    await app.router.navigateByUrl('/connexion');
    await app.waitFor(() => expect(app.router.url).toBe('/connexion'));
    expect([...app.secure.values.keys()]).toEqual(['taskora.erase-pending']);
  });
});
