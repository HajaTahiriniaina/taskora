import { SessionStore } from '@taskora/core/session-store';

/** Hors d'un téléphone, il n'y a pas de stockage protégé : on refuse plutôt que d'écrire en clair. */
export class SecureStorageUnavailableError extends Error {}

/** Stockage protégé par le système (Android Keystore) : jeton, utilisateur et clé de la base. */
export abstract class SecureStore extends SessionStore {
  abstract override get(key: string): Promise<null | string>;
  abstract override remove(key: string): Promise<void>;
  abstract override set(key: string, value: string): Promise<void>;
}
