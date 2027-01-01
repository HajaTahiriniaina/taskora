import { TestBed } from '@angular/core/testing';

import { jwt, SERVER } from '../../../../testing/fakes';
import { cleanDocument, Options, signedIn, startApp } from '../../../../testing/harness';
import { LocalStore } from '../../core/local-store';

const HEALTH = `${SERVER}/api/health`;

describe('Réglages : contrôle du chiffrement', () => {
  async function open(options: Options = {}) {
    const app = await startApp('/reglages', options);
    await app.waitFor(() => app.get('control-write'));
    return app;
  }

  type App = Awaited<ReturnType<typeof open>>;

  async function write(app: App) {
    await app.click('control-write');
    await app.waitFor(() => expect(app.text('control-value')).toMatch(/Valeur retrouvée : TK-\S+/));
    return app.text('control-value').match(/TK-\S+/)![0];
  }

  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
  });

  it('SC-MOB-007 accessible sans connexion, sans rien écrire à l’ouverture', async () => {
    const app = await open();

    await app.waitFor(() => expect(app.text('control-value')).toBe('Aucune valeur enregistrée'));
    expect(app.router.url).toBe('/reglages');
    expect(document.body.textContent).toContain('Chiffrement de la base');
    expect(app.text('control-write')).toContain('Écrire et relire');
    expect(app.get('settings-back').getAttribute('aria-label')).toBe('Retour');
    expect(app.query('account-name')).toBeNull();
    expect(app.local.writes).toEqual([]);
  });

  it('SC-MOB-007 « Écrire et relire » : marqueur TK- relu dans la base, nouveau à chaque fois', async () => {
    const app = await open();

    const first = await write(app);
    await app.click('control-write');

    await app.waitFor(() => expect(app.text('control-value')).not.toContain(first));
    expect(app.local.writes).toHaveLength(2);
    expect(app.local.writes[0]).toContain(first);
    expect(app.local.writes[1]).not.toBe(app.local.writes[0]);
  });

  it('SC-MOB-007 la valeur affichée est celle relue, pas celle envoyée', async () => {
    const app = await open();
    vi.spyOn(app.local, 'write').mockResolvedValue(undefined);

    await app.click('control-write');

    expect(app.text('control-value')).not.toContain('TK-');
  });

  it('SC-MOB-007 après redémarrage, même marqueur, sans nouvelle écriture', async () => {
    const first = await open();
    const marker = await write(first);
    const local = first.local;
    cleanDocument();
    TestBed.resetTestingModule();

    const second = await open({ local });

    await second.waitFor(() =>
      expect(second.text('control-value')).toBe(`Valeur retrouvée : ${marker}`),
    );
    expect(local.writes).toHaveLength(1);
  });

  it.each<[boolean | null, boolean | null, string, string]>([
    [false, true, 'oui', 'oui'],
    [true, false, 'non', 'non'],
    [null, null, 'non prouvé', 'non prouvé'],
  ])(
    'SC-MOB-007 preuves (en-tête en clair %s, clé exigée %s) affichées sans les confondre',
    async (headerIsPlain, opensOnlyWithKey, header, key) => {
      const app = await open();
      app.local.proof = { headerIsPlain, opensOnlyWithKey };

      await write(app);

      await app.waitFor(() => {
        expect(app.text('control-header')).toBe(`Fichier sans en-tête SQLite en clair : ${header}`);
        expect(app.text('control-key')).toBe(`Ouverture refusée sans la clé : ${key}`);
      });
    },
  );

  it('SC-MOB-017 plateforme sans chiffrement : « non vérifiable ici », jamais « oui »', async () => {
    const app = await open();
    vi.spyOn(app.local as LocalStore, 'encryptionProof').mockResolvedValue(null);

    await write(app);

    await app.waitFor(() => {
      expect(app.text('control-header')).toBe(
        'Fichier sans en-tête SQLite en clair : non vérifiable ici',
      );
      expect(app.text('control-key')).toBe('Ouverture refusée sans la clé : non vérifiable ici');
    });
  });

  it('SC-MOB-007 erreur de la base : message visible', async () => {
    const app = await open();
    app.local.failWrite = true;

    await app.click('control-write');

    await app.waitFor(() => expect(app.text('control-error')).not.toBe(''));
    expect(app.text('control-value')).not.toContain('TK-');
  });

  it.each<[string, number]>([
    ['joignable', 200],
    ['indisponible', 503],
    ['injoignable', 0],
  ])('SC-MOB-007 état du serveur : %s', async (state, status) => {
    const app = await open();
    const [request] = app.http.match(HEALTH);
    expect(request).toBeDefined();
    if (status === 0) {
      request.error(new ProgressEvent('error'));
    } else {
      request.flush({ app: 'Taskora', status: 'ok' }, { status, statusText: 'Réponse' });
    }

    await app.waitFor(() => expect(app.text('control-server')).toBe(`Serveur : ${state}`));
  });

  it('SC-MOB-007 état du serveur : non configuré (build release sans adresse)', async () => {
    const app = await open({ serverUrl: null });

    await app.waitFor(() => expect(app.text('control-server')).toBe('Serveur : non configuré'));
    app.http.expectNone(() => true);
  });

  it('SC-MOB-007 ni la clé ni le jeton dans la page ou la console', async () => {
    const logs = (['debug', 'error', 'info', 'log', 'warn'] as const).map((level) =>
      vi.spyOn(console, level).mockImplementation(() => undefined),
    );
    const token = jwt();
    const key = 'b7'.repeat(32);
    const secure = signedIn(token);
    secure.values.set('taskora.db-key', key);
    const app = await open({ secure });

    await write(app);

    const output =
      document.body.innerHTML +
      JSON.stringify(
        logs.flatMap((spy) => spy.mock.calls),
        String,
      );
    expect(output).not.toContain(token);
    expect(output).not.toContain(key);
  });

  it.each<[string, boolean, string]>([
    ['sans session', false, '/connexion'],
    ['connecté', true, '/tableaux'],
  ])('SC-MOB-007 « Retour » %s', async (_, connected, expected) => {
    const app = await open(connected ? { secure: signedIn() } : {});

    await app.click('settings-back');

    await app.waitFor(() => expect(app.router.url).toBe(expected));
  });
});
