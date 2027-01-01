// Doublures des tests de l'application mobile. Données de test uniquement.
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
