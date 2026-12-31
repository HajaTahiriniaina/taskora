import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { serverMessage } from '@taskora/core/server-message';
import { catchError, throwError } from 'rxjs';

import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

export const authInterceptor: HttpInterceptorFn = (req, next) => {
  const auth = inject(AuthService);
  const toast = inject(ToastService);
  const token = auth.token();
  const session = auth.sessionId;
  const isAuthCall = req.url.includes('/auth/');

  if (token && !isAuthCall) {
    req = req.clone({ setHeaders: { Authorization: `Bearer ${token}` } });
  }

  return next(req).pipe(
    catchError((err: HttpErrorResponse) => {
      // Answer to a finished session: no toast, and never end the session opened since.
      if (session !== auth.sessionId) return throwError(() => err);
      if (err.status === 401 && !isAuthCall) {
        auth.logout('expired');
        toast.show('Votre session a expiré, reconnectez-vous.', 'error');
      } else if (!isAuthCall && !req.url.includes('unread-count')) {
        toast.show(serverMessage(err), 'error');
      }
      return throwError(() => err);
    }),
  );
};
