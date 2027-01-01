import { TestBed } from '@angular/core/testing';

import { FakeSecureStore } from '../../../testing/fakes';
import { FakeDevice, FakeSqliteConnection } from '../../../testing/sqlite-fake';
import {
  CapacitorLocalStore,
  DATABASE_REMOVER,
  FILE_HEAD_READER,
  SQLITE_CONNECTION,
} from './capacitor-local-store';
import { SecureStore } from './secure-store';

const KEY = 'taskora.db-key';

describe('CapacitorLocalStore', () => {
  let device: FakeDevice;
  let secure: FakeSecureStore;
  let readHead: (path: string) => Promise<null | Uint8Array>;
  let logs: ReturnType<typeof vi.spyOn>[];

  /** Un démarrage de l'application sur le même appareil. */
  function start() {
    TestBed.resetTestingModule();
    const sqlite = new FakeSqliteConnection(device);
    TestBed.configureTestingModule({
      providers: [
        CapacitorLocalStore,
        { provide: SQLITE_CONNECTION, useValue: sqlite },
        { provide: FILE_HEAD_READER, useValue: (path: string) => readHead(path) },
        { provide: DATABASE_REMOVER, useValue: (name: string) => device.remove(name) },
        { provide: SecureStore, useValue: secure },
      ],
    });
    return { sqlite, store: TestBed.inject(CapacitorLocalStore) };
  }

  const logged = () =>
    JSON.stringify(
      logs.flatMap((spy) => spy.mock.calls),
      String,
    );

  function byteLength(key: string): number {
    if (/^[0-9a-f]{64}$/i.test(key)) {
      return 32;
    }
    return atob(key.replace(/-/g, '+').replace(/_/g, '/')).length;
  }

  beforeEach(() => {
    device = new FakeDevice();
    secure = new FakeSecureStore();
    readHead = device.readHead;
    logs = (['debug', 'error', 'info', 'log', 'trace', 'warn'] as const).map((level) =>
      vi.spyOn(console, level).mockImplementation(() => undefined),
    );
  });

  afterEach(() => vi.restoreAllMocks());

  it('SC-MOB-007 une valeur écrite est relue ; une clé inconnue donne null', async () => {
    const { store } = start();

    await expect(store.read('marqueur')).resolves.toBeNull();
    await store.write('marqueur', 'TK-1');

    await expect(store.read('marqueur')).resolves.toBe('TK-1');
  });

  it('SC-MOB-007 une nouvelle écriture remplace la valeur', async () => {
    const { store } = start();

    await store.write('marqueur', 'TK-1');
    await store.write('marqueur', 'TK-2');

    await expect(store.read('marqueur')).resolves.toBe('TK-2');
  });

  it('SC-MOB-007 base « taskora » ouverte en mode chiffré avec la clé du stockage sécurisé', async () => {
    const { sqlite, store } = start();

    await store.write('marqueur', 'TK-1');

    const [database, encrypted, mode] = sqlite.calls.find((c) => c.name === 'createConnection')!
      .args as [string, boolean, string];
    expect([database, encrypted, mode]).toEqual(['taskora', true, 'secret']);
    expect([...device.files.keys()]).toEqual(['taskora']);
    expect(device.files.get('taskora')!.encrypted).toBe(true);
    expect(device.secret).toBe(secure.values.get(KEY));
  });

  it('SC-MOB-007 clé de 32 octets tirée par crypto.getRandomValues', async () => {
    const random = vi.spyOn(crypto, 'getRandomValues');
    const { store } = start();

    await store.write('marqueur', 'TK-1');

    expect(random.mock.calls.map(([array]) => (array as Uint8Array).byteLength)).toContain(32);
    expect(byteLength(secure.values.get(KEY)!)).toBe(32);
  });

  it('SC-MOB-007 deux installations n’ont pas la même clé', async () => {
    await start().store.write('marqueur', 'TK-1');
    const first = secure.values.get(KEY);
    device = new FakeDevice();
    secure = new FakeSecureStore();
    readHead = device.readHead;

    await start().store.write('marqueur', 'TK-1');

    expect(secure.values.get(KEY)).not.toBe(first);
  });

  it('SC-MOB-007 après redémarrage, même clé et valeur retrouvée', async () => {
    await start().store.write('marqueur', 'TK-1');
    const key = secure.values.get(KEY);
    const random = vi.spyOn(crypto, 'getRandomValues');
    const { sqlite, store } = start();

    await expect(store.read('marqueur')).resolves.toBe('TK-1');

    expect(secure.values.get(KEY)).toBe(key);
    expect(random).not.toHaveBeenCalled();
    expect(sqlite.count('setEncryptionSecret')).toBe(0);
  });

  it('SC-MOB-007 clé conservée mais secret du plugin absent : la même clé est reprise', async () => {
    secure.values.set(KEY, 'a1'.repeat(32));
    const { store } = start();

    await store.write('marqueur', 'TK-1');

    expect(secure.values.get(KEY)).toBe('a1'.repeat(32));
    expect(device.secret).toBe('a1'.repeat(32));
  });

  it('SC-MOB-007 ouvertures concurrentes : une seule clé et une seule connexion', async () => {
    const { sqlite, store } = start();

    await Promise.all([
      store.write('a', '1'),
      store.write('b', '2'),
      store.read('a'),
      store.encryptionProof(),
    ]);

    expect(sqlite.count('createConnection')).toBe(1);
    expect(sqlite.count('setEncryptionSecret')).toBe(1);
    expect(device.secret).toBe(secure.values.get(KEY));
    await expect(store.read('b')).resolves.toBe('2');
  });

  it('SC-MOB-007 requêtes paramétrées : ni la valeur ni la clé de ligne ne sont dans le SQL', async () => {
    const { sqlite, store } = start();
    const value = `l'été"); DROP TABLE x; --`;
    const row = `clé'; --`;

    await store.write(row, value);

    await expect(store.read(row)).resolves.toBe(value);
    const statements = sqlite.calls
      .filter((c) => ['execute', 'query', 'run'].includes(c.name))
      .map((c) => String(c.args[0]))
      .join('\n');
    expect(statements).not.toContain('DROP TABLE x');
    expect(statements).not.toContain(row);
  });

  it('SC-MOB-007 base chiffrée : en-tête non lisible en clair et ouverture refusée sans la clé', async () => {
    const { sqlite, store } = start();
    await store.write('marqueur', 'TK-1');

    await expect(store.encryptionProof()).resolves.toEqual({
      headerIsPlain: false,
      opensOnlyWithKey: true,
    });
    expect(sqlite.count('isDatabaseEncrypted')).toBeGreaterThan(0);
  });

  it('SC-MOB-007 un fichier à l’en-tête SQLite en clair est signalé', async () => {
    const { store } = start();
    await store.write('marqueur', 'TK-1');
    readHead = async () => new TextEncoder().encode('SQLite format 3\u0000');
    device.files.get('taskora')!.encrypted = false;

    await expect(store.encryptionProof()).resolves.toEqual({
      headerIsPlain: true,
      opensOnlyWithKey: false,
    });
  });

  it.each<[string, () => Promise<null | Uint8Array>]>([
    ['illisible', async () => null],
    ['vide', async () => new Uint8Array(0)],
    ['tronqué', async () => new TextEncoder().encode('SQL')],
    ['en erreur', () => Promise.reject(new Error('lecture impossible'))],
  ])('SC-MOB-007 fichier %s : en-tête non prouvé, jamais tenu pour chiffré', async (_, head) => {
    const { store } = start();
    await store.write('marqueur', 'TK-1');
    readHead = head;

    expect((await store.encryptionProof()).headerIsPlain).toBeNull();
  });

  it('SC-MOB-007 état de chiffrement inconnu : ouverture sans clé non prouvée', async () => {
    const { sqlite, store } = start();
    await store.write('marqueur', 'TK-1');
    vi.spyOn(sqlite, 'isDatabaseEncrypted').mockRejectedValue(new Error('Database unknown'));

    expect((await store.encryptionProof()).opensOnlyWithKey).toBeNull();
  });

  it('SC-MOB-007 la clé n’est jamais journalisée ni mise dans un message d’erreur', async () => {
    const { sqlite, store } = start();
    let passphrase = '';
    vi.spyOn(sqlite, 'setEncryptionSecret').mockImplementation(async (value: string) => {
      passphrase = value;
      throw new Error(`refus de la phrase ${value}`);
    });

    const error: unknown = await store.write('marqueur', 'TK-1').then(
      () => null,
      (e: unknown) => e,
    );

    expect(passphrase).not.toBe('');
    expect(error).not.toBeNull();
    const shown = `${String(error)} ${(error as Error).stack} ${JSON.stringify(error)}`;
    expect(shown).not.toContain(passphrase);
    expect(logged()).not.toContain(passphrase);
  });

  it('SC-MOB-007 rien n’est journalisé avec la clé en fonctionnement normal', async () => {
    const { store } = start();

    await store.write('marqueur', 'TK-1');
    await store.encryptionProof();
    const key = secure.values.get(KEY)!;
    await store.destroy();

    expect(logged()).not.toContain(key);
  });

  it('SC-MOB-009 destroy supprime la base, le secret du plugin et la clé', async () => {
    const { store } = start();
    await store.write('marqueur', 'TK-1');

    await store.destroy();

    expect(device.files.size).toBe(0);
    expect(device.secret).toBe('');
    expect(secure.values.has(KEY)).toBe(false);
  });

  it('SC-MOB-009 destroy efface aussi une base jamais ouverte depuis le démarrage', async () => {
    await start().store.write('marqueur', 'TK-1');
    const { store } = start();

    await store.destroy();

    expect(device.files.size).toBe(0);
    expect(device.secret).toBe('');
    expect(secure.values.has(KEY)).toBe(false);
  });

  it('SC-MOB-009 destroy sans erreur quand rien n’existe, même répété', async () => {
    const { store } = start();

    await expect(store.destroy()).resolves.toBeUndefined();
    await expect(store.destroy()).resolves.toBeUndefined();

    expect(device.files.size).toBe(0);
    expect(secure.values.has(KEY)).toBe(false);
  });

  it('SC-MOB-009 après destroy, une écriture repart avec une nouvelle clé et une base vide', async () => {
    const { store } = start();
    await store.write('marqueur', 'TK-1');
    const first = secure.values.get(KEY);
    await store.destroy();

    await expect(store.read('marqueur')).resolves.toBeNull();
    await store.write('marqueur', 'TK-2');

    expect(secure.values.get(KEY)).toBeDefined();
    expect(secure.values.get(KEY)).not.toBe(first);
    expect(device.secret).toBe(secure.values.get(KEY));
    await expect(store.read('marqueur')).resolves.toBe('TK-2');
  });

  it('SC-MOB-009 secret du plugin non effacé : destroy échoue, puis un second efface tout', async () => {
    const { sqlite, store } = start();
    await store.write('marqueur', 'TK-1');
    vi.spyOn(sqlite, 'clearEncryptionSecret').mockRejectedValueOnce(new Error('effacement refusé'));

    await expect(store.destroy()).rejects.toBeDefined();
    await expect(store.destroy()).resolves.toBeUndefined();

    expect(device.files.size).toBe(0);
    expect(device.secret).toBe('');
    expect(secure.values.has(KEY)).toBe(false);
  });

  it('SC-MOB-009 secret résiduel sans clé : ancien secret et ancienne base purgés, nouvelle clé', async () => {
    await start().store.write('marqueur', 'TK-1');
    const old = secure.values.get(KEY);
    secure.values.delete(KEY);
    const { store } = start();

    await expect(store.read('marqueur')).resolves.toBeNull();
    await store.write('marqueur', 'TK-2');

    await expect(store.read('marqueur')).resolves.toBe('TK-2');
    expect(secure.values.get(KEY)).toBeDefined();
    expect(secure.values.get(KEY)).not.toBe(old);
    expect(device.secret).toBe(secure.values.get(KEY));
    expect(device.files.get('taskora')!.encrypted).toBe(true);
  });

  it('SC-MOB-009 secret résiduel sans clé ni base : le magasin fonctionne avec une nouvelle clé', async () => {
    device.secret = 'b2'.repeat(32);
    const { store } = start();

    await store.write('marqueur', 'TK-1');

    await expect(store.read('marqueur')).resolves.toBe('TK-1');
    expect(secure.values.get(KEY)).toBeDefined();
    expect(secure.values.get(KEY)).not.toBe('b2'.repeat(32));
    expect(device.secret).toBe(secure.values.get(KEY));
  });

  it.each<[string, (store: CapacitorLocalStore) => Promise<unknown>]>([
    ['lecture', (store) => store.read('marqueur')],
    ['écriture', (store) => store.write('marqueur', 'TK-2')],
  ])(
    'SC-MOB-009 stockage sécurisé illisible (%s) : opération rejetée, rien de purgé ni recréé',
    async (_, operation) => {
      await start().store.write('marqueur', 'TK-1');
      const key = secure.values.get(KEY);
      const file = device.files.get('taskora');
      const get = vi.spyOn(secure, 'get').mockRejectedValue(new Error('Keystore indisponible'));
      const set = vi.spyOn(secure, 'set');
      const remove = vi.spyOn(secure, 'remove');
      const random = vi.spyOn(crypto, 'getRandomValues');
      const { sqlite, store } = start();

      await expect(operation(store)).rejects.toBeDefined();

      expect(random).not.toHaveBeenCalled();
      expect(set).not.toHaveBeenCalled();
      expect(remove).not.toHaveBeenCalled();
      for (const call of ['clearEncryptionSecret', 'delete', 'setEncryptionSecret']) {
        expect(sqlite.count(call)).toBe(0);
      }
      expect(device.files.get('taskora')).toBe(file);
      expect(device.secret).toBe(key);
      get.mockRestore();
      await expect(start().store.read('marqueur')).resolves.toBe('TK-1');
    },
  );

  it('SC-MOB-007 secret du plugin perdu, base existante : clé redonnée et valeur retrouvée', async () => {
    await start().store.write('marqueur', 'TK-1');
    const key = secure.values.get(KEY);
    device.secret = '';
    const random = vi.spyOn(crypto, 'getRandomValues');
    const { store } = start();

    await expect(store.read('marqueur')).resolves.toBe('TK-1');

    expect(random).not.toHaveBeenCalled();
    expect(secure.values.get(KEY)).toBe(key);
    expect(device.secret).toBe(key);
  });
});
