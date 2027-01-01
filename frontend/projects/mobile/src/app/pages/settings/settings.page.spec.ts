import { FakeFileStore, jwt, SERVER, USER } from '../../../../testing/fakes';
import {
  cleanDocument,
  copiedStore,
  Options,
  signedIn,
  startApp,
} from '../../../../testing/harness';

describe('Réglages et routes', () => {
  const open = (url: string, options: Options = {}) => startApp(url, options);

  type App = Awaited<ReturnType<typeof startApp>>;

  async function account(options: Options = {}) {
    const app = await open('/reglages', { secure: signedIn(), ...options });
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

  it('SC-MOB-005 après redémarrage, l’application rouvre sur les tableaux, sans reconnexion', async () => {
    const app = await open('/', { secure: signedIn() });

    await app.waitFor(() => expect(app.router.url).toBe('/tableaux'));
    await app.waitFor(() => app.get('open-settings'));
    await app.click('open-settings');
    await app.waitFor(() => expect(app.text('account-name')).toContain(USER.name));
  });

  it('SC-MOB-005 sans session, la route par défaut et les tableaux mènent à la connexion', async () => {
    const app = await open('/');
    await app.waitFor(() => expect(app.router.url).toBe('/connexion'));

    for (const url of ['/tableaux', '/tableaux/1', '/tableaux/1/cartes/101']) {
      await app.router.navigateByUrl(url);
      await app.settle();

      expect(app.router.url).toBe('/connexion');
    }
    expect(app.query('account-name')).toBeNull();
    expect(app.query('boards-list')).toBeNull();
  });

  it('SC-MOB-005 jeton expiré au démarrage : reconnexion demandée, tableaux lisibles, base conservée', async () => {
    const app = await open('/', { local: await copiedStore(), secure: signedIn(jwt(-1)) });

    await app.waitFor(() => {
      expect(app.router.url).toBe('/tableaux');
      expect(app.text('sync-status')).toContain('Reconnectez-vous');
      expect(app.text('board-1')).toContain('Tableau 1');
    });
    await app.click('sync-reconnect');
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
    expect(document.body.textContent).toContain('Compte');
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
    expect(app.router.url).toBe('/reglages');
  });

  it('SC-MOB-005 à l’entrée, session refusée : reconnexion demandée, rien d’effacé', async () => {
    const app = await account();

    (await verification(app)).flush(
      { code: 401, message: 'Expired JWT Token' },
      { status: 401, statusText: 'Unauthorized' },
    );

    await app.waitFor(() => expect(app.text('account-server')).toContain('Reconnectez-vous'));
    expect(app.text('account-server')).not.toContain('Compte vérifié');
    expect(app.secure.values.has('taskora.token')).toBe(false);
    await app.click('account-reconnect');
    await app.waitFor(() => {
      expect(app.router.url).toBe('/connexion');
      expect(app.get('login-expired')).toBeTruthy();
    });
    expect(app.local.destroyed).toBe(0);
  });

  it('SC-MOB-005 à l’entrée, serveur injoignable : nom conservé et état indiqué', async () => {
    const app = await account();

    (await verification(app)).error(new ProgressEvent('error'));

    await app.waitFor(() => expect(app.text('account-server')).toContain('Serveur injoignable'));
    expect(app.text('account-server')).not.toContain('Compte vérifié');
    expect(app.text('account-name')).toContain(USER.name);
    expect(app.router.url).toBe('/reglages');
    expect(app.secure.values.has('taskora.token')).toBe(true);
  });

  it('SC-MOB-007 le contrôle du chiffrement est aussi proposé une fois connecté', async () => {
    const app = await account();

    expect(app.text('control-write')).toContain('Écrire et relire');
  });

  it('SC-MOB-045 place occupée, fichiers gardés, à retirer un par un', async () => {
    const local = await copiedStore();
    const files = new FakeFileStore();
    const path = 'kept/5/plan.pdf';
    await files.append(path, new Uint8Array(3));
    await local.saveFile(local.generation, {
      boardId: 1,
      cardId: 101,
      kind: 'kept',
      mime: 'application/pdf',
      name: 'Plan été.pdf',
      path,
      size: 3 * 1024 * 1024,
      source: '/uploads/plan.pdf',
      usedAt: 1,
    });
    const app = await account({ files, local });

    await app.waitFor(() => {
      expect(app.text('settings-space')).toContain('3,0 Mo sur 500 Mo');
      expect(app.text('kept-5')).toContain('Plan été.pdf');
    });
    await app.click('kept-open-5');
    expect(files.opened).toEqual([{ mime: 'application/pdf', path }]);
    await app.click('kept-release-5');

    await app.waitFor(() => expect(app.query('kept-5')).toBeNull());
    expect(files.values.size).toBe(0);
  });

  it('SC-MOB-040 heure de la dernière synchronisation', async () => {
    const at = new Date();
    at.setHours(0, 5, 0, 0);
    const app = await account({ local: await copiedStore(undefined, at.getTime()) });

    await app.waitFor(() => expect(app.text('settings-sync')).toContain('aujourd’hui à 00:05'));
  });

  it('SC-MOB-009 annuler la confirmation n’efface rien', async () => {
    const app = await account();

    await logout(app, 'Annuler');

    expect(app.router.url).toBe('/reglages');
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
