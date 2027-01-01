import { TestBed } from '@angular/core/testing';

import { cleanDocument, startApp } from '../../../testing/harness';
import { DeviceEvents } from '../core/device-events';
import { ExternalLinks } from '../core/external-links';
import { FileStore } from '../core/file-store';
import { LocalStore } from '../core/local-store';
import { SecureStore } from '../core/secure-store';
import { platformProviders } from './platform';
import { platformProviders as browserProviders } from './platform.browser';

const NOTICE = 'Mode essai navigateur : données non chiffrées, non conservées';

describe('Remplaçants du mode essai navigateur', () => {
  function stores() {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: browserProviders });
    return { local: TestBed.inject(LocalStore), secure: TestBed.inject(SecureStore) };
  }

  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
  });

  it('SC-MOB-014 écrit, relit et efface en mémoire', async () => {
    const { local, secure } = stores();

    await secure.set('taskora.token', 'jeton-de-test');
    await local.write('marqueur', 'valeur');

    await expect(secure.get('taskora.token')).resolves.toBe('jeton-de-test');
    await expect(secure.get('absente')).resolves.toBeNull();
    await expect(local.read('marqueur')).resolves.toBe('valeur');
    await expect(local.read('absente')).resolves.toBeNull();
    await secure.remove('taskora.token');
    await local.destroy();
    await expect(secure.get('taskora.token')).resolves.toBeNull();
    await expect(local.read('marqueur')).resolves.toBeNull();
  });

  it('SC-MOB-014 un rechargement repart de rien', async () => {
    await stores().secure.set('taskora.token', 'jeton-de-test');

    await expect(stores().secure.get('taskora.token')).resolves.toBeNull();
  });

  it('SC-MOB-014 aucune écriture dans localStorage, sessionStorage, IndexedDB ou un cookie', async () => {
    const write = vi.spyOn(Storage.prototype, 'setItem');
    const { local, secure } = stores();

    await secure.set('taskora.token', 'jeton-de-test');
    await local.write('marqueur', 'valeur');

    expect(write).not.toHaveBeenCalled();
    expect(localStorage.length + sessionStorage.length).toBe(0);
    expect(document.cookie).toBe('');
  });

  it('SC-MOB-017 chiffrement : ni prouvé ni démenti, sans objet', async () => {
    await expect(stores().local.encryptionProof()).resolves.toBeNull();
  });

  it('SC-MOB-014 bandeau affiché dans ce mode, absent de l’application normale', async () => {
    const normal = await startApp('/connexion');
    expect(normal.query('platform-notice')).toBeNull();
    cleanDocument();
    TestBed.resetTestingModule();

    TestBed.configureTestingModule({ providers: browserProviders });
    const trial = await startApp('/connexion');

    expect(trial.text('platform-notice')).toBe(NOTICE);
  });

  it('SC-MOB-015 l’application normale n’emploie que les stockages natifs', () => {
    const tokens = (list: typeof platformProviders) =>
      list.map((p) => (p as { provide: unknown }).provide);

    expect(tokens(platformProviders)).toEqual([
      SecureStore,
      LocalStore,
      FileStore,
      DeviceEvents,
      ExternalLinks,
    ]);
    expect(tokens(browserProviders)).toEqual(
      expect.arrayContaining([SecureStore, LocalStore, FileStore, DeviceEvents, ExternalLinks]),
    );
  });
});
