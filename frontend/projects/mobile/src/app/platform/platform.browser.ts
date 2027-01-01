// MODE ESSAI NAVIGATEUR (`npm run mobile:serve`) : remplace platform.ts dans la seule configuration
// `browser` d'angular.json. Ne jamais importer ce fichier ailleurs : il ne doit entrer dans aucun APK.
import { Injectable, Provider } from '@angular/core';

import { LocalStore } from '../core/local-store';
import { SecureStore } from '../core/secure-store';
import { PLATFORM_TRIAL } from './platform-trial';

/**
 * Cherchée dans les APK (verifier-apk-release.sh) et avant leur construction (verifier-webdir.mjs).
 * Les deux remplaçants s'en servent : aucun ne peut être embarqué sans elle.
 */
export const BROWSER_TRIAL_MARK = 'taskora-remplacant-navigateur';

/** En mémoire seulement : rien sur le disque, tout disparaît au rechargement de la page. */
class Memory {
  private readonly values = new Map<string, string>();

  clear(): void {
    this.values.clear();
  }

  get(key: string): null | string {
    return this.values.get(`${BROWSER_TRIAL_MARK}:${key}`) ?? null;
  }

  remove(key: string): void {
    this.values.delete(`${BROWSER_TRIAL_MARK}:${key}`);
  }

  set(key: string, value: string): void {
    this.values.set(`${BROWSER_TRIAL_MARK}:${key}`, value);
  }
}

@Injectable()
class MemorySecureStore extends SecureStore {
  private readonly memory = new Memory();

  async get(key: string): Promise<null | string> {
    return this.memory.get(key);
  }

  async remove(key: string): Promise<void> {
    this.memory.remove(key);
  }

  async set(key: string, value: string): Promise<void> {
    this.memory.set(key, value);
  }
}

@Injectable()
class MemoryLocalStore extends LocalStore {
  private readonly memory = new Memory();

  async destroy(): Promise<void> {
    this.memory.clear();
  }

  /** Ni base ni chiffrement ici : rien à prouver. */
  async encryptionProof(): Promise<null> {
    return null;
  }

  async read(key: string): Promise<null | string> {
    return this.memory.get(key);
  }

  async write(key: string, value: string): Promise<void> {
    this.memory.set(key, value);
  }
}

export const platformProviders: Provider[] = [
  { provide: SecureStore, useClass: MemorySecureStore },
  { provide: LocalStore, useClass: MemoryLocalStore },
  {
    provide: PLATFORM_TRIAL,
    useValue: {
      notice: 'Mode essai navigateur : données non chiffrées, non conservées',
      token: 'Jeton en mémoire seulement, sans stockage sécurisé',
    },
  },
];
