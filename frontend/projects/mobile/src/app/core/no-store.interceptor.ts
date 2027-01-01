import { HttpInterceptorFn } from '@angular/common/http';

/** La webview garderait sinon les réponses de l'API en clair dans son cache, hors de la base chiffrée. */
export const noStoreInterceptor: HttpInterceptorFn = (request, next) =>
  next(request.clone({ cache: 'no-store' }));
