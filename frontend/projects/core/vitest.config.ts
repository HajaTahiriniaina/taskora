// Configuration Vitest de la bibliothèque partagée, chargée par la cible `test` du projet `core`
// (runnerConfig). Les rapports sont distincts de ceux du web et du mobile.
import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    coverage: {
      provider: 'v8',
      reportOnFailure: true,
      reportsDirectory: 'reports/core-coverage',
    },
    environment: 'jsdom',
  },
});
