import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';

import { AuthService } from './auth.service';
import { fragmentToken } from './invite-token';
import { PushService } from './push.service';

/**
 * Placé avant les autres gardes : un jeton expiré termine vraiment la session (stockage, accès Trello,
 * notifications de ce navigateur), au lieu d'une simple redirection. Laisse toujours passer.
 */
export const expiredSessionGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  if (auth.token() && !auth.isLoggedIn()) {
    inject(PushService); // créé avant la fin de session, pour la recevoir
    auth.endSession('expired');
  }
  return true;
};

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
