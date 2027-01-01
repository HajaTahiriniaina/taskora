import { FakeDeviceEvents, SERVER, USER } from '../../../../testing/fakes';
import { attachment, card, snapshot, summary } from '../../../../testing/fixtures';
import {
  cleanDocument,
  copiedStore,
  Options,
  signedIn,
  startApp,
} from '../../../../testing/harness';

const SNAPSHOT = `${SERVER}/api/boards/1/snapshot`;

describe('Tableau', () => {
  const offline = () => {
    const device = new FakeDeviceEvents();
    device.online.set(false);
    return device;
  };
  const open = (options: Options = {}, url = '/tableaux/1') =>
    startApp(url, { device: offline(), secure: signedIn(), ...options });

  const cards = () =>
    [...document.querySelectorAll('.ion-page:not(.ion-page-hidden) [data-card]')].map((el) =>
      Number(el.getAttribute('data-card')),
    );

  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
  });

  it('SC-MOB-040 hors ligne : listes et cartes de la base, dans l’ordre, avec leur contenu', async () => {
    const rich = card(101, 11, {
      assignees: [USER],
      attachmentCount: 1,
      attachments: [attachment(1)],
      checklistDone: 1,
      checklistTotal: 3,
      commentCount: 4,
      customValues: { 7: 'B12', 8: 'p1' },
      description: '<p>Texte</p>',
      dueDate: '2020-01-05T10:00:00+00:00',
      labelIds: [5],
      priority: 'high',
      title: 'Poser le tableau',
    });
    const local = await copiedStore(snapshot(1, [rich, card(102, 11), card(103, 12)]));
    const app = await open({ local });

    await app.waitFor(() => expect(cards()).toEqual([101, 102, 103]));
    expect(app.text('board-title')).toBe('Tableau 1');
    expect(app.text('list-11')).toContain('À faire');
    expect(app.text('list-count-11')).toContain('2');
    const face = app.text('card-101');
    for (const part of ['Poser le tableau', '#101', 'Électricité', 'Lot B12', '1/3', '5 janv.']) {
      expect(face).toContain(part);
    }
    expect(face).not.toContain('Étude');
    const label = app.get('card-101').getAttribute('aria-label') ?? '';
    for (const part of ['Poser le tableau', 'Priorité haute', 'En retard', '4 commentaires']) {
      expect(label).toContain(part);
    }
    app.http.expectNone(() => true);
  });

  it('recherche locale : texte, sans accents ni majuscules, et numéro', async () => {
    const local = await copiedStore(
      snapshot(1, [
        card(101, 11, { title: 'Câblage électrique' }),
        card(102, 11, { title: 'Peinture' }),
        card(103, 12, { title: 'Réception' }),
      ]),
    );
    const app = await open({ local });
    await app.waitFor(() => expect(cards()).toHaveLength(3));

    await app.fill('board-search', 'ELECTRIQUE');
    await app.waitFor(() => expect(cards()).toEqual([101]));
    expect(app.text('list-count-11')).toContain('1');

    await app.fill('board-search', 'introuvable');
    await app.waitFor(() => expect(app.text('board-search-empty')).toContain('Aucune carte'));

    await app.fill('board-search', '');
    await app.waitFor(() => expect(cards()).toHaveLength(3));
  });

  it('SC-MOB-051 2 000 cartes : quelques dizaines seulement lues et affichées, toutes accessibles', async () => {
    const many = Array.from({ length: 2000 }, (_, i) =>
      card(1000 + i, 11, { position: i, title: `Carte ${i}` }),
    );
    const local = await copiedStore(snapshot(1, many));
    const read = vi.spyOn(local, 'cards');
    const app = await open({ local });
    await app.waitFor(() => expect(cards().length).toBeGreaterThan(3));

    expect(cards()[0]).toBe(1000);
    expect(cards().length).toBeLessThan(40);
    expect(app.text('list-count-11')).toContain('2000');
    for (const [, , page] of read.mock.calls) {
      expect(page.limit).toBeLessThanOrEqual(50);
    }
    expect(read.mock.calls.length).toBeLessThan(5);

    const scroller = app.get('list-scroll-11');
    scroller.scrollTop = 1e7;
    scroller.dispatchEvent(new Event('scroll'));

    await app.waitFor(() => expect(cards()).toContain(2999));
    expect(cards()).not.toContain(1000);
    expect(cards().length).toBeLessThan(40);
    expect(app.get('card-2999').closest('[role="listitem"]')?.getAttribute('aria-posinset')).toBe(
      '2000',
    );
  });

  it('SC-MOB-041 à l’ouverture le tableau est mis à jour, l’écran suit la base', async () => {
    const app = await open({ device: new FakeDeviceEvents(), local: await copiedStore() });
    await app.waitFor(() => expect(cards()).toEqual([101, 102]));
    const request = await vi.waitFor(() => {
      app.http.match(`${SERVER}/api/boards`).forEach((r) => r.flush([summary(1), summary(2)]));
      return app.http.expectOne(SNAPSHOT);
    });

    request.flush(snapshot(1, [card(555, 11)]));

    await app.waitFor(() => expect(cards()).toEqual([555]));
  });

  it('SC-MOB-041 accès retiré pendant la lecture : tableau indisponible, retour aux tableaux', async () => {
    const app = await open({ device: new FakeDeviceEvents(), local: await copiedStore() });
    const request = await vi.waitFor(() => {
      app.http.match(`${SERVER}/api/boards`).forEach((r) => r.flush([summary(1), summary(2)]));
      return app.http.expectOne(SNAPSHOT);
    });
    request.flush({ error: 'x' }, { status: 403, statusText: 'Forbidden' });

    await app.waitFor(() => expect(app.text('board-missing')).toContain('n’est plus disponible'));
    expect(cards()).toEqual([]);
    await app.click('board-back');
    await app.waitFor(() => expect(app.router.url).toBe('/tableaux'));
  });

  it('SC-MOB-048 tableau connu mais pas encore copié : expliqué', async () => {
    const app = await open({ local: await copiedStore() }, '/tableaux/2');

    await app.waitFor(() =>
      expect(app.text('board-pending')).toContain('pas encore sur ce téléphone'),
    );
    expect(app.text('board-title')).toBe('Tableau 2');
  });

  it('SC-MOB-048 tableau sans liste, liste sans carte : dit en toutes lettres', async () => {
    const empty = await open({ local: await copiedStore(snapshot(1, [], { lists: [] })) });
    await empty.waitFor(() => expect(empty.text('board-empty')).toContain('aucune liste'));
  });

  it('SC-MOB-048 liste vide', async () => {
    const app = await open({ local: await copiedStore(snapshot(1, [card(101, 11)])) });

    await app.waitFor(() => expect(app.text('list-12')).toContain('Aucune carte'));
  });

  it.each(['abc', '0', '-1', '1.5'])('adresse invalide (%s) : tableau indisponible', async (id) => {
    const app = await open({ local: await copiedStore() }, `/tableaux/${id}`);

    await app.waitFor(() => expect(app.text('board-missing')).toContain('n’est plus disponible'));
  });

  it('ouvrir une carte, puis bouton retour d’Android : retour au tableau', async () => {
    const app = await open({ local: await copiedStore() });
    await app.waitFor(() => expect(cards()).toEqual([101, 102]));

    await app.click('card-101');
    await app.waitFor(() => {
      expect(app.router.url).toBe('/tableaux/1/cartes/101');
      expect(app.text('card-title')).toContain('Carte 101');
    });
    document.dispatchEvent(new Event('backbutton'));

    await app.waitFor(() => expect(app.router.url).toBe('/tableaux/1'));
    expect(app.device.minimized).toBe(0);
  });
});
