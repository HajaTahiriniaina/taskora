import { defineConfig, devices } from '@playwright/test';

// Mode essai navigateur (SC-MOB-014, 016 et 017) : application servie par `npm run mobile:serve`, serveur
// factice de la CI derrière le proxy de développement. Jamais la pile locale : les deux adresses sont
// fixées ici. Avant de lancer : `npm run mobile:e2e` construit la version de production à contrôler.
const env = process.env;
env['TASKORA_EMAIL'] ??= 'essai-navigateur@exemple.test';
env['TASKORA_NAME'] ??= 'Camille Essai';
env['TASKORA_PASSWORD'] ??= `essai-${crypto.randomUUID()}`;
const APP = 8119;
const SERVER = 18080;

export default defineConfig({
  forbidOnly: !!env['CI'],
  outputDir: '../../reports/mobile-e2e-artifacts',
  projects: [{ name: 'chromium', use: { ...devices['Pixel 7'] } }],
  reporter: [['list'], ['junit', { outputFile: '../../reports/mobile-e2e-junit.xml' }]],
  retries: 0,
  testDir: 'e2e',
  use: {
    baseURL: `http://localhost:${APP}`,
    locale: 'fr-FR',
    // Ni trace ni vidéo : elles contiendraient le mot de passe et le jeton.
    screenshot: 'only-on-failure',
    trace: 'off',
    video: 'off',
  },
  webServer: [
    {
      command: 'node ../../../.github/mobile/serveur-factice.mjs',
      env: { PORT: String(SERVER) },
      reuseExistingServer: false,
      url: `http://127.0.0.1:${SERVER}/api/health`,
    },
    {
      command: `npm --prefix ../.. run mobile:serve -- --port=${APP}`,
      env: { TASKORA_PROXY: `http://127.0.0.1:${SERVER}` },
      reuseExistingServer: false,
      timeout: 120_000,
      url: `http://localhost:${APP}/`,
    },
  ],
  workers: 1,
});
