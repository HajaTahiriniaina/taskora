// SC-MOB-045, 046 et 050 : fichiers gardés sur le téléphone.
import { TestBed } from '@angular/core/testing';
import { Attachment } from '@taskora/core/models';

import {
  FakeFileStore,
  FakeLocalStore,
  FakeSecureStore,
  jwt,
  SERVER,
} from '../../../testing/fakes';
import { attachment, card, snapshot, summary } from '../../../testing/fixtures';
import { Options, providers, signedIn } from '../../../testing/harness';
import { MAX_FILE, MAX_IMAGE, MAX_TOTAL } from './file-store';
import { FilesService, KeepFileError, NATIVE_GET } from './files.service';
import { StoredFile } from './local-store';
import { FETCH, SessionService } from './session.service';

const MB = 1024 * 1024;

interface Call {
  init: RequestInit;
  url: string;
}

describe('FilesService', () => {
  let calls: Call[];
  let reply: (call: Call) => Promise<Response> | Response;
  let images: { headers: Record<string, string>; url: string }[];
  let imageReply: (url: string) => {
    data: string;
    headers: Record<string, string>;
    status: number;
  };

  const ok = (data = btoa('image')) => ({ data, headers: {}, status: 200 });

  async function start(options: Options = {}) {
    const stores = providers({ secure: signedIn(), ...options });
    TestBed.overrideProvider(FETCH, {
      useValue: (url: string, init: RequestInit) => {
        const call = { init, url };
        calls.push(call);
        return Promise.resolve(call).then(reply);
      },
    });
    TestBed.overrideProvider(NATIVE_GET, {
      useValue: async (url: string, headers: Record<string, string>) => {
        images.push({ headers, url });
        return imageReply(url);
      },
    });
    await TestBed.inject(SessionService).restore();
    const { local } = stores;
    await local.saveBoards(local.generation, [summary(1), summary(2)]);
    const service = TestBed.inject(FilesService);
    await service.load();
    return { ...stores, service, session: TestBed.inject(SessionService) };
  }

  type App = Awaited<ReturnType<typeof start>>;

  const body = (...sizes: number[]) =>
    new ReadableStream<Uint8Array<ArrayBuffer>>({
      start(controller) {
        sizes.forEach((size) => controller.enqueue(new Uint8Array(size)));
        controller.close();
      },
    });
  const keep = (app: App, file: Attachment) => app.service.keep(1, 101, file);
  const reason = (promise: Promise<unknown>) =>
    promise.then(
      () => 'aucune erreur',
      (error: unknown) => (error instanceof KeepFileError ? error.reason : error),
    );

  /** Fiche et fichier déjà gardés. */
  async function add(app: App, path: string, changes: Partial<StoredFile>) {
    await app.files.append(path, new Uint8Array(1));
    await app.local.saveFile(app.local.generation, {
      boardId: 2,
      cardId: 201,
      kind: 'thumb',
      mime: 'image/webp',
      name: path,
      path,
      size: MB,
      source: `/uploads/${path}`,
      usedAt: 1,
      ...changes,
    });
    await app.service.load();
  }

  beforeEach(() => {
    calls = [];
    images = [];
    reply = () => new Response(body(700, 500));
    imageReply = () => ok();
  });

  afterEach(() => vi.restoreAllMocks());

  it('SC-MOB-043 sans compte, la base n’est pas ouverte : elle serait recréée après l’effacement', async () => {
    const app = await start();
    const files = vi.spyOn(app.local, 'files');

    await app.session.logout();
    TestBed.tick();
    await app.service.load();

    expect(files).not.toHaveBeenCalled();
  });

  it.each([
    ['sans compte', { secure: new FakeSecureStore() }],
    ['sans stockage de fichiers (navigateur)', { files: new FakeFileStore(false) }],
  ])('%s : les fichiers sont relus une fois, pas en boucle', async (_, options) => {
    const app = await start(options);
    const load = vi.spyOn(app.service, 'load');

    for (let i = 0; i < 10; i++) {
      TestBed.tick();
      await new Promise((resolve) => setTimeout(resolve, 0));
    }

    expect(load.mock.calls.length).toBeLessThanOrEqual(1);
  });

  it('SC-MOB-046 pièce jointe gardée : contenu lu avec le jeton, sans redirection ni cache', async () => {
    const token = jwt();
    const app = await start({ secure: signedIn(token) });

    await keep(app, attachment(5, { size: 1200 }));

    expect(calls).toHaveLength(1);
    expect(calls[0].url).toBe(`${SERVER}/api/attachments/5/content`);
    expect(new Headers(calls[0].init.headers).get('Authorization')).toBe(`Bearer ${token}`);
    expect(calls[0].init).toMatchObject({ credentials: 'omit', redirect: 'error' });
    expect([...app.files.values]).toEqual([['kept/5/devis-5.pdf', 1200]]);
    expect(app.service.kept(5)).toMatchObject({
      boardId: 1,
      cardId: 101,
      kind: 'kept',
      mime: 'application/pdf',
      name: 'devis-5.pdf',
      size: 1200,
    });
    expect(app.service.usedBytes()).toBe(1200);
  });

  it('SC-MOB-046 fichier gardé ouvert ailleurs, sans réseau ; retiré à la demande', async () => {
    const app = await start();
    await keep(app, attachment(5, { size: 1200 }));
    calls = [];

    await app.service.open(app.service.kept(5)!);

    expect(app.files.opened).toEqual([{ mime: 'application/pdf', path: 'kept/5/devis-5.pdf' }]);
    expect(calls).toEqual([]);
    await app.service.release(app.service.kept(5)!);
    expect(app.files.values.size).toBe(0);
    expect(app.service.kept(5)).toBeNull();
    expect(await app.local.files()).toEqual([]);
  });

  it.each([
    ['../../databases/taskoraSQLite.db', 'kept/5/databases_taskoraSQLite.db'],
    ['Devis été #2 100%.pdf', 'kept/5/Devis_ete_2_100_.pdf'],
    ['.htaccess', 'kept/5/htaccess'],
    ['???', 'kept/5/fichier'],
    [`${'a'.repeat(300)}.pdf`, `kept/5/${'a'.repeat(96)}.pdf`],
  ])('SC-MOB-050 nom « %s » : chemin sans danger, nom affiché intact', async (name, path) => {
    const app = await start();

    await keep(app, attachment(5, { name, size: 1200 }));

    expect([...app.files.values.keys()]).toEqual([path]);
    expect(app.service.kept(5)!.name).toBe(name);
  });

  it('SC-MOB-045 plus de 25 Mo annoncés : refusé sans rien télécharger', async () => {
    const app = await start();

    await expect(reason(keep(app, attachment(5, { size: MAX_FILE + 1 })))).resolves.toBe('too-big');

    expect(MAX_FILE).toBe(25 * MB);
    expect(calls).toEqual([]);
    expect(app.files.values.size).toBe(0);
  });

  it('SC-MOB-045 plus gros qu’annoncé : arrêté en cours de route, rien de gardé', async () => {
    const app = await start();
    let pulled = 0;
    let cancelled = false;
    reply = () =>
      new Response(
        new ReadableStream({
          cancel: () => void (cancelled = true),
          pull(controller) {
            pulled++;
            controller.enqueue(new Uint8Array(MB));
          },
        }),
      );

    await expect(reason(keep(app, attachment(5, { size: 2 * MB })))).resolves.toBe('incomplete');

    expect(pulled).toBeLessThan(8);
    expect(cancelled).toBe(true);
    expect(app.files.values.size).toBe(0);
    expect(app.service.kept(5)).toBeNull();
  });

  it.each<[string, () => Promise<Response> | Response, string]>([
    ['coupé au milieu', () => new Response(body(700)), 'incomplete'],
    [
      'réseau perdu pendant la lecture',
      () =>
        new Response(
          new ReadableStream({
            start(controller) {
              controller.enqueue(new Uint8Array(700));
              controller.error(new TypeError('network error'));
            },
          }),
        ),
      'offline',
    ],
    ['serveur injoignable', () => Promise.reject(new TypeError('Failed to fetch')), 'offline'],
    ['403', () => new Response(null, { status: 403 }), 'gone'],
    ['404', () => new Response(null, { status: 404 }), 'gone'],
    ['503', () => new Response(null, { status: 503 }), 'server'],
  ])('SC-MOB-045 %s : message, aucun fichier partiel', async (_, response, expected) => {
    const app = await start();
    reply = response;

    await expect(reason(keep(app, attachment(5, { size: 1200 })))).resolves.toBe(expected);

    expect(app.files.values.size).toBe(0);
    expect(await app.local.files()).toEqual([]);
  });

  it('SC-MOB-045 disque plein : message, aucun fichier partiel', async () => {
    const app = await start();
    app.files.freeBytes = 600;

    await expect(reason(keep(app, attachment(5, { size: 1200 })))).resolves.toBe('disk');

    expect(app.files.values.size).toBe(0);
  });

  it('SC-MOB-029 jeton refusé : renouvelé une fois, puis téléchargement repris', async () => {
    const app = await start();
    vi.spyOn(app.session, 'renewed').mockResolvedValue('jeton-neuf');
    reply = ({ init }) =>
      new Headers(init.headers).get('Authorization') === 'Bearer jeton-neuf'
        ? new Response(body(1200))
        : new Response(null, { status: 401 });

    await keep(app, attachment(5, { size: 1200 }));

    expect(calls).toHaveLength(2);
    expect(app.service.kept(5)).not.toBeNull();
  });

  it('SC-MOB-045 500 Mo : les miniatures les plus anciennes partent d’abord, jamais un fichier gardé', async () => {
    const app = await start();
    await add(app, 'kept/9/gros.pdf', { kind: 'kept', size: MAX_TOTAL - 3 * MB, usedAt: 0 });
    await add(app, 'thumbs/vieille', { usedAt: 10 });
    await add(app, 'thumbs/moyenne', { usedAt: 20 });
    await add(app, 'thumbs/recente', { usedAt: 30 });
    reply = () => new Response(body(MB, MB));

    await keep(app, attachment(5, { size: 2 * MB }));

    expect((await app.local.files()).map((f) => f.path)).toEqual([
      'kept/5/devis-5.pdf',
      'kept/9/gros.pdf',
      'thumbs/recente',
    ]);
    expect(app.files.values.has('thumbs/vieille')).toBe(false);
    expect(app.service.usedBytes()).toBe(MAX_TOTAL);
  });

  it('SC-MOB-045 500 Mo de fichiers gardés : refusé, rien d’effacé', async () => {
    const app = await start();
    await add(app, 'kept/9/gros.pdf', { kind: 'kept', size: MAX_TOTAL - MB });
    await add(app, 'thumbs/une', { size: 100 });

    await expect(reason(keep(app, attachment(5, { size: 2 * MB })))).resolves.toBe('full');

    expect((await app.local.files()).map((f) => f.path)).toEqual(['kept/9/gros.pdf', 'thumbs/une']);
    expect(calls).toEqual([]);
  });

  /** Tableau 1 copié avec ces miniatures. */
  async function withImages(app: App, ...names: string[]) {
    await app.local.replaceBoard(
      app.local.generation,
      snapshot(1, [
        card(101, 11, {
          attachments: names.map((name, i) =>
            attachment(i + 1, { image: true, thumbUrl: `/uploads/${name}` }),
          ),
        }),
      ]),
      null,
      1,
    );
  }

  it('SC-MOB-045 miniatures téléchargées d’elles-mêmes, sans jeton, une seule fois', async () => {
    const app = await start();
    await withImages(app, 'ab/un.webp', 'ab/deux.webp');

    await app.service.fetchImages(1, true);
    await app.service.fetchImages(1, true);

    expect(images.map((i) => i.url).sort()).toEqual([
      `${SERVER}/uploads/ab/deux.webp`,
      `${SERVER}/uploads/ab/un.webp`,
    ]);
    expect(JSON.stringify(images)).not.toMatch(/authorization|bearer/i);
    expect(images[0].headers).toEqual({ Range: `bytes=0-${MAX_IMAGE - 1}` });
    expect(app.service.image('/uploads/ab/un.webp')).toBe(
      'https://localhost/_capacitor_file_/thumbs/ab_un.webp',
    );
    expect(app.service.image('/uploads/inconnue.webp')).toBeNull();
  });

  it('SC-MOB-045 redirection vers le stockage : suivie une fois, en HTTPS, sans jeton', async () => {
    const app = await start();
    await withImages(app, 'un.webp');
    imageReply = (url) =>
      url.startsWith(SERVER)
        ? { data: '', headers: { location: 'https://s3.test/un?signature=x' }, status: 302 }
        : ok();

    await app.service.fetchImages(1, true);

    expect(images.map((i) => i.url)).toEqual([
      `${SERVER}/uploads/un.webp`,
      'https://s3.test/un?signature=x',
    ]);
    expect(JSON.stringify(images)).not.toMatch(/authorization|bearer/i);
    expect(app.service.image('/uploads/un.webp')).not.toBeNull();
  });

  it.each<[string, (url: string) => ReturnType<typeof imageReply>]>([
    [
      'redirection en clair',
      () => ({ data: '', headers: { Location: 'http://s3.test/a' }, status: 302 }),
    ],
    [
      'redirection vers un fichier',
      () => ({ data: '', headers: { Location: 'file:///x' }, status: 302 }),
    ],
    ['boucle', (url) => ({ data: '', headers: { Location: `${url}x` }, status: 307 })],
    ['404', () => ({ data: 'absent', headers: {}, status: 404 })],
    [
      'trop grosse',
      () => ({
        data: btoa('debut'),
        headers: { 'Content-Range': `bytes 0-4/${MAX_IMAGE + 1}` },
        status: 206,
      }),
    ],
    ['vide', () => ok('')],
  ])('SC-MOB-045 miniature, %s : ignorée, rien de gardé', async (_, response) => {
    const app = await start();
    await withImages(app, 'un.webp');
    imageReply = response;

    await expect(app.service.fetchImages(1, true)).resolves.toBeUndefined();

    expect(images.length).toBeLessThanOrEqual(2);
    expect(app.files.values.size).toBe(0);
    expect(await app.local.files()).toEqual([]);
  });

  it('SC-MOB-045 miniature retirée du tableau : effacée ; un fichier gardé ne l’est pas', async () => {
    const app = await start();
    await withImages(app, 'un.webp', 'deux.webp');
    await app.service.fetchImages(1, true);
    await keep(app, attachment(5, { size: 1200 }));
    await withImages(app, 'deux.webp');

    await app.service.fetchImages(1, true);

    expect([...app.files.values.keys()].sort()).toEqual(['kept/5/devis-5.pdf', 'thumbs/deux.webp']);
  });

  it('SC-MOB-045 place manquante : seul le tableau ouvert remplace d’anciennes miniatures', async () => {
    const app = await start();
    await add(app, 'kept/9/gros.pdf', { kind: 'kept', size: MAX_TOTAL - MB });
    await add(app, 'thumbs/vieille', { size: MB, usedAt: 1 });
    await withImages(app, 'un.webp');

    await app.service.fetchImages(1, false);
    expect(app.files.values.has('thumbs/vieille')).toBe(true);
    expect(app.service.image('/uploads/un.webp')).toBeNull();

    await app.service.fetchImages(1, true);
    expect(app.files.values.has('thumbs/vieille')).toBe(false);
    expect(app.service.image('/uploads/un.webp')).not.toBeNull();
  });

  it('SC-MOB-042 au démarrage : fichiers partiels ou inconnus effacés, fiches sans fichier aussi', async () => {
    const local = new FakeLocalStore();
    const files = new FakeFileStore();
    const app = await start({ files, local });
    await add(app, 'kept/1/bon.pdf', { kind: 'kept' });
    await add(app, 'kept/2/perdu.pdf', { kind: 'kept' });
    await files.remove('kept/2/perdu.pdf');
    await files.append('tmp/partiel', new Uint8Array(3));
    await files.append('thumbs/inconnue', new Uint8Array(3));

    await app.service.sweep();

    expect([...files.values.keys()]).toEqual(['kept/1/bon.pdf']);
    expect((await local.files()).map((f) => f.path)).toEqual(['kept/1/bon.pdf']);
  });

  it('SC-MOB-043 déconnexion pendant un téléchargement : aucun fichier ne reste', async () => {
    const app = await start();
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    reply = () =>
      new Response(
        new ReadableStream({
          async start(controller) {
            controller.enqueue(new Uint8Array(700));
            await gate;
            controller.enqueue(new Uint8Array(500));
            controller.close();
          },
        }),
      );
    const result = reason(keep(app, attachment(5, { size: 1200 })));
    await vi.waitFor(() => expect(calls).toHaveLength(1));

    await app.session.logout();
    release();
    await result;

    expect(app.files.values.size).toBe(0);
    expect(await app.local.files()).toEqual([]);
  });

  it('SC-MOB-049 mode navigateur : images du serveur, rien à garder', async () => {
    const files = new FakeFileStore();
    Object.assign(files, { available: false });
    const app = await start({ files });
    await withImages(app, 'un.webp');

    await app.service.fetchImages(1, true);

    expect(images).toEqual([]);
    expect(app.service.available).toBe(false);
    expect(app.service.image('/uploads/un.webp')).toBe(`${SERVER}/uploads/un.webp`);
    await expect(reason(keep(app, attachment(5)))).resolves.toBe('unavailable');
  });
});
