import { HttpErrorResponse } from '@angular/common/http';
import { computed, inject, Injectable, InjectionToken, signal } from '@angular/core';
import { ApiService } from '@taskora/core/api.service';
import { User } from '@taskora/core/models';
import { TOKEN_KEY, USER_KEY } from '@taskora/core/session-store';
import { tokenExpiry } from '@taskora/core/session-token';
import { firstValueFrom, timeout } from 'rxjs';

import { FileStore } from './file-store';
import { LocalStore } from './local-store';
import { ErasurePendingError, ServerNotConfiguredError } from './login-error';
import { MobileApi, SessionAnswer } from './mobile-api.service';
import { SecureStore } from './secure-store';
import { SERVER_TIMEOUT_MS, SERVER_URL } from './server-url';

/** Jeton de la session longue : ne sert qu'à demander un nouveau jeton d'accès. */
const REFRESH_KEY = 'taskora.refresh';
/** Marque « effacement à terminer » : posée avant, retirée une fois tout effacé. */
const ERASE_PENDING_KEY = 'taskora.erase-pending';

export const FETCH = new InjectionToken<(url: string, init: RequestInit) => Promise<Response>>(
  'FETCH',
  { factory: () => (url, init) => fetch(url, init), providedIn: 'root' },
);

export type SessionCheck = 'expired' | 'ok' | 'unreachable';

/** Session au moment où une requête part. */
export interface SessionLease {
  epoch: number;
  /** `null` : jeton d'accès à renouveler avant l'envoi. */
  token: null | string;
}

/** La session a changé pendant la requête : sa réponse ne concerne plus personne. */
export class SessionChangedError extends Error {}

/**
 * Session de l'application. Les données du téléphone appartiennent à `account` ; elles restent lisibles
 * quand la session est refusée (`expired`) ou hors ligne, jusqu'à une déconnexion ou un autre compte.
 */
@Injectable({ providedIn: 'root' })
export class SessionService {
  private readonly accountState = signal<null | User>(null);
  /** Compte dont les données sont sur ce téléphone, même si sa session est refusée. */
  readonly account = this.accountState.asReadonly();
  private readonly erasureFailedState = signal(false);
  /** Le dernier effacement n'a pas pu tout effacer. */
  readonly erasureFailed = this.erasureFailedState.asReadonly();
  private readonly expiredState = signal(false);
  /** Une session a existé mais n'est plus valable : reconnexion à demander. */
  readonly expired = this.expiredState.asReadonly();
  private readonly longSessionState = signal(false);
  /** Le serveur prolonge la session ; faux avec un serveur antérieur. */
  readonly longSession = this.longSessionState.asReadonly();
  /** Utilisateur de la session ouverte. */
  readonly user = computed(() => (this.expiredState() ? null : this.accountState()));

  private readonly api = inject(ApiService);
  /** Change à chaque connexion et déconnexion : ce qui a commencé avant n'a plus d'effet. */
  private epoch = 0;
  /** Double de la marque, au cas où son écriture échouerait. */
  private erasePending = false;
  private readonly fetchImpl = inject(FETCH);
  private readonly files = inject(FileStore);
  private readonly local = inject(LocalStore);
  private readonly mobileApi = inject(MobileApi);
  // Les jetons ne sortent pas du service : seul l'intercepteur les reçoit, requête par requête.
  private refreshToken: null | string = null;
  private renewing: null | Promise<string> = null;
  private restoring: null | Promise<void> = null;
  private readonly secure = inject(SecureStore);
  private readonly server = inject(SERVER_URL);
  private token: null | string = null;
  /** Écritures des jetons, une à une : un effacement passe toujours après celles déjà commencées. */
  private writes: Promise<unknown> = Promise.resolve();

  /**
   * Lecture en continu d'une route de l'API, signée comme les autres requêtes. Une redirection est une
   * erreur : le jeton ne part jamais vers un autre hôte.
   */
  async fetch(url: string, signal: AbortSignal): Promise<Response> {
    const lease = this.lease(url);
    if (!lease) {
      throw new SessionChangedError();
    }
    const send = (token: string) =>
      this.fetchImpl(url, {
        cache: 'no-store',
        credentials: 'omit',
        headers: { Authorization: `Bearer ${token}` },
        redirect: 'error',
        signal,
      });
    const first = lease.token ?? (await this.renewed(lease));
    const response = await send(first);
    if (response.status !== 401) {
      return response;
    }
    const token = await this.renewed({ epoch: lease.epoch, token: first });
    const replayed = await send(token);
    if (replayed.status === 401) {
      this.refused(token);
    }
    return replayed;
  }

  async hasStoredToken(): Promise<boolean> {
    return (await this.secure.get(TOKEN_KEY)) !== null;
  }

  /**
   * De quoi signer une requête vers cette adresse ; `null` : requête à envoyer telle quelle (autre
   * origine, route publique, pas de session).
   */
  lease(address: string): null | SessionLease {
    if (!(this.token || this.refreshToken) || !this.server || !URL.canParse(address)) {
      return null;
    }
    const url = new URL(address);
    if (
      url.origin !== new URL(this.server).origin ||
      /\/api\/(auth|health)(\/|$)/.test(url.pathname)
    ) {
      return null;
    }
    return { epoch: this.epoch, token: this.token };
  }

  async login(email: string, password: string): Promise<void> {
    await this.restore();
    if (!this.server) {
      throw new ServerNotConfiguredError();
    }
    // Avant l'appel : sans stockage sécurisé, ni le mot de passe ni un jeton inutilisable ne circulent.
    const previous = await this.storedUser();
    const answer = await firstValueFrom(
      this.mobileApi.login(email, password).pipe(timeout(SERVER_TIMEOUT_MS)),
    );
    const { refreshToken = null, token, user } = answer;
    const replaced = this.refreshToken;
    // Effacement resté en échec, ou autre compte : les données du précédent ne doivent pas être montrées.
    const erase = (await this.isErasePending()) || (previous !== null && previous.id !== user.id);
    this.epoch++;
    if (erase) {
      this.forget();
      await this.eraseData().catch(() => {
        this.erasureFailedState.set(true);
        throw new ErasurePendingError();
      });
    }
    await this.exclusive(async () => {
      await this.secure.set(USER_KEY, JSON.stringify(user));
      await (refreshToken
        ? this.secure.set(REFRESH_KEY, refreshToken)
        : this.secure.remove(REFRESH_KEY));
      await this.secure.set(TOKEN_KEY, token);
    });
    this.token = token;
    this.refreshToken = refreshToken;
    this.longSessionState.set(refreshToken !== null);
    this.accountState.set(user);
    this.expiredState.set(false);
    this.erasureFailedState.set(false);
    if (erase) {
      // En dernier : tuée avant, l'application efface tout au redémarrage plutôt que de mêler deux comptes.
      await this.clearErasePending();
    }
    this.revoke(replaced);
  }

  /** Déconnexion volontaire, possible hors ligne : tout est effacé, puis les échecs sont signalés. */
  async logout(): Promise<void> {
    const refreshToken = this.refreshToken;
    this.epoch++;
    this.forget();
    this.revoke(refreshToken);
    if (!(await this.eraseEverything())) {
      throw new Error('Effacement des données locales incomplet.');
    }
  }

  /**
   * 401 reçu avec ce jeton, renouvellement compris. La session ne se termine que s'il est encore celui en
   * service, et seuls les jetons sont oubliés : base, fichiers et profil sont conservés.
   */
  refused(token: string): void {
    if (this.token === token) {
      this.expire();
    }
  }

  /**
   * Jeton à employer à la place de celui de `lease`, refusé ou expiré. Un seul renouvellement à la fois,
   * partagé par toutes les requêtes. Rejette avec l'erreur du renouvellement.
   */
  async renewed(lease: SessionLease): Promise<string> {
    if (lease.epoch !== this.epoch) {
      throw new SessionChangedError();
    }
    if (this.token && this.token !== lease.token) {
      return this.token;
    }
    if (!this.refreshToken) {
      this.expire();
      throw new HttpErrorResponse({ status: 401, statusText: 'Unauthorized' });
    }
    this.renewing ??= this.renew(this.refreshToken).finally(() => (this.renewing = null));
    return this.renewing;
  }

  /** Base illisible : données et fichiers effacés, session gardée. */
  async resetData(): Promise<void> {
    await this.local.destroy();
    await this.files.clear();
  }

  /** Reprend la session enregistrée, sans réseau. Exécutée une seule fois par démarrage. */
  restore(): Promise<void> {
    this.restoring ??= this.readStoredSession();
    return this.restoring;
  }

  /** Vérifie le jeton auprès du serveur ; seul un refus met fin à la session. */
  async verify(): Promise<SessionCheck> {
    if (!this.user()) {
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

  private async clearErasePending(): Promise<void> {
    this.erasePending = false;
    // Une marque restée en place provoque seulement un effacement de plus.
    await this.secure.remove(ERASE_PENDING_KEY).catch(() => undefined);
  }

  /** Base et fichiers ; la marque est posée avant, et laissée à l'appelant. */
  private async eraseData(): Promise<void> {
    await this.markErasePending();
    const results = await Promise.allSettled([this.local.destroy(), this.files.clear()]);
    if (results.some((result) => result.status === 'rejected')) {
      throw new Error('Effacement des données locales incomplet.');
    }
  }

  /** Chaque effacement est tenté ; la marque n'est retirée que s'ils ont tous réussi. */
  private async eraseEverything(): Promise<boolean> {
    await this.markErasePending();
    const results = await Promise.allSettled([
      this.local.destroy(),
      this.files.clear(),
      ...[TOKEN_KEY, REFRESH_KEY, USER_KEY].map((key) =>
        this.exclusive(() => this.secure.remove(key)),
      ),
    ]);
    const erased = results.every((result) => result.status === 'fulfilled');
    this.erasureFailedState.set(!erased);
    if (erased) {
      await this.clearErasePending();
    }
    return erased;
  }

  private exclusive<T>(write: () => Promise<T>): Promise<T> {
    const result = this.writes.then(write);
    this.writes = result.catch(() => undefined);
    return result;
  }

  /** Session refusée : oublie les jetons, garde les données et le profil. */
  private expire(): void {
    this.token = null;
    this.refreshToken = null;
    this.expiredState.set(true);
    for (const key of [TOKEN_KEY, REFRESH_KEY]) {
      // Un jeton refusé non effacé le sera de nouveau au démarrage suivant.
      void this.exclusive(() => this.secure.remove(key)).catch(() => undefined);
    }
  }

  /** Plus de compte affiché, avant même que ses données soient effacées. */
  private forget(): void {
    this.token = null;
    this.refreshToken = null;
    this.accountState.set(null);
    this.expiredState.set(false);
  }

  private async isErasePending(): Promise<boolean> {
    return this.erasePending || (await this.secure.get(ERASE_PENDING_KEY)) !== null;
  }

  private async markErasePending(): Promise<void> {
    this.erasePending = true;
    // Une marque impossible à écrire n'empêche pas d'effacer.
    await this.secure.set(ERASE_PENDING_KEY, '1').catch(() => undefined);
  }

  private async readStoredSession(): Promise<void> {
    try {
      if (await this.isErasePending()) {
        await this.eraseEverything();
        return;
      }
      const [token, refreshToken, user] = [
        await this.secure.get(TOKEN_KEY),
        await this.secure.get(REFRESH_KEY),
        await this.storedUser(),
      ];
      if (!user) {
        for (const key of [TOKEN_KEY, REFRESH_KEY]) {
          await this.secure.remove(key);
        }
        return;
      }
      this.accountState.set(user);
      const valid = token !== null && tokenExpiry(token) > Date.now();
      if (!valid && !refreshToken) {
        this.expire();
        await this.writes;
        return;
      }
      this.token = valid ? token : null;
      this.refreshToken = refreshToken;
      this.longSessionState.set(refreshToken !== null);
    } catch {
      // Stockage sécurisé illisible : l'application démarre sans session, rien n'est effacé.
    }
  }

  private async renew(presented: string): Promise<string> {
    const epoch = this.epoch;
    let answer: SessionAnswer;
    try {
      answer = await firstValueFrom(
        this.mobileApi.refresh(presented).pipe(timeout(SERVER_TIMEOUT_MS)),
      );
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 401 && epoch === this.epoch) {
        this.expire();
      }
      throw error;
    }
    const { refreshToken, token, user } = answer ?? {};
    if (epoch !== this.epoch) {
      this.revoke(refreshToken ?? null);
      throw new SessionChangedError();
    }
    if (!token || !refreshToken || user?.id !== this.accountState()?.id) {
      throw new Error('Réponse de renouvellement inattendue.');
    }
    await this.exclusive(async () => {
      if (epoch !== this.epoch) {
        throw new SessionChangedError();
      }
      // Gardé avant d'être employé, et avant le jeton d'accès : tuée à tout moment, l'application garde un
      // jeton présentable, l'ancien (que le serveur accepte tant que le nouveau n'a pas servi) ou le nouveau.
      await this.secure.set(REFRESH_KEY, refreshToken);
      this.refreshToken = refreshToken;
      await this.secure.set(TOKEN_KEY, token).catch(() => undefined);
      await this.secure.set(USER_KEY, JSON.stringify(user)).catch(() => undefined);
    });
    if (epoch !== this.epoch) {
      throw new SessionChangedError();
    }
    this.token = token;
    this.accountState.set(user);
    return token;
  }

  /** Au mieux : hors ligne, la session du serveur s'éteint d'elle-même à son échéance. */
  private revoke(refreshToken: null | string): void {
    if (refreshToken && this.server) {
      this.mobileApi
        .logout(refreshToken)
        .pipe(timeout(SERVER_TIMEOUT_MS))
        .subscribe({ error: () => undefined });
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
