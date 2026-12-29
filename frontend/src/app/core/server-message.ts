import { HttpErrorResponse } from '@angular/common/http';

const DEFAULT_MESSAGE = 'Une erreur est survenue.';

/**
 * Message d'erreur du serveur à afficher : premier de `error`, puis `message`, du corps de la réponse
 * qui soit une chaîne non vide après trim (rendue telle quelle), sinon le message par défaut.
 */
export function serverMessage(err: unknown): string {
  const body: unknown = err instanceof HttpErrorResponse ? err.error : null;
  const { error, message } = (body ?? {}) as { error?: unknown; message?: unknown };
  const usable = [error, message].find(
    (value): value is string => typeof value === 'string' && value.trim() !== '',
  );
  return usable ?? DEFAULT_MESSAGE;
}
