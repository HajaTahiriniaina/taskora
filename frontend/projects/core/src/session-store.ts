type Awaitable<T> = Promise<T> | T;

export const TOKEN_KEY = 'taskora.token';
export const USER_KEY = 'taskora.user';

/**
 * Où l'appareil garde la session (jeton et profil). Chaque application précise le contrat : réponses
 * immédiates sur le web, promesses sur mobile (stockage protégé par le système).
 */
export abstract class SessionStore {
  abstract get(key: string): Awaitable<null | string>;
  abstract remove(key: string): Awaitable<void>;
  abstract set(key: string, value: string): Awaitable<void>;
}
