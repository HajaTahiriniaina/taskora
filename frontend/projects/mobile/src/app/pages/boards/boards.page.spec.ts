import { FakeDeviceEvents, jwt, SERVER } from '../../../../testing/fakes';
import { board, snapshot, summary } from '../../../../testing/fixtures';
import {
  cleanDocument,
  copiedStore,
  Options,
  signedIn,
  startApp,
} from '../../../../testing/harness';
import { LocalStoreUnreadableError } from '../../core/local-store';

const BOARDS = `${SERVER}/api/boards`;

describe('Mes tableaux', () => {
  const open = (options: Options = {}) => startApp('/tableaux', { secure: signedIn(), ...options });

  const titles = () =>
    [...document.querySelectorAll('[data-testid="boards-list"] h2')].map((el) =>
      el.textContent?.trim(),
    );

  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
  });

  it('SC-MOB-040 hors ligne : tableaux de la base, favoris d’abord, heure de synchronisation', async () => {
    const at = new Date();
    at.setHours(0, 5, 0, 0);
    const local = await copiedStore(undefined, at.getTime());
    await local.saveBoards(local.generation, [
      summary(1),
      summary(2),
      summary(3, { favorite: true }),
    ]);
    const app = await open({ local });
    app.http.expectOne(BOARDS).error(new ProgressEvent('error'));

    await app.waitFor(() => {
      expect(titles()).toEqual(['Tableau 3', 'Tableau 1', 'Tableau 2']);
      expect(app.text('sync-status')).toContain('Hors ligne');
      expect(app.text('sync-status')).toContain('aujourd’hui à 00:05');
    });
    expect(app.get('sync-status').getAttribute('role')).toBe('status');
    expect(app.text('board-1')).not.toContain('Pas encore');
    expect(app.text('board-2')).toContain('Pas encore sur ce téléphone');
  });

  it('SC-MOB-040 réseau coupé selon le téléphone : « Hors ligne » sans appeler le serveur', async () => {
    const device = new FakeDeviceEvents();
    device.online.set(false);
    const app = await open({ device, local: await copiedStore() });

    await app.waitFor(() => expect(app.text('sync-status')).toContain('Hors ligne'));
    app.http.expectNone(() => true);
  });

  it('SC-MOB-048 première ouverture : chargement, puis les tableaux reçus', async () => {
    const app = await open();
    await app.waitFor(() => expect(app.text('boards-empty')).toContain('Chargement'));

    app.http.expectOne(BOARDS).flush([summary(1)]);

    await app.waitFor(() => expect(titles()).toEqual(['Tableau 1']));
    expect(app.query('boards-empty')).toBeNull();
  });

  it('SC-MOB-048 aucun tableau : invitation à en créer un sur le site', async () => {
    const app = await open();
    app.http.expectOne(BOARDS).flush([]);

    await app.waitFor(() => expect(app.text('boards-empty')).toContain('Aucun tableau'));
    expect(app.text('boards-empty')).toContain('site');
  });

  it('SC-MOB-048 première ouverture hors ligne : message clair, nouvel essai possible', async () => {
    const app = await open();
    app.http.expectOne(BOARDS).error(new ProgressEvent('error'));
    await app.waitFor(() =>
      expect(app.text('boards-empty')).toContain('Connectez-vous à Internet'),
    );

    await app.click('sync-now');

    expect(app.http.match(BOARDS)).toHaveLength(1);
  });

  it.each<[string, number, string]>([
    ['panne du serveur', 500, 'Mise à jour incomplète'],
    ['serveur surchargé', 503, 'Mise à jour incomplète'],
  ])('SC-MOB-048 %s : signalée, tableaux toujours lisibles', async (_, status, message) => {
    const app = await open({ local: await copiedStore() });
    app.http.expectOne(BOARDS).flush({ error: 'x' }, { status, statusText: 'Erreur' });

    await app.waitFor(() => expect(app.text('sync-status')).toContain(message));
    expect(titles()).toEqual(['Tableau 1', 'Tableau 2']);
  });

  it('SC-MOB-041 serveur ancien : message clair, pas de blocage', async () => {
    const app = await open({ local: await copiedStore() });
    app.http.expectOne(BOARDS).flush([summary(1)]);
    const missing = { status: 404, statusText: 'Not Found' };
    await app.waitFor(() =>
      app.http.expectOne(`${BOARDS}/1/snapshot`).flush({ error: 'x' }, missing),
    );
    await app.waitFor(() => app.http.expectOne(`${BOARDS}/1`).flush(board(1)));

    await app.waitFor(() =>
      expect(app.text('sync-status')).toContain('Le serveur doit être mis à jour'),
    );
    expect(titles()).toEqual(['Tableau 1']);
  });

  it('SC-MOB-029 session refusée : « Reconnectez-vous », tableaux lisibles, aucun appel', async () => {
    const app = await open({ local: await copiedStore(), secure: signedIn(jwt(-1)) });

    await app.waitFor(() => expect(app.text('sync-status')).toContain('Reconnectez-vous'));
    expect(titles()).toEqual(['Tableau 1', 'Tableau 2']);
    app.http.expectNone(() => true);
  });

  it('SC-MOB-047 base illisible : proposer d’effacer et de resynchroniser, session gardée', async () => {
    const local = await copiedStore();
    const broken = vi.spyOn(local, 'boards').mockRejectedValue(new LocalStoreUnreadableError());
    const app = await open({ local });
    await app.waitFor(() => app.get('storage-unreadable'));
    expect(app.get('storage-unreadable').getAttribute('role')).toBe('alert');
    expect(app.local.destroyed).toBe(0);
    app.http.match(() => true).forEach((r) => !r.cancelled && r.error(new ProgressEvent('error')));

    broken.mockRestore();
    await app.click('storage-reset');
    await app.waitFor(() => app.http.expectOne(BOARDS).flush([summary(7)]));

    await app.waitFor(() => expect(titles()).toEqual(['Tableau 7']));
    expect(app.local.destroyed).toBe(1);
    expect(app.secure.values.has('taskora.token')).toBe(true);
    expect(app.query('storage-unreadable')).toBeNull();
  });

  it('SC-MOB-047 effacement impossible : message, nouvel essai possible, pas d’écran bloqué', async () => {
    const local = await copiedStore();
    vi.spyOn(local, 'boards').mockRejectedValue(new LocalStoreUnreadableError());
    local.failDestroy = true;
    const app = await open({ local });
    await app.waitFor(() => app.get('storage-reset'));

    await app.click('storage-reset');

    await app.waitFor(() => expect(app.text('storage-error')).toContain('réglages Android'));
    expect((app.get('storage-reset') as HTMLButtonElement).disabled).toBe(false);
    await app.click('open-settings');
    await app.waitFor(() => expect(app.router.url).toBe('/reglages'));
  });

  it('bouton retour d’Android à la racine : l’application passe à l’arrière-plan', async () => {
    const app = await open({ local: await copiedStore(snapshot(1)) });
    const back = () => {
      document.dispatchEvent(new Event('backbutton'));
      return app.settle();
    };

    await back();

    // Ionic garde dans le document les écouteurs des applications des tests précédents.
    expect(app.device.minimized).toBeGreaterThan(0);
  });
});
