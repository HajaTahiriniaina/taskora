import { expect, test } from '@playwright/test';

import { expectNothingStored, NOTICE, signIn } from './support';

// Version de production (la même configuration que l'APK release, avec une adresse de serveur),
// construite par `npm run mobile:e2e` et ouverte telle quelle dans un navigateur.
const APP = 'https://application.test';
const SERVER = 'https://taskora.test';
const DIST = 'dist/mobile-production-essai/browser';

test('SC-MOB-016 — production ouverte dans un navigateur : connexion refusée, aucun jeton gardé', async ({
  page,
}) => {
  const calls: string[] = [];
  await page.route(`${APP}/**`, (route) => {
    const { pathname } = new URL(route.request().url());
    return route.fulfill({
      path: `${DIST}/${/\.\w+$/.test(pathname) ? pathname.slice(1) : 'index.html'}`,
    });
  });
  await page.route(`${SERVER}/**`, (route) => {
    calls.push(new URL(route.request().url()).pathname);
    return route.fulfill({
      headers: { 'Access-Control-Allow-Headers': '*', 'Access-Control-Allow-Origin': APP },
      json: {
        token: 'a.b.c',
        user: { avatarColor: '#000000', email: 'a@b.test', id: 1, name: 'A' },
      },
    });
  });
  await page.goto(APP);
  await expect(page.getByRole('button', { name: 'Se connecter' })).toBeVisible();
  await expect(page.getByText(NOTICE)).toHaveCount(0);

  await signIn(page);

  await expect(page.getByTestId('login-error')).toContainText('stockage sécurisé du téléphone');
  expect(calls, 'le mot de passe n’est pas envoyé').not.toContain('/api/auth/login');
  await expectNothingStored(page);
});
