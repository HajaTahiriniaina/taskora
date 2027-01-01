// Doublures des tests de l'application mobile. Données de test uniquement.
import { signal } from '@angular/core';

import { DeviceEvents } from '../src/app/core/device-events';
import { ExternalLinks } from '../src/app/core/external-links';
import { FileOpenError, FileStore } from '../src/app/core/file-store';
import { SecureStore } from '../src/app/core/secure-store';
import { MemoryLocalStore } from '../src/app/platform/platform.browser';

export const SERVER = 'https://taskora.test';

export const USER = {
  avatarColor: '#14b8a6',
  email: 'camille@exemple.fr',
  id: 4,
  name: 'Camille Martin',
};

export const PASSWORD = 'mot-de-passe-de-test';

/** JWT au format du contrat (signature factice), expirant dans `secondsFromNow` secondes. */
export function jwt(secondsFromNow = 604800): string {
  const part = (value: object) =>
    btoa(JSON.stringify(value)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const now = Math.floor(Date.now() / 1000);
  const payload = {
    exp: now + secondsFromNow,
    iat: now - 60,
    roles: ['ROLE_USER'],
    uid: USER.id,
    username: USER.email,
  };
  return `${part({ alg: 'RS256', typ: 'JWT' })}.${part(payload)}.c2lnbmF0dXJl`;
}

export class FakeSecureStore extends SecureStore {
  /** Clés dont la suppression échoue. */
  readonly failingRemovals = new Set<string>();
  /** Clés dont l'écriture échoue. */
  readonly failingWrites = new Set<string>();
  readonly values = new Map<string, string>();

  async get(key: string): Promise<null | string> {
    return this.values.get(key) ?? null;
  }

  async remove(key: string): Promise<void> {
    if (this.failingRemovals.has(key)) {
      throw new Error('suppression impossible');
    }
    this.values.delete(key);
  }

  async set(key: string, value: string): Promise<void> {
    if (this.failingWrites.has(key)) {
      throw new Error('écriture impossible');
    }
    this.values.set(key, value);
  }
}

/** Base en mémoire, avec des pannes à la demande. */
export class FakeLocalStore extends MemoryLocalStore {
  destroyed = 0;
  failDestroy = false;
  failWrite = false;
  proof: { headerIsPlain: boolean | null; opensOnlyWithKey: boolean | null } = {
    headerIsPlain: false,
    opensOnlyWithKey: true,
  };
  writes: string[] = [];

  override async destroy(): Promise<void> {
    this.destroyed++;
    if (this.failDestroy) {
      this.nextGeneration();
      throw new Error('effacement impossible');
    }
    await super.destroy();
  }

  override async encryptionProof() {
    return { ...this.proof };
  }

  override async write(key: string, value: string): Promise<void> {
    if (this.failWrite) {
      throw new Error('écriture impossible');
    }
    this.writes.push(value);
    await super.write(key, value);
  }
}

/** Fichiers du téléphone, en mémoire. */
export class FakeFileStore extends FileStore {
  cleared = 0;
  failClear = false;
  /** Écriture refusée au-delà de ce nombre d'octets en tout (disque plein). */
  freeBytes = Infinity;
  noViewer = false;
  readonly opened: { mime: string; path: string }[] = [];
  readonly values = new Map<string, number>();

  constructor(readonly available = true) {
    super();
  }

  async append(path: string, bytes: Uint8Array): Promise<void> {
    if (bytes.length > this.freeBytes) {
      throw new Error('ENOSPC');
    }
    this.freeBytes -= bytes.length;
    this.values.set(path, (this.values.get(path) ?? 0) + bytes.length);
  }

  async clear(): Promise<void> {
    this.cleared++;
    if (this.failClear) {
      throw new Error('effacement impossible');
    }
    this.values.clear();
  }

  async list(): Promise<{ path: string; size: number }[]> {
    return [...this.values].map(([path, size]) => ({ path, size }));
  }

  async open(path: string, mime: string): Promise<void> {
    if (this.noViewer || !this.values.has(path)) {
      throw new FileOpenError();
    }
    this.opened.push({ mime, path });
  }

  async remove(path: string): Promise<void> {
    this.values.delete(path);
  }

  async rename(from: string, to: string): Promise<void> {
    const size = this.values.get(from);
    if (size === undefined) {
      throw new Error('ENOENT');
    }
    this.values.delete(from);
    this.values.set(to, size);
  }

  async url(path: string): Promise<string> {
    return `https://localhost/_capacitor_file_/${path}`;
  }
}

export class FakeDeviceEvents extends DeviceEvents {
  readonly foreground = signal(true);
  minimized = 0;
  readonly online = signal(true);

  async minimize(): Promise<void> {
    this.minimized++;
  }
}

export class FakeExternalLinks extends ExternalLinks {
  readonly opened: string[] = [];

  protected async launch(url: string): Promise<void> {
    this.opened.push(url);
  }
}
