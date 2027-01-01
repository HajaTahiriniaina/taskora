import { TestBed } from '@angular/core/testing';
import { CardDetail, CustomField } from '@taskora/core/models';

import { FakeDeviceEvents, FakeFileStore, USER } from '../../../../testing/fakes';
import { attachment, card, snapshot } from '../../../../testing/fixtures';
import {
  cleanDocument,
  copiedStore,
  Options,
  signedIn,
  startApp,
} from '../../../../testing/harness';
import { FilesService, KeepFailure, KeepFileError } from '../../core/files.service';
import { StoredFile } from '../../core/local-store';

describe('Carte en lecture', () => {
  const URL = '/tableaux/1/cartes/101';

  async function open(changes: Partial<CardDetail> = {}, options: Options = {}) {
    const device = new FakeDeviceEvents();
    device.online.set(false);
    const local = await copiedStore(snapshot(1, [card(101, 11, changes)]));
    const app = await startApp(URL, { device, local, secure: signedIn(), ...options });
    await app.waitFor(() => app.get('card-title'));
    return app;
  }

  const kept = (changes: Partial<StoredFile> = {}): StoredFile => ({
    boardId: 1,
    cardId: 101,
    kind: 'kept',
    mime: 'application/pdf',
    name: 'devis-5.pdf',
    path: 'kept/5/devis-5.pdf',
    size: 1200,
    source: '/uploads/cle-5.pdf',
    usedAt: 1,
    ...changes,
  });

  async function withKept(file: StoredFile) {
    const files = new FakeFileStore();
    await files.append(file.path, new Uint8Array(file.size));
    const local = await copiedStore(
      snapshot(1, [
        card(101, 11, {
          attachments: [
            attachment(5, {
              image: file.mime.startsWith('image/'),
              mime: file.mime,
              url: file.source,
            }),
          ],
        }),
      ]),
    );
    await local.saveFile(local.generation, file);
    return { files, local };
  }

  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
  });

  it('SC-MOB-040 hors ligne : toute la carte, commentaires compris, sans aucun appel', async () => {
    const app = await open({
      assignees: [USER],
      checklist: [
        { content: 'Commander', done: true, id: 1, position: 0 },
        { content: 'Poser', done: false, id: 2, position: 1 },
      ],
      checklistDone: 1,
      checklistTotal: 2,
      comments: [
        {
          author: { ...USER, name: 'Dominique Roy' },
          content: '<p>Vu sur <strong>place</strong></p>',
          createdAt: '2026-12-20T09:00:00+00:00',
          id: 9,
        },
      ],
      customValues: { 7: 'B12', 8: 'p1' },
      description: '**Important**',
      dueDate: '2020-01-05T10:00:00+00:00',
      labelIds: [5],
      priority: 'urgent',
      title: 'Poser le tableau',
    });

    expect(app.text('card-title')).toContain('Poser le tableau');
    await app.waitFor(() =>
      expect(app.get('card-description').querySelector('strong')?.textContent).toBe('Important'),
    );
    const text = document.body.textContent!;
    for (const part of [
      'À faire',
      'Électricité',
      'Camille Martin',
      'Urgente',
      'En retard',
      'B12',
      'Étude',
      'Commander',
      '1/2',
      'Dominique Roy',
    ]) {
      expect(text).toContain(part);
    }
    expect(app.get('comment-9').querySelector('strong')?.textContent).toBe('place');
    const [done, todo] = [...document.querySelectorAll('[data-testid="card-checklist"] li')];
    expect(done.textContent).toContain('Terminé');
    expect(todo.textContent).toContain('À faire');
    app.http.expectNone(() => true);
  });

  it('lecture seule : ni champ de saisie ni bouton qui modifierait la carte', async () => {
    const app = await open({
      checklist: [{ content: 'Commander', done: false, id: 1, position: 0 }],
      description: '<ul data-type="taskList"><li data-checked="true">Fait</li></ul>',
    });
    await app.settle();

    const page = app.get('card-title').closest('.ion-page')!;
    expect(
      page.querySelectorAll('textarea, select, input:not([disabled]), [contenteditable]').length,
    ).toBe(0);
  });

  it('SC-MOB-048 carte sans contenu : le dire ; carte absente : retour proposé', async () => {
    const app = await open();
    expect(app.text('card-description')).toContain('Aucune description');
    expect(app.text('card-comments')).toContain('Aucun commentaire');
    cleanDocument();
    TestBed.resetTestingModule();

    const missing = await startApp('/tableaux/1/cartes/999', {
      local: await copiedStore(),
      secure: signedIn(),
    });
    await missing.waitFor(() =>
      expect(missing.text('card-missing')).toContain('n’est plus disponible'),
    );
  });

  it('SC-MOB-046 pièce jointe gardée : ouverte hors ligne par une autre application', async () => {
    const app = await open({}, await withKept(kept()));
    await app.waitFor(() => expect(app.text('attachment-5')).toContain('Gardé hors ligne'));

    await app.click('open-5');

    expect(app.files.opened).toEqual([{ mime: 'application/pdf', path: 'kept/5/devis-5.pdf' }]);
    app.http.expectNone(() => true);
  });

  it('SC-MOB-046 image gardée : ouverte dans l’application', async () => {
    const image = kept({ mime: 'image/png', name: 'a.png', path: 'kept/5/a.png' });
    const app = await open({}, await withKept(image));
    await app.waitFor(() => app.get('open-5'));

    await app.click('open-5');

    await app.waitFor(() =>
      expect(app.get('image-viewer').querySelector('img')?.src).toBe(
        'https://localhost/_capacitor_file_/kept/5/a.png',
      ),
    );
    expect(app.get('image-viewer').getAttribute('role')).toBe('dialog');
    expect(app.files.opened).toEqual([]);
    document.dispatchEvent(new Event('backbutton'));
    await app.waitFor(() => expect(app.query('image-viewer')).toBeNull());
    expect(app.router.url).toBe(URL);
  });

  it('SC-MOB-046 aucune application pour ce fichier : message, rien ne casse', async () => {
    const stores = await withKept(kept());
    stores.files.noViewer = true;
    const app = await open({}, stores);
    await app.waitFor(() => app.get('open-5'));

    await app.click('open-5');

    await app.waitFor(() => expect(app.text('file-error-5')).toContain('Aucune application'));
  });

  it('SC-MOB-045 garder hors ligne, puis retirer', async () => {
    const app = await open({ attachments: [attachment(5)] });
    const service = TestBed.inject(FilesService);
    let finish!: () => void;
    const keep = vi.spyOn(service, 'keep').mockReturnValue(new Promise((r) => (finish = r)));

    await app.click('keep-5');

    expect(keep).toHaveBeenCalledWith(1, 101, attachment(5));
    expect(app.text('attachment-5')).toContain('Téléchargement');
    finish();
    await app.waitFor(() => app.get('keep-5'));
  });

  it.each<[KeepFailure, string]>([
    ['too-big', '25 Mo'],
    ['full', '500 Mo'],
    ['offline', 'connexion'],
    ['refused', 'Reconnectez-vous'],
    ['gone', 'n’existe plus'],
    ['incomplete', 'incomplet'],
    ['disk', 'place'],
    ['server', 'serveur'],
    ['unavailable', 'ici'],
  ])('SC-MOB-045 échec « %s » : message clair, annoncé', async (reason, expected) => {
    const app = await open({ attachments: [attachment(5)] });
    vi.spyOn(TestBed.inject(FilesService), 'keep').mockRejectedValue(new KeepFileError(reason));

    await app.click('keep-5');

    await app.waitFor(() => expect(app.text('file-error-5')).toContain(expected));
    expect(app.get('file-error-5').getAttribute('role')).toBe('alert');
  });

  it('SC-MOB-049 mode navigateur : « non disponible ici », sans bouton', async () => {
    const files = Object.assign(new FakeFileStore(), { available: false });
    const app = await open({ attachments: [attachment(5)] }, { files });
    await app.settle();

    expect(app.query('keep-5')).toBeNull();
    expect(app.text('attachment-5')).toContain('non disponibles ici');
  });

  it('SC-MOB-044 lien d’un champ : ouvert hors de l’application, adresse dangereuse inerte', async () => {
    const field = (id: number, name: string): CustomField => ({
      id,
      name,
      options: [],
      position: id,
      showOnCard: false,
      type: 'url',
    });
    const local = await copiedStore(
      snapshot(
        1,
        [
          card(101, 11, {
            customValues: { 1: 'https://exemple.test/a', 2: 'javascript:alert(1)' },
          }),
        ],
        { customFields: [field(1, 'Site'), field(2, 'Piège')] },
      ),
    );
    const app = await open({}, { local });

    await app.click('field-link-1');

    expect(app.links.opened).toEqual(['https://exemple.test/a']);
    expect(app.query('field-link-2')).toBeNull();
    expect(app.router.url).toBe(URL);
  });
});
