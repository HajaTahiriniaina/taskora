import { inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { ApiService } from '@taskora/core/api.service';
import { User } from '@taskora/core/models';
import { TOKEN_KEY, USER_KEY } from '@taskora/core/session-store';
import { tokenExpiry } from '@taskora/core/session-token';
import { Subject, tap } from 'rxjs';

import { BrowserSessionStore } from './browser-session-store';

/** logout: asked by the user · expired: refused by the API (401) or found expired by a route guard */
export type SessionEndReason = 'expired' | 'logout';

export interface SessionEnd {
  /** Account whose session ended */
  account: null | number;
  /** Expiry of its token, in milliseconds */
  expiresAt: null | number;
  reason: SessionEndReason;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private api = inject(ApiService);
  private endedSessions = 0;
  private router = inject(Router);
  private stored = inject(BrowserSessionStore);

  /** Emitted at each end of session, once the token and the profile are cleared. */
  readonly sessionEnded = new Subject<SessionEnd>();
  readonly token = signal<null | string>(this.stored.get(TOKEN_KEY));
  readonly user = signal<null | User>(JSON.parse(this.stored.get(USER_KEY) ?? 'null'));

  /**
   * Changes at each end of session. Compare it before and after a wait: when it differs, the
   * answer belongs to a finished session and must be ignored.
   */
  get sessionId(): number {
    return this.endedSessions;
  }

  /** Clears the session without navigating (route guards redirect themselves). */
  endSession(reason: SessionEndReason) {
    const end = { account: this.user()?.id ?? null, expiresAt: this.expiresAt(), reason };
    // Expired here, but logged in again from another tab: that newer session stays stored.
    const keepStored = reason === 'expired' && this.stored.get(TOKEN_KEY) !== this.token();
    this.endedSessions += 1;
    this.token.set(null);
    this.user.set(null);
    if (!keepStored) {
      this.stored.remove(TOKEN_KEY);
      this.stored.remove(USER_KEY);
    }
    this.sessionEnded.next(end);
  }

  /** Expiry of the current token, in milliseconds. */
  expiresAt(): null | number {
    const exp = tokenExpiry(this.token() ?? '');
    return Number.isFinite(exp) ? exp : null;
  }

  /** Not a computed(): the token also expires while the tab stays open. */
  isLoggedIn(): boolean {
    const token = this.token();
    return !!token && !this.isExpired(token);
  }

  login(email: string, password: string) {
    return this.api.login(email, password).pipe(tap((r) => this.store(r.token, r.user)));
  }

  register(name: string, email: string, password: string, inviteToken?: string) {
    return this.api
      .register(name, email, password, inviteToken)
      .pipe(tap((r) => this.store(r.token, r.user)));
  }

  refreshProfile() {
    const session = this.sessionId;
    this.api.me().subscribe((u) => {
      if (session === this.sessionId) this.setUser(u);
    });
  }

  setUser(user: User) {
    this.user.set(user);
    this.stored.set(USER_KEY, JSON.stringify(user));
  }

  logout(reason: SessionEndReason = 'logout') {
    this.endSession(reason);
    this.router.navigateByUrl('/login');
  }

  private store(token: string, user: User) {
    this.token.set(token);
    this.stored.set(TOKEN_KEY, token);
    this.setUser(user);
  }

  private isExpired(token: string): boolean {
    return tokenExpiry(token) < Date.now();
  }
}
