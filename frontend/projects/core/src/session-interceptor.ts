import { HttpErrorResponse, HttpInterceptorFn, HttpRequest } from '@angular/common/http';
import { catchError, throwError } from 'rxjs';

/**
 * Règle de session d'une application, appelée à chaque requête dans un contexte d'injection. La réaction
 * à un 401 lui appartient : le web se déconnecte, le mobile garde ses données.
 */
export type SessionPolicy = (request: HttpRequest<unknown>) => {
  /** Reçoit toute réponse en erreur, avant l'appelant. */
  failed: (error: HttpErrorResponse) => void;
  /** Requête à envoyer, avec ou sans jeton. */
  request: HttpRequest<unknown>;
};

export function sessionInterceptor(policy: SessionPolicy): HttpInterceptorFn {
  return (original, next) => {
    const { failed, request } = policy(original);
    return next(request).pipe(
      catchError((error: HttpErrorResponse) => {
        failed(error);
        return throwError(() => error);
      }),
    );
  };
}
