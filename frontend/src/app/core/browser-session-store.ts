import { Injectable } from '@angular/core';
import { SessionStore } from '@taskora/core/session-store';

/** Session du web dans localStorage. Stockage refusé par le navigateur : aucune session gardée. */
@Injectable({ providedIn: 'root' })
export class BrowserSessionStore extends SessionStore {
  get(key: string): null | string {
    try {
      return localStorage.getItem(key);
    } catch {
      return null;
    }
  }

  remove(key: string): void {
    try {
      localStorage.removeItem(key);
    } catch {
      /* ignore */
    }
  }

  set(key: string, value: string): void {
    try {
      localStorage.setItem(key, value);
    } catch {
      /* ignore */
    }
  }
}
