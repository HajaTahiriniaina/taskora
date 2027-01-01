// Démarre l'application (vraie configuration, vraies routes, vrai ion-router-outlet) avec un stockage
// et un réseau simulés, et manipule les pages comme un utilisateur.
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ApplicationInitStatus } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { provideIonicAngular } from '@ionic/angular';

import { App } from '../src/app/app';
import { appConfig } from '../src/app/app.config';
import { DeviceEvents } from '../src/app/core/device-events';
import { ExternalLinks } from '../src/app/core/external-links';
import { FileStore } from '../src/app/core/file-store';
import { LocalStore, Snapshot } from '../src/app/core/local-store';
import { SecureStore } from '../src/app/core/secure-store';
import { SERVER_URL } from '../src/app/core/server-url';
import {
  FakeDeviceEvents,
  FakeExternalLinks,
  FakeFileStore,
  FakeLocalStore,
  FakeSecureStore,
  jwt,
  SERVER,
  USER,
} from './fakes';
import { snapshot, summary } from './fixtures';

export interface Options {
  device?: FakeDeviceEvents;
  files?: FakeFileStore;
  local?: FakeLocalStore;
  secure?: FakeSecureStore;
  serverUrl?: null | string;
}

/** Stockage d'un utilisateur déjà connecté ; `refresh` : jeton de la session longue. */
export function signedIn(token = jwt(), refresh?: string): FakeSecureStore {
  const secure = new FakeSecureStore();
  secure.values.set('taskora.token', token);
  if (refresh) {
    secure.values.set('taskora.refresh', refresh);
  }
  secure.values.set('taskora.user', JSON.stringify(USER));
  return secure;
}

/**
 * Fournisseurs de l'application, réseau et stockages simulés. `appConfig` doit fournir HttpClient
 * (et ses intercepteurs) : seul le transport est remplacé ici.
 */
export function providers(options: Options = {}) {
  const secure = options.secure ?? new FakeSecureStore();
  const local = options.local ?? new FakeLocalStore();
  const files = options.files ?? new FakeFileStore();
  const device = options.device ?? new FakeDeviceEvents();
  const links = new FakeExternalLinks();
  TestBed.configureTestingModule({
    providers: [
      ...appConfig.providers,
      provideIonicAngular({ animated: false, hardwareBackButton: true }),
      provideHttpClientTesting(),
      {
        provide: SERVER_URL,
        useValue: options.serverUrl === undefined ? SERVER : options.serverUrl,
      },
      { provide: SecureStore, useValue: secure },
      { provide: LocalStore, useValue: local },
      { provide: FileStore, useValue: files },
      { provide: DeviceEvents, useValue: device },
      { provide: ExternalLinks, useValue: links },
    ],
  });
  return { device, files, links, local, secure };
}

export async function settle(fixture?: ComponentFixture<unknown>) {
  for (let i = 0; i < 4; i++) {
    await new Promise((resolve) => setTimeout(resolve, 0));
    fixture?.detectChanges();
  }
}

export async function startApp(url = '/', options: Options = {}) {
  const stores = providers(options);
  await TestBed.inject(ApplicationInitStatus).donePromise;
  const fixture = TestBed.createComponent(App);
  document.body.appendChild(fixture.nativeElement);
  const router = TestBed.inject(Router);
  const http = TestBed.inject(HttpTestingController);
  await router.navigateByUrl(url);
  await settle(fixture);
  // Les pages sont chargées à la demande : la première peut tarder sur une machine occupée.
  await vi.waitFor(() => {
    fixture.detectChanges();
    expect(
      document.querySelector('ion-router-outlet > .ion-page:not(.ion-page-invisible)'),
    ).not.toBeNull();
  });

  /** Élément de la page affichée (les pages gardées dans la pile d'Ionic sont ignorées). */
  const query = (testId: string): HTMLElement | null =>
    [...document.querySelectorAll<HTMLElement>(`[data-testid="${testId}"]`)].find(
      (el) => !el.closest('.ion-page-hidden, .ion-page-invisible'),
    ) ?? null;

  const get = (testId: string): HTMLElement => {
    const el = query(testId);
    if (!el) {
      throw new Error(`data-testid="${testId}" introuvable sur ${router.url}`);
    }
    return el;
  };

  const waitFor = async (assertion: () => void) => {
    await vi.waitFor(
      () => {
        fixture.detectChanges();
        assertion();
      },
      { interval: 10, timeout: 2000 },
    );
  };

  return {
    ...stores,
    click: async (testId: string) => {
      get(testId).click();
      await settle(fixture);
    },
    /** Saisie dans un champ natif ou un ion-input. */
    fill: async (testId: string, value: string) => {
      const host = get(testId);
      if (host instanceof HTMLInputElement) {
        host.value = value;
        host.dispatchEvent(new Event('input', { bubbles: true }));
        host.dispatchEvent(new Event('change', { bubbles: true }));
      } else {
        (host as HTMLElement & { value: string }).value = value;
        for (const type of ['ionInput', 'ionChange']) {
          host.dispatchEvent(new CustomEvent(type, { bubbles: true, detail: { value } }));
        }
      }
      await settle(fixture);
    },
    fixture,
    get,
    http,
    query,
    router,
    settle: () => settle(fixture),
    text: (testId: string) => (get(testId).textContent ?? '').replace(/\s+/g, ' ').trim(),
    waitFor,
  };
}

/** Base déjà remplie : tableaux 1 et 2, le premier copié. */
export async function copiedStore(copy: Snapshot = snapshot(1), at = Date.now()) {
  const local = new FakeLocalStore();
  const { board } = copy;
  await local.saveBoards(local.generation, [
    summary(board.id, {
      background: board.background,
      favorite: board.favorite,
      title: board.title,
    }),
    summary(board.id + 1),
  ]);
  await local.replaceBoard(local.generation, copy, 'W/"a"', at);
  return local;
}

/** Retire l'application et les surcouches Ionic ajoutées au document. */
export function cleanDocument() {
  document.body.innerHTML = '';
}
