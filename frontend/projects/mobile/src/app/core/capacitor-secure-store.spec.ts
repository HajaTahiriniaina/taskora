import { TestBed } from '@angular/core/testing';

import { CapacitorSecureStore, SECURE_STORAGE_PLUGIN } from './capacitor-secure-store';

describe('CapacitorSecureStore', () => {
  const items = new Map<string, string>();
  const plugin = {
    getItem: vi.fn(async (key: string) => items.get(key) ?? null),
    removeItem: vi.fn(async (key: string) => void items.delete(key)),
    setItem: vi.fn(async (key: string, value: string) => void items.set(key, value)),
  };

  function create() {
    TestBed.configureTestingModule({
      providers: [CapacitorSecureStore, { provide: SECURE_STORAGE_PLUGIN, useValue: plugin }],
    });
    return TestBed.inject(CapacitorSecureStore);
  }

  beforeEach(() => {
    items.clear();
    vi.clearAllMocks();
  });

  it('SC-MOB-005 écrit, relit et retrouve la valeur après redémarrage', async () => {
    await create().set('taskora.token', 'jeton-de-test');
    TestBed.resetTestingModule();

    await expect(create().get('taskora.token')).resolves.toBe('jeton-de-test');
  });

  it('SC-MOB-005 une clé absente donne null', async () => {
    await expect(create().get('taskora.token')).resolves.toBeNull();
  });

  it('SC-MOB-009 remove efface la valeur, sans erreur si elle n’existe pas', async () => {
    const store = create();
    await store.set('taskora.token', 'jeton-de-test');

    await store.remove('taskora.token');
    await expect(store.remove('taskora.token')).resolves.toBeUndefined();

    expect(items.size).toBe(0);
  });

  it('SC-MOB-005 une panne du stockage sécurisé est remontée, sans repli ailleurs', async () => {
    plugin.setItem.mockRejectedValueOnce(new Error('osError'));
    const web = vi.spyOn(Storage.prototype, 'setItem');

    await expect(create().set('taskora.token', 'jeton-de-test')).rejects.toThrow();

    expect(web).not.toHaveBeenCalled();
    web.mockRestore();
  });
});
