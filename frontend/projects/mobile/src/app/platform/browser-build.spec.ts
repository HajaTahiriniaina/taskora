// Garantie de construction : les remplaçants du navigateur ne peuvent pas entrer dans un APK.
import angular from '../../../../../angular.json';
import capacitor from '../../../../../capacitor.config';
import packageJson from '../../../../../package.json';
import { listRepoFiles, readRepoFile } from '../../../testing/repo-files';
import { BROWSER_TRIAL_MARK } from './platform.browser';

interface BuildOptions {
  browser?: string;
  define?: Record<string, string>;
  fileReplacements?: { replace: string; with: string }[];
  outputPath?: string;
}

const { build, serve } = angular.projects.mobile.architect;
const options: BuildOptions = build.options;
const configurations: Record<string, BuildOptions> = build.configurations;
const SRC = 'projects/mobile/src';
const REPLACEMENT = `${SRC}/app/platform/platform.browser.ts`;

describe('Construction du mode essai navigateur', () => {
  it('SC-MOB-015 seule la configuration « browser » emploie les remplaçants', () => {
    expect(configurations['browser'].fileReplacements).toEqual([
      { replace: `${SRC}/app/platform/platform.ts`, with: REPLACEMENT },
    ]);
    expect(Object.keys(configurations).sort()).toEqual(['browser', 'development', 'production']);
    for (const other of [options, configurations['development'], configurations['production']]) {
      expect(other.fileReplacements).toBeUndefined();
      expect(JSON.stringify(other)).not.toContain('browser.');
    }
    expect(build.defaultConfiguration).toBe('production');
  });

  it('SC-MOB-015 sortie à part : jamais le dossier que Capacitor copie dans l’APK', () => {
    expect(capacitor.webDir).toBe(`${options.outputPath}/browser`);
    expect(configurations['development'].outputPath).toBeUndefined();
    expect(configurations['production'].outputPath).toBeUndefined();
    expect(configurations['browser'].outputPath).toBe('dist/mobile-navigateur');
  });

  it('SC-MOB-015 les APK sont construits en development et production, et la copie est contrôlée', () => {
    const { scripts } = packageJson;

    const check = 'node projects/mobile/scripts/verifier-webdir.mjs';
    for (const [script, configuration] of [
      ['mobile:debug', 'development'],
      ['mobile:release', 'production'],
    ] as const) {
      expect(scripts[script].split(' && ').slice(0, 3)).toEqual([
        `ng run mobile:build:${configuration}`,
        `${check} ${capacitor.webDir}`,
        'cap sync android',
      ]);
    }
    // Crochet de la CLI Capacitor, joué par `cap copy`, `cap sync` et `cap run`.
    expect(scripts['capacitor:copy:before']).toBe(check);
  });

  it('SC-MOB-014 serveur d’essai : cette seule configuration, sur localhost, port libre des autres', () => {
    expect(serve.options.buildTarget).toBe('mobile:build:browser');
    expect(serve).not.toHaveProperty('configurations');
    expect(serve.options.host).toBe('localhost');
    expect([4200, 8080, 8081]).not.toContain(serve.options.port);
    expect(serve.options.proxyConfig).toBe('projects/mobile/proxy.conf.mjs');
    expect(configurations['browser'].define).toEqual({
      TASKORA_ALLOW_CLEARTEXT: 'true',
      TASKORA_SERVER_URL: 'location.origin',
    });
  });

  it('SC-MOB-015 la marque et l’import des remplaçants n’existent qu’à cet endroit', () => {
    const sources = listRepoFiles(SRC).filter((f) => /\.(ts|html|scss)$/.test(f));
    const code = sources.filter((f) => !f.endsWith('.spec.ts'));

    expect(code).toContain(REPLACEMENT);
    expect(code.filter((f) => readRepoFile(f).includes(BROWSER_TRIAL_MARK))).toEqual([REPLACEMENT]);
    expect(code.filter((f) => readRepoFile(f).includes('platform.browser'))).toEqual([]);
  });

  it.each(['verifier-apk-release.sh', 'verifier-webdir.mjs'])(
    'SC-MOB-015 %s cherche la même marque',
    (script) => {
      expect(readRepoFile(`projects/mobile/scripts/${script}`)).toContain(
        `'${BROWSER_TRIAL_MARK}'`,
      );
    },
  );
});
