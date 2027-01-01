// Copies de tableaux dans SQLite : transaction, requêtes préparées, migrations, base illisible.
import { TestBed } from '@angular/core/testing';

import { FakeSecureStore } from '../../../testing/fakes';
import { card, snapshot, summary } from '../../../testing/fixtures';
import { FakeDevice, FakeSqliteConnection } from '../../../testing/sqlite-fake';
import {
  CapacitorLocalStore,
  DATABASE_REMOVER,
  FILE_HEAD_READER,
  SQLITE_CONNECTION,
} from './capacitor-local-store';
import { LocalStoreUnreadableError } from './local-store';
import { SecureStore } from './secure-store';

const KEY = 'taskora.db-key';
const all = { limit: 50, offset: 0, search: '' };

describe('CapacitorLocalStore, copies de tableaux', () => {
  let device: FakeDevice;
  let secure: FakeSecureStore;

  function start() {
    TestBed.resetTestingModule();
    const sqlite = new FakeSqliteConnection(device);
    TestBed.configureTestingModule({
      providers: [
        CapacitorLocalStore,
        { provide: SQLITE_CONNECTION, useValue: sqlite },
        { provide: FILE_HEAD_READER, useValue: device.readHead },
        { provide: DATABASE_REMOVER, useValue: device.remove },
        { provide: SecureStore, useValue: secure },
      ],
    });
    return { sqlite, store: TestBed.inject(CapacitorLocalStore) };
  }

  async function copied() {
    const app = start();
    await app.store.saveBoards(app.store.generation, [summary(1)]);
    await app.store.replaceBoard(app.store.generation, snapshot(1), 'ancien', 1);
    return app;
  }

  const contents = async (store: CapacitorLocalStore) => ({
    cards: [...(await store.cards(1, 11, all)), ...(await store.cards(1, 12, all))].map(
      (c) => c.id,
    ),
    copy: await store.boardCopy(1),
  });

  beforeEach(() => {
    device = new FakeDevice();
    secure = new FakeSecureStore();
  });

  it('SC-MOB-042 une copie = un seul appel natif, donc une seule transaction', async () => {
    const { sqlite, store } = await copied();
    sqlite.calls.length = 0;

    await store.replaceBoard(
      store.generation,
      snapshot(
        1,
        Array.from({ length: 300 }, (_, i) => card(1000 + i, 11)),
      ),
      'nouveau',
      2,
    );

    const writes = sqlite.calls.filter((c) => ['execute', 'executeSet', 'run'].includes(c.name));
    expect(writes.map((c) => c.name)).toEqual(['executeSet']);
    expect(writes[0].args[1]).toBe(true);
  });

  it.each([1, 2, 3, 5])(
    'SC-MOB-042 application tuée ou disque plein à l’instruction %i : ancienne copie entière',
    async (at) => {
      const first = await copied();
      const before = await contents(first.store);
      device.failAtStatement = at;

      await expect(
        first.store.replaceBoard(
          first.store.generation,
          snapshot(1, [card(900, 11), card(901, 12), card(902, 12)]),
          'nouveau',
          2,
        ),
      ).rejects.toBeDefined();

      device.failAtStatement = 0;
      await expect(contents(first.store)).resolves.toEqual(before);
      await expect(contents(start().store)).resolves.toEqual(before);
    },
  );

  it('SC-MOB-044 valeurs liées une à une : rien du serveur dans le SQL', async () => {
    const { sqlite, store } = await copied();
    sqlite.calls.length = 0;
    const hostile = `x'); DROP TABLE cards; --`;

    await store.replaceBoard(
      store.generation,
      snapshot(1, [card(101, 11, { title: hostile })], { title: hostile }),
      hostile,
      2,
    );
    await store.cards(1, 11, { ...all, search: hostile });

    const statements = sqlite.calls.flatMap(({ args, name }) =>
      name === 'executeSet'
        ? (args[0] as { statement: string }[]).map((s) => s.statement)
        : [String(args[0])],
    );
    expect(statements.join('\n')).not.toContain('DROP TABLE');
    // Des valeurs imbriquées seraient recopiées dans le SQL par le plugin, sans liaison.
    for (const { args } of sqlite.calls.filter((c) => c.name === 'executeSet')) {
      for (const { values } of args[0] as { values: unknown[] }[]) {
        expect(values.some(Array.isArray)).toBe(false);
      }
    }
  });

  it('SC-MOB-042 base du lot 1 (sans tableaux) : complétée, valeurs gardées', async () => {
    secure.values.set(KEY, 'a1'.repeat(32));
    device.secret = 'a1'.repeat(32);
    device.seed('taskora', [
      'CREATE TABLE entries (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)',
      `INSERT INTO entries VALUES ('controle.marqueur', 'TK-1')`,
    ]);
    const { store } = start();

    await expect(store.read('controle.marqueur')).resolves.toBe('TK-1');
    await store.saveBoards(store.generation, [summary(1)]);
    expect(await store.boards()).toHaveLength(1);
  });

  it('SC-MOB-042 les migrations ne sont jouées qu’une fois', async () => {
    await copied();
    const { sqlite, store } = start();

    expect(await store.boards()).toHaveLength(1);

    const created = sqlite.calls.filter(
      (c) => c.name === 'execute' && String(c.args[0]).includes('CREATE TABLE boards'),
    );
    expect(created).toEqual([]);
  });

  it('SC-MOB-042 migration interrompue : rejouée en entier au démarrage suivant', async () => {
    device.failAtStatement = 4;
    await expect(start().store.boards()).rejects.toBeDefined();
    device.failAtStatement = 0;

    await expect(start().store.boards()).resolves.toEqual([]);
  });

  it('SC-MOB-047 schéma plus récent que l’application : illisible, rien de modifié', async () => {
    const { store } = await copied();
    await store.write('schema.version', '999');

    await expect(start().store.boards()).rejects.toBeInstanceOf(LocalStoreUnreadableError);
    expect(device.files.size).toBe(1);
  });

  it.each<[string, () => void]>([
    ['clé perdue', () => (secure.values.set(KEY, 'c3'.repeat(32)), (device.secret = ''))],
    ['clé et secret perdus', () => (secure.values.delete(KEY), (device.secret = ''))],
    ['fichier abîmé', () => (device.files.get('taskora')!.secret = 'abîmé')],
  ])('SC-MOB-047 %s : base signalée illisible, rien d’effacé sans accord', async (_, damage) => {
    await copied();
    damage();
    const { store } = start();

    await expect(store.boards()).rejects.toBeInstanceOf(LocalStoreUnreadableError);
    await expect(store.boardCopy(1)).rejects.toBeInstanceOf(LocalStoreUnreadableError);
    expect(device.files.size).toBe(1);
  });

  it('SC-MOB-047 abîmée après l’ouverture : signalée aussi', async () => {
    const { sqlite, store } = await copied();
    vi.spyOn(sqlite.native.get('taskora')!, 'query').mockRejectedValue(
      new Error('database disk image is malformed (code 11 SQLITE_CORRUPT)'),
    );

    await expect(store.boards()).rejects.toBeInstanceOf(LocalStoreUnreadableError);
  });

  it('SC-MOB-047 une base illisible s’efface sans être ouverte, puis resert', async () => {
    await copied();
    device.files.get('taskora')!.secret = 'abîmé';
    const { sqlite, store } = start();
    await store.boards().catch(() => undefined);
    sqlite.calls.length = 0;

    await store.destroy();

    expect(sqlite.count('open')).toBe(0);
    expect(device.files.size).toBe(0);
    expect(secure.values.has(KEY)).toBe(false);
    await store.saveBoards(store.generation, [summary(4)]);
    expect(await store.boards()).toHaveLength(1);
  });

  it('SC-MOB-047 stockage sécurisé en panne : pas « illisible », l’effacement n’est pas proposé', async () => {
    await copied();
    vi.spyOn(secure, 'get').mockRejectedValue(new Error('Keystore indisponible'));

    const error: unknown = await start()
      .store.boards()
      .catch((e: unknown) => e);

    expect(error).toBeInstanceOf(Error);
    expect(error).not.toBeInstanceOf(LocalStoreUnreadableError);
  });

  it('SC-MOB-042 la base se referme sans perdre la file : une erreur n’arrête pas la suite', async () => {
    const { store } = await copied();
    device.failAtStatement = 1;
    const failed = store.replaceBoard(store.generation, snapshot(1), 'x', 3).catch(() => 'échec');
    await expect(failed).resolves.toBe('échec');
    device.failAtStatement = 0;

    await expect(store.boardCopy(1)).resolves.toMatchObject({ etag: 'ancien' });
  });
});
