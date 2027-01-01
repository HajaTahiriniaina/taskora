import { HttpRequest } from '@angular/common/http';

/** Échéance en millisecondes : NaN sans `exp`, -Infinity si le jeton est illisible. */
export function tokenExpiry(token: string): number {
  try {
    const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
    return payload.exp * 1000;
  } catch {
    return -Infinity;
  }
}

/** Copie de la requête portant le jeton ; la requête elle-même sans jeton. */
export function withBearer<T>(request: HttpRequest<T>, token: null | string): HttpRequest<T> {
  return token ? request.clone({ setHeaders: { Authorization: `Bearer ${token}` } }) : request;
}
