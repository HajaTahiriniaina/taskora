import { HttpErrorResponse } from '@angular/common/http';
import { serverMessage } from '@taskora/core/server-message';
import { TimeoutError } from 'rxjs';

import { SecureStorageUnavailableError } from './secure-store';

/** Version construite sans adresse de serveur. */
export class ServerNotConfiguredError extends Error {}

/** La base d'un effacement à faire résiste : la connexion est refusée. */
export class ErasurePendingError extends Error {}

const GENERIC = 'Une erreur est survenue.';
const UNREACHABLE = 'Serveur injoignable. Vérifiez la connexion, puis réessayez.';

/** Message affiché après un échec de connexion, sans détail technique. */
export function loginErrorMessage(error: unknown): string {
  if (error instanceof ServerNotConfiguredError) {
    return 'Aucune adresse de serveur n’est configurée dans cette version.';
  }
  if (error instanceof SecureStorageUnavailableError) {
    return 'Connexion impossible ici : cette version garde la session dans le stockage sécurisé du téléphone, absent d’un navigateur.';
  }
  if (error instanceof ErasurePendingError) {
    return 'Les données locales du compte précédent n’ont pas pu être effacées. Réessayez, ou effacez les données de l’application dans les réglages Android.';
  }
  if (error instanceof TimeoutError) {
    return UNREACHABLE;
  }
  if (!(error instanceof HttpErrorResponse)) {
    return GENERIC;
  }
  switch (error.status) {
    case 0:
      return UNREACHABLE;
    case 400:
      return serverMessage(error);
    case 401:
      return 'E-mail ou mot de passe incorrect.';
    case 429:
      return `Trop de tentatives de connexion. ${retryAdvice(error.headers.get('Retry-After'))}`;
    case 502:
    case 503:
    case 504:
      return 'Le service est momentanément indisponible. Réessayez plus tard.';
    default:
      return GENERIC;
  }
}

/** Seul un nombre de secondes strictement positif est pris en compte. */
function retryAdvice(retryAfter: null | string): string {
  const seconds = /^\d+$/.test(retryAfter ?? '') ? Number(retryAfter) : 0;
  if (seconds <= 0) {
    return 'Réessayez plus tard.';
  }
  const minutes = Math.ceil(seconds / 60);
  return `Réessayez dans ${minutes} ${minutes > 1 ? 'minutes' : 'minute'}.`;
}
