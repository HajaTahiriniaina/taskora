import { HttpErrorResponse, HttpRequest } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { ApiService } from '@taskora/core/api.service';
import { User } from '@taskora/core/models';
import { TOKEN_KEY, USER_KEY } from '@taskora/core/session-store';
import { tokenExpiry, withBearer } from '@taskora/core/session-token';
import { firstValueFrom, timeout } from 'rxjs';

import { LocalStore } from './local-store';
import { ErasurePendingError, ServerNotConfiguredError } from './login-error';
import { SecureStore } from './secure-store';
import { SERVER_TIMEOUT_MS, SERVER_URL } from './server-url';

/** Témoin « effacement de la base à refaire » : présent tant qu'un effacement n'a pas réussi. */
const ERASE_PENDING_KEY = 'taskora.erase-pending';

export type SessionCheck = 'expired' | 'ok' | 'unreachable';

@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly erasureFailedState = signal(false);
  /** La dernière déconnexion n'a pas pu tout effacer. */
  readonly erasureFailed = this.erasureFailedState.asReadonly();
  private readonly expiredState = signal(false);
  /** Une session a existé mais n'est plus valable : reconnexion à demander. */
  readonly expired = this.expiredState.asReadonly();
  private readonly userState = signal<null | User>(null);
  readonly user = this.userState.asReadonly();
  private readonly api = inject(ApiService);
  /** Double du témoin, au cas où son écriture échouerait. */
  private erasePending = false;
  /** Effacement du jeton refusé, à attendre avant d'en enregistrer un autre. */
  private expiring: Promise<void> = Promise.resolve();
  private readonly local = inject(LocalStore);
  private restoring: null | Promise<void> = null;
  private readonly secure = inject(SecureStore);
  private readonly server = inject(SERVER_URL);
  /** Ne sort pas du service : seul `authorize` s'en sert. */
  private token: null | string = null;

  /** Ajoute le jeton aux seules requêtes vers l'API du serveur configuré, hors routes publiques. */
  authorize<T>(request: HttpRequest<T>): HttpRequest<T> {
    if (!this.token || !this.server || !URL.canParse(request.url)) {
      return request;
    }
    const url = new URL(request.url);
    if (
      url.origin !== new URL(this.server).origin ||
      /\/api\/(auth|health)(\/|$)/.test(url.pathname)
    ) {
      return request;
    }
    return withBearer(request, this.token);
  }

  async hasStoredToken(): Promise<boolean> {
    return (await this.secure.get(TOKEN_KEY)) !== null;
  }

  async login(email: string, password: string): Promise<void> {
    await this.restore();
    if (!this.server) {
      throw new ServerNotConfiguredError();
    }
    // Avant l'appel : sans stockage sécurisé, ni le mot de passe ni un jeton inutilisable ne circulent.
    const previous = await this.storedUser();
    const { token, user } = await firstValueFrom(
      this.api.login(email, password).pipe(timeout(SERVER_TIMEOUT_MS)),
    );
    // Effacement resté en échec, ou autre compte : les données du précédent ne doivent pas être montrées.
    if ((await this.isErasePending()) || (previous && previous.id !== user.id)) {
      await this.eraseDatabase().catch(() => {
        throw new ErasurePendingError();
      });
    }
    await this.expiring;
    await this.secure.set(USER_KEY, JSON.stringify(user));
    await this.secure.set(TOKEN_KEY, token);
    this.token = token;
    this.userState.set(user);
    this.expiredState.set(false);
    this.erasureFailedState.set(false);
  }

  /** Déconnexion volontaire : chaque effacement est tenté, puis les échecs sont signalés. */
  async logout(): Promise<void> {
    const results = await Promise.allSettled([
      this.eraseDatabase(),
      this.secure.remove(TOKEN_KEY),
      this.secure.remove(USER_KEY),
    ]);
    const failed = results.some((result) => result.status === 'rejected');
    this.erasureFailedState.set(failed);
    this.token = null;
    this.userState.set(null);
    this.expiredState.set(false);
    if (failed) {
      throw new Error('Effacement des données locales incomplet.');
    }
  }

  /**
   * 401 reçu par cette requête. La session ne se termine que si la requête portait le jeton actuel, et
   * seul ce jeton est oublié : la base locale, donc les saisies non envoyées, est conservée.
   */
  refused(request: HttpRequest<unknown>): void {
    if (this.token && request.headers.get('Authorization') === `Bearer ${this.token}`) {
      this.expiring = this.expire();
    }
  }

  /** Reprend la session enregistrée, sans réseau. Exécutée une seule fois par démarrage. */
  restore(): Promise<void> {
    this.restoring ??= this.readStoredSession();
    return this.restoring;
  }

  /** Vérifie le jeton auprès du serveur ; seul un 401 met fin à la session (`refused`). */
  async verify(): Promise<SessionCheck> {
    if (!this.token) {
      return 'expired';
    }
    if (!this.server) {
      return 'unreachable';
    }
    try {
      await firstValueFrom(this.api.me().pipe(timeout(SERVER_TIMEOUT_MS)));
      return 'ok';
    } catch (error) {
      const refused = error instanceof HttpErrorResponse && error.status === 401;
      return refused && this.expired() ? 'expired' : 'unreachable';
    }
  }

  /**
   * Le témoin est écrit avant l'effacement, pour survivre à un arrêt de l'application en cours de route,
   * et retiré après un succès seulement.
   */
  private async eraseDatabase(): Promise<void> {
    this.erasePending = true;
    // Un témoin impossible à écrire n'empêche pas d'effacer.
    await this.secure.set(ERASE_PENDING_KEY, '1').catch(() => undefined);
    await this.local.destroy();
    this.erasePending = false;
    // Un témoin resté en place provoque seulement un effacement de plus à la prochaine connexion.
    await this.secure.remove(ERASE_PENDING_KEY).catch(() => undefined);
  }

  /** Oublie le jeton ; la base locale et l'utilisateur sont conservés. */
  private async expire(): Promise<void> {
    this.token = null;
    this.userState.set(null);
    this.expiredState.set(true);
    // Un jeton périmé non effacé est de nouveau écarté au démarrage suivant.
    await this.secure.remove(TOKEN_KEY).catch(() => undefined);
  }

  private async isErasePending(): Promise<boolean> {
    return this.erasePending || (await this.secure.get(ERASE_PENDING_KEY)) !== null;
  }

  private async readStoredSession(): Promise<void> {
    try {
      const token = await this.secure.get(TOKEN_KEY);
      if (token === null) {
        return;
      }
      const user = await this.storedUser();
      if (user && tokenExpiry(token) > Date.now()) {
        this.token = token;
        this.userState.set(user);
      } else {
        await this.expire();
      }
    } catch {
      // Stockage sécurisé illisible : l'application démarre sans session, rien n'est effacé.
    }
  }

  private async storedUser(): Promise<null | User> {
    const raw = await this.secure.get(USER_KEY);
    try {
      return raw === null ? null : (JSON.parse(raw) as User);
    } catch {
      return null;
    }
  }
}
