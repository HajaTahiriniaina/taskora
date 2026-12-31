import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';
import { fragmentToken } from './invite-token';

export const authGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isLoggedIn() ? true : inject(Router).createUrlTree(['/login']);
};

export const guestGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  return auth.isLoggedIn() ? inject(Router).createUrlTree(['/boards']) : true;
};

/**
 * Comme `guestGuard`, sauf qu'un lien d'invitation reste ouvert à un visiteur connecté : l'écran lui
 * explique quoi faire, sans toucher à sa session.
 */
export const registerGuard: CanActivateFn = (route) => {
  const auth = inject(AuthService);
  return !auth.isLoggedIn() || fragmentToken(route.fragment, 'invite')
    ? true
    : inject(Router).createUrlTree(['/boards']);
};
