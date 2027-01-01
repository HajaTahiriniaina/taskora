import { inject, Injectable, InjectionToken } from '@angular/core';
import { SecureStorage } from '@aparajita/capacitor-secure-storage';
import { Capacitor } from '@capacitor/core';

import { SecureStorageUnavailableError, SecureStore } from './secure-store';

interface SecureStoragePlugin {
  getItem(key: string): Promise<null | string>;
  removeItem(key: string): Promise<void>;
  setItem(key: string, value: string): Promise<void>;
}

/** Dans un navigateur, le plugin écrirait dans localStorage, en clair. */
function nativeStorage(): typeof SecureStorage {
  if (!Capacitor.isNativePlatform()) {
    throw new SecureStorageUnavailableError();
  }
  return SecureStorage;
}

// Objet simple autour du plugin : le proxy de Capacitor répond à toute propriété, `ngOnDestroy`
// compris, ce qu'Angular prendrait pour un crochet de destruction.
export const SECURE_STORAGE_PLUGIN = new InjectionToken<SecureStoragePlugin>(
  'SECURE_STORAGE_PLUGIN',
  {
    factory: () => ({
      getItem: async (key) => nativeStorage().getItem(key),
      removeItem: async (key) => nativeStorage().removeItem(key),
      setItem: async (key, value) => nativeStorage().setItem(key, value),
    }),
    providedIn: 'root',
  },
);

/** Aucune solution de repli : une panne du plugin remonte à l'appelant. */
@Injectable({ providedIn: 'root' })
export class CapacitorSecureStore extends SecureStore {
  private readonly plugin = inject(SECURE_STORAGE_PLUGIN);

  get(key: string): Promise<null | string> {
    return this.plugin.getItem(key);
  }

  remove(key: string): Promise<void> {
    return this.plugin.removeItem(key);
  }

  set(key: string, value: string): Promise<void> {
    return this.plugin.setItem(key, value);
  }
}
