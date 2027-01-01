import { provideHttpClient, withInterceptors } from '@angular/common/http';
import {
  ApplicationConfig,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { provideRouter, RouteReuseStrategy } from '@angular/router';
import { IonicRouteStrategy, provideIonicAngular } from '@ionic/angular';
import { API_BASE_URL, PUBLIC_ORIGINS } from '@taskora/core/server-address';

import { routes } from './app.routes';
import { authInterceptor } from './core/auth.interceptor';
import { noStoreInterceptor } from './core/no-store.interceptor';
import { SERVER_URL } from './core/server-url';
import { SessionService } from './core/session.service';
import { platformProviders } from './platform/platform';

// Angular 22 : détection des changements sans zone.js (ni Ionic ni l'application n'en ont besoin).
export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // À chaque changement de page, le focus va au titre (lecteurs d'écran, clavier).
    provideIonicAngular({ focusManagerPriority: ['heading', 'content'], hardwareBackButton: true }),
    provideRouter(routes),
    { provide: RouteReuseStrategy, useClass: IonicRouteStrategy },
    provideHttpClient(withInterceptors([noStoreInterceptor, authInterceptor])),
    { provide: API_BASE_URL, useFactory: () => `${inject(SERVER_URL) ?? ''}/api` },
    {
      provide: PUBLIC_ORIGINS,
      useFactory: () => {
        const server = inject(SERVER_URL) ?? '';
        return { files: server, links: server };
      },
    },
    ...platformProviders,
    provideAppInitializer(() => inject(SessionService).restore()),
  ],
};
