import { TestBed } from '@angular/core/testing';

import { CapacitorFileStore, FILE_OPENER, FILESYSTEM_PLUGIN } from './capacitor-file-store';
import { FileOpenError } from './file-store';

/** Doublure de @capacitor/filesystem 9.0.0 : mêmes erreurs qu'Android (parent absent, non trouvé). */
class FakeFilesystem {
  readonly directories = new Set<string>(['']);
  readonly files = new Map<string, Uint8Array>();
  readonly used = new Set<unknown>();

  async appendFile({
    data,
    directory,
    path,
  }: {
    data: unknown;
    directory?: unknown;
    path: string;
  }) {
    this.used.add(directory);
    this.assertDirectory(parent(path));
    const added = Uint8Array.from(atob(String(data)), (c) => c.charCodeAt(0));
    const before = this.files.get(path) ?? new Uint8Array();
    this.files.set(path, Uint8Array.from([...before, ...added]));
  }

  async deleteFile({ path }: { path: string }) {
    if (!this.files.delete(path)) throw new Error('File does not exist');
  }

  async getUri({ path }: { path: string }) {
    return { uri: `file:///data/user/0/com.taskora.app/files/${path}` };
  }

  async mkdir({ path }: { path: string }) {
    if (this.directories.has(path)) throw new Error('Directory exists');
    const parts = path.split('/');
    parts.forEach((_, i) => this.directories.add(parts.slice(0, i + 1).join('/')));
  }

  async readdir({ path }: { path: string }) {
    this.assertDirectory(path);
    const entry = (name: string, type: 'directory' | 'file', size: number) => ({
      mtime: 0,
      name: name.split('/').pop()!,
      size,
      type,
      uri: '',
    });
    return {
      files: [
        ...[...this.directories]
          .filter((d) => d && parent(d) === path)
          .map((d) => entry(d, 'directory', 0)),
        ...[...this.files]
          .filter(([name]) => parent(name) === path)
          .map(([name, bytes]) => entry(name, 'file', bytes.length)),
      ],
    };
  }

  async rename({ from, to }: { from: string; to: string }) {
    const bytes = this.files.get(from);
    if (!bytes) throw new Error('File does not exist');
    this.assertDirectory(parent(to));
    this.files.delete(from);
    this.files.set(to, bytes);
    return {};
  }

  async rmdir({ path }: { path: string }) {
    this.assertDirectory(path);
    const inside = (name: string) => name === path || name.startsWith(`${path}/`);
    [...this.files.keys()].filter(inside).forEach((name) => this.files.delete(name));
    [...this.directories].filter(inside).forEach((name) => this.directories.delete(name));
  }

  private assertDirectory(path: string) {
    if (!this.directories.has(path)) throw new Error('Directory does not exist');
  }
}

const parent = (path: string) => (path.includes('/') ? path.replace(/\/[^/]+$/, '') : '');
const bytes = (text: string) => new TextEncoder().encode(text);

describe('CapacitorFileStore', () => {
  let disk: FakeFilesystem;
  let opened: [string, string][];
  let opener: (path: string, mime: string) => Promise<void>;
  let store: CapacitorFileStore;

  beforeEach(() => {
    disk = new FakeFilesystem();
    opened = [];
    opener = async (path, mime) => void opened.push([path, mime]);
    TestBed.configureTestingModule({
      providers: [
        { provide: FILESYSTEM_PLUGIN, useValue: disk },
        {
          provide: FILE_OPENER,
          useValue: (path: string, mime: string) => opener(path, mime),
        },
      ],
    });
    store = TestBed.inject(CapacitorFileStore);
  });

  it('SC-MOB-045 écrit par morceaux, renomme, liste et retire', async () => {
    await store.append('tmp/a', bytes('bon'));
    await store.append('tmp/a', bytes('jour é'));
    await store.rename('tmp/a', 'kept/12/devis.pdf');

    await expect(store.list()).resolves.toEqual([{ path: 'kept/12/devis.pdf', size: 10 }]);
    expect(new TextDecoder().decode(disk.files.get('taskora/kept/12/devis.pdf'))).toBe('bonjour é');

    await store.remove('kept/12/devis.pdf');
    await store.remove('kept/12/devis.pdf');
    await expect(store.list()).resolves.toEqual([]);
  });

  it('SC-MOB-045 un gros morceau passe sans dépasser la pile', async () => {
    await store.append('tmp/gros', new Uint8Array(300_000).fill(200));

    expect(disk.files.get('taskora/tmp/gros')).toHaveLength(300_000);
  });

  it('SC-MOB-050 stockage privé de l’application, jamais le stockage partagé', async () => {
    await store.append('tmp/a', bytes('x'));

    expect([...disk.used]).toEqual(['LIBRARY_NO_CLOUD']);
  });

  it('SC-MOB-043 tout effacer, même sans rien, même deux fois', async () => {
    await expect(store.clear()).resolves.toBeUndefined();
    await store.append('tmp/a', bytes('x'));
    await store.append('kept/1/b.pdf', bytes('y'));

    await store.clear();
    await store.clear();

    expect(disk.files.size).toBe(0);
    await expect(store.list()).resolves.toEqual([]);
  });

  it.each([
    '../secret',
    'kept/../../databases/taskoraSQLite.db',
    'kept//a',
    '/etc/hosts',
    './a',
    '',
  ])('SC-MOB-050 chemin hors du dossier refusé : « %s »', async (path) => {
    for (const attempt of [
      () => store.append(path, bytes('x')),
      () => store.open(path, 'text/plain'),
      () => store.remove(path),
      () => store.rename(path, 'kept/a'),
      () => store.url(path),
    ]) {
      await expect(attempt()).rejects.toThrow();
    }
    expect(disk.files.size).toBe(0);
  });

  it('SC-MOB-046 ouverture ailleurs : fichier local et type, sans adresse du serveur', async () => {
    await store.append('kept/1/b.pdf', bytes('y'));

    await store.open('kept/1/b.pdf', 'application/pdf');

    expect(opened).toEqual([
      ['file:///data/user/0/com.taskora.app/files/taskora/kept/1/b.pdf', 'application/pdf'],
    ]);
  });

  it('SC-MOB-046 aucune application pour ce type : erreur reconnaissable', async () => {
    opener = () => Promise.reject(new Error('OPEN_FAILED'));

    await expect(store.open('kept/1/b.pdf', 'application/pdf')).rejects.toBeInstanceOf(
      FileOpenError,
    );
  });
});
