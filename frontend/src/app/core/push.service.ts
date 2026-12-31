import { inject, Injectable, signal } from '@angular/core';
import { Router } from '@angular/router';
import { ApiService, PushDevice } from '@taskora/core/api.service';
import { firstValueFrom } from 'rxjs';

import { AuthService, SessionEnd } from './auth.service';
import { NotificationService } from './notification.service';
import { clearPushSession, readPushSession, writePushSession } from './push-session';

/**
 * unsupported: no Web Push in this browser (or iPhone outside the Home Screen app)
 * denied: blocked in the browser settings · off: not enabled yet · on: banners active
 */
export type PushState = 'denied' | 'off' | 'on' | 'unconfigured' | 'unsupported';

/**
 * Browser notifications (Web Push). The service worker (/push-sw.js) shows the banners sent by the
 * API; this service registers it, subscribes this browser (after an explicit click: browsers only
 * allow the permission prompt on a user gesture) and keeps the subscription tied to the logged-in user.
 * When the session expires, this browser is unsubscribed on the spot (or by the worker, at the next
 * message) and subscribed again when the same account logs back in (SC-PUSH-011).
 */
@Injectable({ providedIn: 'root' })
export class PushService {
  private api = inject(ApiService);
  private auth = inject(AuthService);
  private notifs = inject(NotificationService);
  private router = inject(Router);

  readonly state = signal<PushState>('off');
  readonly busy = signal(false);
  readonly devices = signal<PushDevice[]>([]);
  /** Hash of this browser's endpoint, to mark "this device" in the list */
  readonly currentHash = signal<null | string>(null);
  /** start() / enable() in progress */
  private active = new Set<Promise<unknown>>();
  /** End of the previous session's work: the next start() waits for it. */
  private cleanup: null | Promise<unknown> = null;
  /** forget() or disable() in progress: they unsubscribe and clear the record themselves. */
  private leaving = false;
  private listening = false;
  private registration: null | ServiceWorkerRegistration = null;
  /** Changes when the session ends: what start() / enable() were doing is then given up. */
  private run = 0;
  private started = false;

  constructor() {
    this.auth.sessionEnded.subscribe((end) => this.onSessionEnd(end));
  }

  get supported(): boolean {
    return (
      typeof window !== 'undefined' &&
      'serviceWorker' in navigator &&
      'PushManager' in window &&
      'Notification' in window &&
      window.isSecureContext
    );
  }

  /** At login / app start: registers the worker, re-links an existing subscription to the current user. */
  async start() {
    if (this.started) return;
    this.started = true;
    if (!this.supported) {
      this.state.set('unsupported');
      return;
    }
    if (Notification.permission === 'denied') {
      this.state.set('denied');
      await this.dropForeignSession();
      return;
    }
    if (!this.listening) {
      this.listening = true;
      navigator.serviceWorker.addEventListener('message', (e) => this.onWorkerMessage(e));
    }
    await this.track(this.link(this.run));
  }

  /** "Activer": asks the permission (must run from a click) then subscribes this browser. */
  async enable(): Promise<boolean> {
    if (!this.supported) return false;
    return this.track(this.activate(this.run));
  }

  /** "Désactiver" on this browser. */
  async disable() {
    const run = this.run;
    this.busy.set(true);
    this.leaving = true;
    try {
      const sub = await this.currentSubscription();
      if (sub) {
        await firstValueFrom(this.api.pushUnsubscribe(sub.endpoint)).catch(() => undefined);
        await sub.unsubscribe();
      }
      await clearPushSession();
      this.state.set(this.supported ? 'off' : 'unsupported');
      this.currentHash.set(null);
      this.leaving = false;
      if (run === this.run) await this.loadDevices();
    } finally {
      this.leaving = false;
      this.busy.set(false);
    }
  }

  /** Logout: this browser stops receiving the previous user's notifications. */
  async forget() {
    this.giveUp();
    this.leaving = true;
    const work = this.release();
    // Something still running may write the record after us: cleared again once it is over.
    this.cleanup = Promise.allSettled([work, ...this.active]).then(() => clearPushSession());
    await work;
    this.leaving = false;
  }

  async test() {
    const sub = await this.registration?.pushManager.getSubscription();
    if (sub) await firstValueFrom(this.api.pushTest(sub.endpoint));
  }

  async loadDevices() {
    try {
      const config = await firstValueFrom(this.api.pushConfig());
      this.devices.set(config.devices);
      if (!config.configured && this.state() === 'off') this.state.set('unconfigured');
    } catch {
      /* ignore */
    }
  }

  async removeDevice(d: PushDevice) {
    if (d.endpointHash === this.currentHash()) {
      await this.disable();
      return;
    }
    await firstValueFrom(this.api.pushRemoveDevice(d.id));
    this.devices.update((list) => list.filter((x) => x.id !== d.id));
  }

  private async activate(run: number): Promise<boolean> {
    this.busy.set(true);
    try {
      const config = await firstValueFrom(this.api.pushConfig());
      if (run !== this.run) return false;
      if (!config.configured) {
        this.state.set('unconfigured');
        return false;
      }
      const permission = await Notification.requestPermission();
      if (run !== this.run) return false;
      if (permission !== 'granted') {
        this.state.set(permission === 'denied' ? 'denied' : 'off');
        return false;
      }
      const reg =
        this.registration ??
        (this.registration = await navigator.serviceWorker.register('/push-sw.js', { scope: '/' }));
      await navigator.serviceWorker.ready;
      const existing = await reg.pushManager.getSubscription();
      if (run !== this.run) return false;
      const sub = existing ?? (await this.subscribe(reg, config.publicKey, run));
      if (!sub || !(await this.attach(sub, run))) return false;
      await this.loadDevices();
      return true;
    } finally {
      this.busy.set(false);
    }
  }

  /** Ties the subscription to the logged-in user. False when the session ended meanwhile. */
  private async attach(sub: PushSubscription, run: number): Promise<boolean> {
    await firstValueFrom(this.api.pushSubscribe(sub.toJSON(), deviceLabel()));
    if (run !== this.run) return false;
    const account = this.auth.user()?.id;
    const expiresAt = this.auth.expiresAt();
    if (account !== undefined && expiresAt !== null) await writePushSession({ account, expiresAt });
    else await clearPushSession(); // never leave the date of another session
    const hash = await endpointHash(sub);
    if (run !== this.run) return false;
    this.currentHash.set(hash);
    this.state.set('on');
    return true;
  }

  /** This browser's subscription, even when start() did not get to register the worker. */
  private async currentSubscription(): Promise<null | PushSubscription> {
    if (!this.supported) return null;
    const registration =
      this.registration ?? (await navigator.serviceWorker.getRegistration('/')) ?? null;
    return registration ? registration.pushManager.getSubscription() : null;
  }

  /** Removes the record of another account. True when the record is the current account's. */
  private async dropForeignSession(): Promise<boolean> {
    const record = await readPushSession();
    const account = this.auth.user()?.id;
    if (!record || account === undefined) return false;
    if (record.account === account) return true;
    await clearPushSession();
    return false;
  }

  private giveUp() {
    this.run += 1;
    this.started = false;
    this.state.set(this.supported ? 'off' : 'unsupported');
    this.devices.set([]);
    this.currentHash.set(null);
  }

  private async link(run: number) {
    try {
      if (this.cleanup) await this.cleanup;
      if (run !== this.run) return;
      this.registration = await navigator.serviceWorker.register('/push-sw.js', { scope: '/' });
      const existing = await this.registration.pushManager.getSubscription();
      if (run !== this.run) return;
      const sub =
        existing && Notification.permission === 'granted' ? existing : await this.resume(run);
      if (sub)
        await this.attach(sub, run); // same browser, maybe another account
      else if (run === this.run) this.state.set('off');
    } catch {
      if (run === this.run) this.state.set('unsupported'); // service workers blocked (private window, embedded browser…)
    }
  }

  /**
   * Session over. When it expired, this browser is unsubscribed right away without the API, which
   * would answer 401; the record is kept to subscribe again when the same account comes back.
   */
  private onSessionEnd(end: SessionEnd) {
    this.giveUp();
    if (end.reason !== 'expired' || this.leaving || !this.supported) return;
    this.cleanup = Promise.allSettled([this.cleanup, this.releaseLocally(end), ...this.active]);
  }

  private onWorkerMessage(e: MessageEvent) {
    const data = e.data as null | { type?: string; url?: string };
    if (data?.type === 'taskora-push' && this.auth.token()) this.notifs.load();
    if (
      data?.type === 'taskora-open' &&
      typeof data.url === 'string' &&
      data.url.startsWith('/') &&
      !data.url.startsWith('//')
    ) {
      this.router.navigateByUrl(data.url);
    }
  }

  private async release() {
    try {
      const sub = await this.currentSubscription();
      if (sub) {
        await firstValueFrom(this.api.pushUnsubscribe(sub.endpoint)).catch(() => undefined);
        await sub.unsubscribe();
      }
    } catch {
      /* ignore */
    }
    await clearPushSession();
  }

  private async releaseLocally({ account, expiresAt }: SessionEnd) {
    try {
      const sub = await this.currentSubscription();
      if (!sub) return;
      const record = await readPushSession();
      // Logged in again from another tab: the subscription belongs to that newer session
      if (record && expiresAt !== null && record.expiresAt > expiresAt) return;
      if (!record && account !== null && expiresAt !== null) {
        await writePushSession({ account, expiresAt });
      }
      await sub.unsubscribe();
    } catch {
      /* the worker unsubscribes at the next message */
    }
  }

  /** Subscription ended with the previous session: subscribes again, for the same account only. */
  private async resume(run: number): Promise<null | PushSubscription> {
    const same = await this.dropForeignSession();
    if (!same || Notification.permission !== 'granted' || run !== this.run) return null;
    try {
      const config = await firstValueFrom(this.api.pushConfig());
      if (!config.configured || run !== this.run) return null;
      return await this.subscribe(this.registration!, config.publicKey, run);
    } catch {
      return null; // a click is required (Safari): the user can still enable them
    }
  }

  /** New subscription of this browser, cancelled when the session ended meanwhile. */
  private async subscribe(
    registration: ServiceWorkerRegistration,
    publicKey: string,
    run: number,
  ): Promise<null | PushSubscription> {
    const sub = await registration.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: base64UrlToBytes(publicKey),
    });
    if (run === this.run) return sub;
    await sub.unsubscribe();
    return null;
  }

  private async track<T>(work: Promise<T>): Promise<T> {
    this.active.add(work);
    try {
      return await work;
    } finally {
      this.active.delete(work);
    }
  }
}

/** Same hash as the API's (`endpointHash`). */
async function endpointHash(sub: PushSubscription): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(sub.endpoint));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const padded = (value + '='.repeat((4 - (value.length % 4)) % 4))
    .replace(/-/g, '+')
    .replace(/_/g, '/');
  const raw = atob(padded);
  const out = new Uint8Array(new ArrayBuffer(raw.length));
  for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
  return out;
}

/** "Chrome · macOS": shown in the list of devices. */
function deviceLabel(): string {
  const ua = navigator.userAgent;
  const browser = /Edg\//.test(ua)
    ? 'Edge'
    : /OPR\//.test(ua)
      ? 'Opera'
      : /Firefox\//.test(ua)
        ? 'Firefox'
        : /Chrome\//.test(ua)
          ? 'Chrome'
          : /Safari\//.test(ua)
            ? 'Safari'
            : 'Navigateur';
  const os = /iPhone|iPad/.test(ua)
    ? 'iOS'
    : /Android/.test(ua)
      ? 'Android'
      : /Mac OS X/.test(ua)
        ? 'macOS'
        : /Windows/.test(ua)
          ? 'Windows'
          : /Linux/.test(ua)
            ? 'Linux'
            : '';
  return os ? `${browser} · ${os}` : browser;
}
