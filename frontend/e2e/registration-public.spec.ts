import { expect, test } from '@playwright/test';

import { randomPassword, uniqueEmail } from './support/accounts';
import { hasStoredToken } from './support/session';

// Inscription ouverte sur la pile normale (mise-en-production.md, lot 1) : rien n'est simulé, et le
// test ne dépend d'aucun secret d'invitation.

test(
  'SC-PROD-109 — inscription publique : liens « Créer un compte » présents, puis inscription par l’écran',
  { tag: '@identity' },
  async ({ page, request }) => {
    const config = await request.get('/api/auth/config');
    expect(config.status(), 'GET /api/auth/config sans authentification').toBe(200);
    expect(await config.json()).toEqual({ registration: 'public' });

    await page.goto('/');
    for (const name of ['Commencer gratuitement', 'Créer mon espace', 'Démarrer avec Taskora']) {
      await expect(page.getByRole('link', { name })).toBeVisible();
    }
    await page.goto('/login');
    await expect(
      page.getByText('Mot de passe oublié ? Demandez un lien à l’administrateur.'),
    ).toBeVisible();
    await page.getByRole('link', { name: 'Créer un compte' }).click();

    await expect(page).toHaveURL(/\/register$/);
    await page.getByLabel('Nom complet').fill('E2E SC-PROD-109');
    await page.getByLabel('Adresse e-mail').fill(uniqueEmail('SC-PROD-109'));
    await page.getByLabel('Mot de passe', { exact: true }).fill(randomPassword());
    await page.getByRole('button', { name: 'Créer mon compte' }).click();

    await expect(page).toHaveURL(/\/boards$/);
    expect(await hasStoredToken(page), 'session ouverte').toBe(true);
  },
);
