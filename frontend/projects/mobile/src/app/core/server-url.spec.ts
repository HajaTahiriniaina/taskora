import { resolveServerUrl } from './server-url';

describe('Adresse du serveur', () => {
  it.each([
    ['https://taskora.exemple.fr', 'https://taskora.exemple.fr'],
    ['https://taskora.exemple.fr/', 'https://taskora.exemple.fr'],
    ['https://taskora.exemple.fr:8443', 'https://taskora.exemple.fr:8443'],
  ])('SC-MOB-005 https accepté, barre finale retirée : %s', (raw, expected) => {
    expect(resolveServerUrl(raw, false)).toBe(expected);
    expect(resolveServerUrl(raw, true)).toBe(expected);
  });

  it.each(['http://localhost:8080', 'http://localhost:8080/', 'http://localhost'])(
    'SC-MOB-008 http vers localhost seulement si le clair est autorisé : %s',
    (raw) => {
      expect(resolveServerUrl(raw, true)).toBe(raw.replace(/\/$/, ''));
      expect(resolveServerUrl(raw, false)).toBeNull();
    },
  );

  it.each([
    'http://taskora.exemple.fr',
    'http://localhost.exemple.com',
    'http://exemple-localhost',
    'http://127.0.0.1:8080',
    'http://10.0.2.2:8080',
    'http://192.168.1.10:8080',
    'http://localhost@exemple.com',
  ])('SC-MOB-008 http refusé hors hôte exactement localhost : %s', (raw) => {
    expect(resolveServerUrl(raw, true)).toBeNull();
  });

  it.each([
    '',
    '   ',
    'taskora',
    '//taskora.exemple.fr',
    '/api',
    'ftp://taskora.exemple.fr',
    'javascript:alert(1)',
    'https://',
  ])('SC-MOB-006 adresse vide ou invalide : « %s » donne null', (raw) => {
    expect(resolveServerUrl(raw, true)).toBeNull();
  });

  it.each([
    'https://camille:secret@taskora.exemple.fr',
    'https://camille@taskora.exemple.fr',
    'http://camille:secret@localhost:8080',
  ])('SC-MOB-005 identifiants dans l’adresse refusés : %s', (raw) => {
    expect(resolveServerUrl(raw, true)).toBeNull();
  });
});
