import { InjectionToken } from '@angular/core';

/**
 * Adresse du serveur retenue à partir de la valeur fournie à la construction, sans barre finale.
 * `null` si elle est vide, invalide, porte des identifiants, ou demande HTTP en clair hors du cas
 * admis (hôte exactement `localhost`, build de développement).
 */
export function resolveServerUrl(raw: string, allowCleartext: boolean): null | string {
  if (!/^https?:\/\//i.test(raw) || !URL.canParse(raw)) {
    return null;
  }
  const url = new URL(raw);
  if (url.username || url.password || url.search || url.hash) {
    return null;
  }
  if (url.protocol === 'http:' && !(allowCleartext && url.hostname === 'localhost')) {
    return null;
  }
  return url.origin + url.pathname.replace(/\/+$/, '');
}

/** Adresse donnée à la construction de l'application. */
export function configuredServerUrl(): null | string {
  return resolveServerUrl(TASKORA_SERVER_URL, TASKORA_ALLOW_CLEARTEXT);
}

export const SERVER_URL = new InjectionToken<null | string>('SERVER_URL', {
  factory: configuredServerUrl,
  providedIn: 'root',
});

/** Délai au-delà duquel le serveur est tenu pour injoignable. */
export const SERVER_TIMEOUT_MS = 15000;
