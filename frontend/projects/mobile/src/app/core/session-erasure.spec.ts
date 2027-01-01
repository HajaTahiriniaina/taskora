// SC-MOB-043 : il ne reste rien du compte quitté, même si l'application est tuée pendant l'effacement.
import { HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { FakeFileStore, FakeLocalStore, jwt, PASSWORD, SERVER, USER } from '../../../testing/fakes';
import { snapshot, summary } from '../../../testing/fixtures';
import { Options, providers, settle, signedIn } from '../../../testing/harness';
import { SessionService } from './session.service';

const LOGIN = `${SERVER}/api/auth/login`;
const OTHER = { ...USER, email: 'dominique@exemple.fr', id: 9, name: 'Dominique Petit' };

describe('Effacement des données d’un compte', () => {
  async function start(options: Options = {}) {
    const stores = providers(options);
    const session = TestBed.inject(SessionService);
    await session.restore();
    return { ...stores, http: TestBed.inject(HttpTestingController), session };
  }

  type App = Awaited<ReturnType<typeof start>>;

  /** Compte connecté, avec un tableau copié et un fichier gardé. */
  async function filled() {
    const local = new FakeLocalStore();
    const files = new FakeFileStore();
    await local.saveBoards(local.generation, [summary(1)]);
    await local.replaceBoard(local.generation, snapshot(1), 'a', 1);
    await files.append('kept/1/devis.pdf', new Uint8Array(10));
    return start({ files, local, secure: signedIn(jwt(), 'jeton-long') });
  }

  /** Nouveau démarrage sur les mêmes stockages : ce que l'application retrouve une fois tuée. */
  async function restart(app: App) {
    TestBed.resetTestingModule();
    return start({ files: app.files, local: app.local, secure: app.secure });
  }

  async function login(app: App, user = USER) {
    const done = app.session.login(user.email, PASSWORD).then(
      () => null,
      (error: unknown) => error,
    );
    await settle();
    app.http
      .match(LOGIN)
      .forEach((request) =>
        request.flush({ refreshToken: 'autre-jeton-long', token: jwt(), user }),
      );
    return done;
  }

  async function expectNothingLeft(app: App) {
    expect(await app.local.boards()).toEqual([]);
    expect(app.files.values.size).toBe(0);
    expect([...app.secure.values.keys()]).toEqual([]);
    expect(app.session.account()).toBeNull();
  }

  afterEach(() => vi.restoreAllMocks());

  it('déconnexion hors ligne : base, fichiers, jetons et profil effacés', async () => {
    const app = await filled();

    await app.session.logout();

    await expectNothingLeft(app);
    expect(app.session.erasureFailed()).toBe(false);
  });

  it('la marque d’effacement est posée avant tout le reste', async () => {
    const app = await filled();
    const order: string[] = [];
    const set = app.secure.set.bind(app.secure);
    vi.spyOn(app.secure, 'set').mockImplementation(async (key, value) => {
      await settle();
      order.push(`écrit ${key}`);
      await set(key, value);
    });
    const spy = (name: string, target: object, method: string) => {
      const methods = target as Record<string, (...args: unknown[]) => unknown>;
      const original = methods[method];
      methods[method] = (...args) => {
        order.push(name);
        return original.apply(target, args);
      };
    };
    spy('base', app.local, 'destroy');
    spy('fichiers', app.files, 'clear');
    spy('retire', app.secure, 'remove');

    await app.session.logout();

    expect(order[0]).toBe('écrit taskora.erase-pending');
    expect(order).toEqual(expect.arrayContaining(['base', 'fichiers', 'retire']));
  });

  it('dès la demande, le compte n’est plus affiché', async () => {
    const app = await filled();

    const done = app.session.logout();

    expect(app.session.account()).toBeNull();
    await done;
  });

  it.each<[string, (app: App) => void]>([
    ['la base', (app) => vi.spyOn(app.local, 'destroy').mockReturnValue(new Promise(() => {}))],
    ['les fichiers', (app) => vi.spyOn(app.files, 'clear').mockReturnValue(new Promise(() => {}))],
    ['les jetons', (app) => vi.spyOn(app.secure, 'remove').mockReturnValue(new Promise(() => {}))],
  ])('application tuée pendant l’effacement (%s) : terminé au redémarrage', async (_, kill) => {
    const app = await filled();
    kill(app);
    void app.session.logout();
    await settle();
    vi.restoreAllMocks();

    const next = await restart(app);

    await expectNothingLeft(next);
    expect(next.session.expired()).toBe(false);
  });

  it('fichiers impossibles à effacer : signalé, marque gardée, repris au redémarrage', async () => {
    const app = await filled();
    app.files.failClear = true;

    await expect(app.session.logout()).rejects.toBeDefined();

    expect(app.session.erasureFailed()).toBe(true);
    expect([...app.secure.values.keys()]).toEqual(['taskora.erase-pending']);
    const blocked = await restart(app);
    expect(blocked.session.erasureFailed()).toBe(true);
    await expect(login(blocked)).resolves.not.toBeNull();
    app.files.failClear = false;
    await expectNothingLeft(await restart(app));
  });

  it('autre compte : données et fichiers du précédent effacés avant d’ouvrir la session', async () => {
    const app = await filled();

    await expect(login(app, OTHER)).resolves.toBeNull();

    expect(await app.local.boards()).toEqual([]);
    expect(app.files.values.size).toBe(0);
    expect(app.session.account()).toEqual(OTHER);
    expect(app.secure.values.get('taskora.refresh')).toBe('autre-jeton-long');
    expect(app.secure.values.has('taskora.erase-pending')).toBe(false);
  });

  it('application tuée pendant le changement de compte : rien du précédent au redémarrage', async () => {
    const app = await filled();
    const set = app.secure.set.bind(app.secure);
    vi.spyOn(app.secure, 'set').mockImplementation((key, value) =>
      key === 'taskora.erase-pending' ? set(key, value) : new Promise(() => {}),
    );
    void login(app, OTHER);
    await settle();
    await settle();
    vi.restoreAllMocks();

    await expectNothingLeft(await restart(app));
  });

  it('même compte : données et fichiers gardés', async () => {
    const app = await filled();

    await expect(login(app)).resolves.toBeNull();

    expect(await app.local.boards()).toHaveLength(1);
    expect(app.files.values.size).toBe(1);
  });

  it('SC-MOB-040 session refusée puis redémarrage : compte connu, reconnexion demandée', async () => {
    const app = await filled();
    app.secure.values.delete('taskora.token');
    app.secure.values.delete('taskora.refresh');

    const next = await restart(app);

    expect(next.session.account()).toEqual(USER);
    expect(next.session.user()).toBeNull();
    expect(next.session.expired()).toBe(true);
    expect(await next.local.boards()).toHaveLength(1);
  });

  it('jetons sans profil : oubliés, aucune session', async () => {
    const secure = signedIn(jwt(), 'jeton-long');
    secure.values.delete('taskora.user');

    const app = await start({ secure });

    expect(app.session.account()).toBeNull();
    expect([...app.secure.values.keys()]).toEqual([]);
  });

  it('SC-MOB-047 réinitialiser la base garde la session', async () => {
    const app = await filled();
    const before = [...app.secure.values];

    await app.session.resetData();

    expect(await app.local.boards()).toEqual([]);
    expect(app.files.values.size).toBe(0);
    expect([...app.secure.values]).toEqual(before);
    expect(app.session.user()).toEqual(USER);
  });
});
