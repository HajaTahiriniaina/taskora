// Application construite pour le téléphone (development ou production) mais ouverte dans un navigateur.
import { TestBed } from '@angular/core/testing';

import { PASSWORD, SERVER, USER } from '../../../testing/fakes';
import { cleanDocument, startApp } from '../../../testing/harness';
import { CapacitorSecureStore } from './capacitor-secure-store';
import { SecureStorageUnavailableError } from './secure-store';

describe('Stockage sécurisé hors du téléphone', () => {
  afterEach(() => {
    cleanDocument();
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it('SC-MOB-016 refuse d’écrire, de lire et d’effacer, au lieu de retomber sur localStorage', async () => {
    const write = vi.spyOn(Storage.prototype, 'setItem');
    const store = TestBed.inject(CapacitorSecureStore);

    for (const attempt of [
      () => store.set('taskora.token', 'jeton-de-test'),
      () => store.get('taskora.token'),
      () => store.remove('taskora.token'),
    ]) {
      await expect(attempt()).rejects.toBeInstanceOf(SecureStorageUnavailableError);
    }
    expect(write).not.toHaveBeenCalled();
    expect(localStorage.length).toBe(0);
  });

  it('SC-MOB-016 connexion refusée avant d’envoyer le mot de passe, avec la raison', async () => {
    const app = await startApp('/connexion');
    const native = TestBed.inject(CapacitorSecureStore);
    vi.spyOn(app.secure, 'get').mockImplementation((key) => native.get(key));

    await app.fill('login-email', USER.email);
    await app.fill('login-password', PASSWORD);
    await app.click('login-submit');

    await app.waitFor(() =>
      expect(app.text('login-error')).toContain('stockage sécurisé du téléphone'),
    );
    app.http.expectNone(`${SERVER}/api/auth/login`);
    expect(app.router.url).toBe('/connexion');
  });
});
