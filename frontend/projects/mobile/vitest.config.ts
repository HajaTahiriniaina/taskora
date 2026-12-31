// Configuration Vitest de l'application mobile, chargée par la cible `test-mobile` (runnerConfig).
// Les rapports sont distincts de ceux du web.
import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    coverage: {
      provider: 'v8',
      reportOnFailure: true,
      reportsDirectory: 'reports/mobile-coverage',
    },
    environment: 'jsdom',
    // Ionic publie des imports de dossiers que Node ne résout pas : Vite doit les transformer.
    server: { deps: { inline: [/@ionic\//, /ionicons/, /@stencil\//] } },
  },
});
