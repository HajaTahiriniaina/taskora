import config from '../../../../capacitor.config';

describe('Configuration Capacitor', () => {
  it('SC-MOB-008 identifiant com.taskora.app', () => {
    expect(config.appId).toBe('com.taskora.app');
  });

  it('SC-MOB-008 aucune journalisation des appels de plugins', () => {
    expect(config.loggingBehavior).toBe('none');
    expect(config.android?.loggingBehavior ?? 'none').toBe('none');
  });

  it('SC-MOB-008 ni contenu mixte, ni HTTP en clair, ni débogage de la webview', () => {
    expect(JSON.stringify(config)).not.toMatch(/allowMixedContent|cleartext/i);
    expect(config.android?.webContentsDebuggingEnabled).not.toBe(true);
    expect(config.server?.url).toBeUndefined();
  });

  it('SC-MOB-048 barres système accordées au thème clair ou sombre du téléphone', () => {
    expect(config.plugins?.['SystemBars']).toEqual({ style: 'DEFAULT' });
  });
});
