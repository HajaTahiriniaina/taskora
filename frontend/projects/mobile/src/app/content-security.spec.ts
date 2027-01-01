// Politique de sécurité de la page et thème : lus dans les fichiers livrés.
import { readRepoFile } from '../../testing/repo-files';
import { connectPolicy } from './core/content-security';

const html = readRepoFile('projects/mobile/src/index.html');
const policy = /http-equiv="Content-Security-Policy"\s+content="([^"]+)"/.exec(html)?.[1] ?? '';
const directive = (name: string) =>
  policy
    .split(';')
    .map((part) => part.trim().split(/\s+/))
    .find(([key]) => key === name)
    ?.slice(1);

describe('Politique de sécurité du contenu', () => {
  it('SC-MOB-044 aucun script hors de l’application, ni en ligne, ni évalué', () => {
    expect(directive('default-src')).toEqual(["'self'"]);
    expect(directive('script-src')).toEqual(["'self'"]);
    expect(directive('object-src')).toEqual(["'none'"]);
    expect(directive('frame-src')).toEqual(["'none'"]);
    expect(directive('form-action')).toEqual(["'none'"]);
    expect(directive('base-uri')).toEqual(["'self'"]);
  });

  it('SC-MOB-044 images et polices : seulement celles de l’application et du téléphone', () => {
    expect(directive('img-src')).toEqual(["'self'", 'data:', 'blob:']);
    expect(directive('font-src') ?? directive('default-src')).toEqual(["'self'"]);
  });

  it('SC-MOB-008 aucune adresse locale en clair précise dans la page livrée', () => {
    expect(html).not.toContain('http://localhost:8080');
  });

  it('SC-MOB-044 au démarrage, réseau limité au seul serveur configuré', () => {
    expect(connectPolicy('https://taskora.test')).toBe("connect-src 'self' https://taskora.test");
    expect(connectPolicy('https://taskora.test/chemin')).toBe(
      "connect-src 'self' https://taskora.test",
    );
    expect(connectPolicy(null)).toBe("connect-src 'self'");
  });
});

describe('Thème', () => {
  const scss = readRepoFile('projects/mobile/src/theme.scss');
  const [light, dark] = scss.split('prefers-color-scheme: dark');

  const color = (source: string, name: string) => {
    const hex = new RegExp(`--${name}: #([0-9a-f]{6});`).exec(source)?.[1];
    expect(hex, name).toBeDefined();
    return [0, 2, 4].map((i) => parseInt(hex!.slice(i, i + 2), 16) / 255);
  };
  const luminance = (rgb: number[]) => {
    const [r, g, b] = rgb.map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  };
  const contrast = (a: number[], b: number[]) => {
    const [high, low] = [luminance(a), luminance(b)].sort((x, y) => y - x);
    return (high + 0.05) / (low + 0.05);
  };

  it.each([
    ['clair', light],
    ['sombre', dark],
  ])('SC-MOB-048 thème %s : textes lisibles (WCAG AA) sur chaque fond', (_, source) => {
    for (const background of ['bg', 'surface', 'surface-2', 'surface-3']) {
      for (const text of ['text', 'text-2', 'text-3', 'link', 'danger-text', 'success-text']) {
        expect(
          contrast(color(source, text), color(source, background)),
          `${text} sur ${background}`,
        ).toBeGreaterThanOrEqual(4.5);
      }
    }
    expect(contrast(color(source, 'on-button'), color(source, 'button'))).toBeGreaterThanOrEqual(
      4.5,
    );
  });

  it('SC-MOB-048 mêmes couleurs de marque et mêmes fonds de tableaux que le web', () => {
    const web = readRepoFile('src/styles.scss');
    for (const name of [
      'aurora',
      'sunset',
      'ocean',
      'forest',
      'midnight',
      'peach',
      'lagoon',
      'berry',
      'graphite',
      'sand',
    ]) {
      const rule = new RegExp(`\\.bg-${name} \\{[^}]+\\}`);
      expect(rule.exec(readRepoFile('projects/mobile/src/board-backgrounds.scss'))?.[0]).toBe(
        rule.exec(web)?.[0],
      );
    }
    expect(light).toContain('--primary: #6366f1;');
  });
});
