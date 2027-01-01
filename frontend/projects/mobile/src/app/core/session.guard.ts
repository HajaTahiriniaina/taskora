import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { SessionService } from './session.service';

export const sessionGuard: CanActivateFn = async () => {
  const session = inject(SessionService);
  const router = inject(Router);
  await session.restore();
  // Session refusée ou hors ligne : les données du téléphone restent lisibles.
  return session.account() ? true : router.parseUrl('/connexion');
};
