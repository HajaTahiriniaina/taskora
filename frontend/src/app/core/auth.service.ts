import { inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { ApiService } from '@taskora/core/api.service';
import { User } from '@taskora/core/models';
import { Subject, tap } from 'rxjs';

const TOKEN_KEY = 'taskora.token';
const USER_KEY = 'taskora.user';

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

  /** Emitted at each end of session, once the token and the profile are cleared. */
  readonly sessionEnded = new Subject<SessionEnd>();
  readonly token = signal<null | string>(this.read(TOKEN_KEY));
  readonly user = signal<null | User>(JSON.parse(this.read(USER_KEY) ?? 'null'));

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
    const keepStored = reason === 'expired' && this.read(TOKEN_KEY) !== this.token();
    this.endedSessions += 1;
    this.token.set(null);
    this.user.set(null);
    try {
      if (!keepStored) {
        localStorage.removeItem(TOKEN_KEY);
        localStorage.removeItem(USER_KEY);
      }
    } catch {
      /* ignore */
    }
    this.sessionEnded.next(end);
  }

  /** Expiry of the current token, in milliseconds. */
  expiresAt(): null | number {
    const exp = this.expiry(this.token() ?? '');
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
    this.write(USER_KEY, JSON.stringify(user));
  }

  logout(reason: SessionEndReason = 'logout') {
    this.endSession(reason);
    this.router.navigateByUrl('/login');
  }

  private store(token: string, user: User) {
    this.token.set(token);
    this.write(TOKEN_KEY, token);
    this.setUser(user);
  }

  /** Expiry in milliseconds: NaN without `exp`, -Infinity when the token is unreadable. */
  private expiry(token: string): number {
    try {
      const payload = JSON.parse(atob(token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')));
      return payload.exp * 1000;
    } catch {
      return -Infinity;
    }
  }

  private isExpired(token: string): boolean {
    return this.expiry(token) < Date.now();
  }

  private read(key: string): null | string {
    try {
      return localStorage.getItem(key);
    } catch {
      return null;
    }
  }

  private write(key: string, value: string) {
    try {
      localStorage.setItem(key, value);
    } catch {
      /* ignore */
    }
  }
}
