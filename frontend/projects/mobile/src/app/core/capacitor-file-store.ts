import { inject, Injectable, InjectionToken } from '@angular/core';
import { Capacitor } from '@capacitor/core';
import { Directory, Filesystem, FilesystemPlugin } from '@capacitor/filesystem';
import { FileOpener } from '@capawesome-team/capacitor-file-opener';

import { FileOpenError, FileStore } from './file-store';

/** Dossier de l'application, dans son stockage privé. Seul `kept/` est partageable (file_paths.xml). */
const ROOT = 'taskora';
/** `filesDir` sur Android ; exclu de la sauvegarde sur iOS. */
const directory = Directory.LibraryNoCloud;

type Files = Pick<
  FilesystemPlugin,
  'appendFile' | 'deleteFile' | 'getUri' | 'mkdir' | 'readdir' | 'rename' | 'rmdir'
>;

// Objets simples autour des greffons : voir SECURE_STORAGE_PLUGIN.
export const FILESYSTEM_PLUGIN = new InjectionToken<Files>('FILESYSTEM_PLUGIN', {
  factory: () => ({
    appendFile: (options) => Filesystem.appendFile(options),
    deleteFile: (options) => Filesystem.deleteFile(options),
    getUri: (options) => Filesystem.getUri(options),
    mkdir: (options) => Filesystem.mkdir(options),
    readdir: (options) => Filesystem.readdir(options),
    rename: (options) => Filesystem.rename(options),
    rmdir: (options) => Filesystem.rmdir(options),
  }),
  providedIn: 'root',
});

export const FILE_OPENER = new InjectionToken<(path: string, mimeType: string) => Promise<void>>(
  'FILE_OPENER',
  {
    factory: () => (path, mimeType) => FileOpener.openFile({ mimeType, path }),
    providedIn: 'root',
  },
);

@Injectable({ providedIn: 'root' })
export class CapacitorFileStore extends FileStore {
  readonly available = true;
  private readonly files = inject(FILESYSTEM_PLUGIN);
  private readonly openFile = inject(FILE_OPENER);

  async append(path: string, bytes: Uint8Array): Promise<void> {
    await this.createParent(path);
    await this.files.appendFile({ data: base64(bytes), directory, path: full(path) });
  }

  async clear(): Promise<void> {
    if (await this.exists(ROOT)) {
      await this.files.rmdir({ directory, path: ROOT, recursive: true });
    }
  }

  async list(): Promise<{ path: string; size: number }[]> {
    return (await this.exists(ROOT)) ? this.walk('') : [];
  }

  async open(path: string, mime: string): Promise<void> {
    const { uri } = await this.files.getUri({ directory, path: full(path) });
    try {
      await this.openFile(uri, mime);
    } catch {
      throw new FileOpenError();
    }
  }

  async remove(path: string): Promise<void> {
    if (await this.exists(full(path))) {
      await this.files.deleteFile({ directory, path: full(path) });
    }
  }

  async rename(from: string, to: string): Promise<void> {
    await this.createParent(to);
    await this.files.rename({
      directory,
      from: full(from),
      to: full(to),
      toDirectory: directory,
    });
  }

  async url(path: string): Promise<string> {
    const { uri } = await this.files.getUri({ directory, path: full(path) });
    return Capacitor.convertFileSrc(uri);
  }

  private async createParent(path: string): Promise<void> {
    const parent = full(path).replace(/\/[^/]+$/, '');
    if (!(await this.exists(parent))) {
      await this.files.mkdir({ directory, path: parent, recursive: true }).catch(async (error) => {
        // Créé entre-temps par un autre téléchargement.
        if (!(await this.exists(parent))) {
          throw error;
        }
      });
    }
  }

  /** Cherché dans le dossier parent : aucune erreur du greffon à interpréter. */
  private async exists(path: string): Promise<boolean> {
    const parts = path.split('/');
    for (let i = 0; i < parts.length; i++) {
      const parent = parts.slice(0, i).join('/');
      const { files } = await this.files.readdir({ directory, path: parent });
      if (!files.some((file) => file.name === parts[i])) {
        return false;
      }
    }
    return true;
  }

  private async walk(folder: string): Promise<{ path: string; size: number }[]> {
    const { files } = await this.files.readdir({
      directory,
      path: folder ? full(folder) : ROOT,
    });
    const found: { path: string; size: number }[] = [];
    for (const file of files) {
      const path = folder ? `${folder}/${file.name}` : file.name;
      if (file.type === 'directory') {
        found.push(...(await this.walk(path)));
      } else {
        found.push({ path, size: file.size });
      }
    }
    return found;
  }
}

function full(path: string): string {
  if (path.split('/').some((part) => !part || part === '.' || part === '..')) {
    throw new Error('Chemin refusé');
  }
  return `${ROOT}/${path}`;
}

function base64(bytes: Uint8Array): string {
  let binary = '';
  // Par morceaux : la pile limite le nombre d'arguments.
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}
