import { inject } from '@angular/core';
import { serverMessage } from '@taskora/core/server-message';
import { sessionInterceptor } from '@taskora/core/session-interceptor';
import { withBearer } from '@taskora/core/session-token';

import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

export const authInterceptor = sessionInterceptor((req) => {
  const auth = inject(AuthService);
  const toast = inject(ToastService);
  const session = auth.sessionId;
  const isAuthCall = req.url.includes('/auth/');

  return {
    failed: (err) => {
      // Answer to a finished session: no toast, and never end the session opened since.
      if (session !== auth.sessionId) return;
      if (err.status === 401 && !isAuthCall) {
        auth.logout('expired');
        toast.show('Votre session a expiré, reconnectez-vous.', 'error');
      } else if (!isAuthCall && !req.url.includes('unread-count')) {
        toast.show(serverMessage(err), 'error');
      }
    },
    request: withBearer(req, isAuthCall ? null : auth.token()),
  };
});
