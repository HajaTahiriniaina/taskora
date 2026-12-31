import { inject, Injectable, Signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ApiService } from '@taskora/core/api.service';
import { catchError, map, Observable, of, shareReplay, timeout } from 'rxjs';

/** `open` : mode public, ou configuration indisponible (le serveur tranche à l'inscription). */
export type RegistrationMode = 'invitation' | 'open';

export type RegistrationState = 'pending' | RegistrationMode;

const TIMEOUT_MS = 5000;

/** Mode d'inscription : une seule requête partagée tant qu'elle réussit. */
@Injectable({ providedIn: 'root' })
export class RegistrationConfigService {
  private api = inject(ApiService);
  private request: null | Observable<RegistrationMode> = null;

  /**
   * État pour un écran, à appeler dans son contexte d'injection : la requête part aussitôt et
   * l'abonnement cesse avec lui.
   */
  state(): Signal<RegistrationState> {
    return toSignal<RegistrationState, RegistrationState>(this.mode(), { initialValue: 'pending' });
  }

  private mode(): Observable<RegistrationMode> {
    return (this.request ??= this.api.authConfig().pipe(
      timeout(TIMEOUT_MS),
      map((config): RegistrationMode =>
        config?.registration === 'invitation' ? 'invitation' : 'open',
      ),
      catchError(() => {
        this.request = null; // un échec n'est pas mis en cache
        return of<RegistrationMode>('open');
      }),
      shareReplay(1),
    ));
  }
}
