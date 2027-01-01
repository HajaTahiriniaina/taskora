import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { withBearer } from '@taskora/core/session-token';
import { catchError, from, switchMap, throwError } from 'rxjs';

import { SessionService } from './session.service';

/**
 * Ajoute le jeton aux requêtes vers l'API du serveur. Après un 401, attend le renouvellement de la
 * session, le même pour toutes les requêtes, puis rejoue la requête une seule fois. L'échec du
 * renouvellement est rendu à l'appelant : sans réseau, c'est une panne, pas une session refusée.
 */
export const authInterceptor: HttpInterceptorFn = (original, next) => {
  const session = inject(SessionService);
  const lease = session.lease(original.url);
  if (!lease) {
    return next(original);
  }
  const replay = () =>
    from(session.renewed(lease)).pipe(
      switchMap((token) =>
        next(withBearer(original, token)).pipe(
          catchError((error: HttpErrorResponse) => {
            if (error.status === 401) {
              session.refused(token);
            }
            return throwError(() => error);
          }),
        ),
      ),
    );
  if (!lease.token) {
    return replay();
  }
  return next(withBearer(original, lease.token)).pipe(
    catchError((error: HttpErrorResponse) =>
      error.status === 401 ? replay() : throwError(() => error),
    ),
  );
};
