import { inject } from '@angular/core';
import { sessionInterceptor } from '@taskora/core/session-interceptor';

import { SessionService } from './session.service';

/** Un 401 ferme la session sans rien effacer d'autre que le jeton, et sans changer de page. */
export const authInterceptor = sessionInterceptor((original) => {
  const session = inject(SessionService);
  const request = session.authorize(original);
  return {
    failed: (error) => {
      if (error.status === 401) session.refused(request);
    },
    request,
  };
});
