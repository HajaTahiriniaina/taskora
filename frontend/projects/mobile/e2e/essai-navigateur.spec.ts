import { expect, test } from '@playwright/test';

import { expectNothingStored, NAME, NOTICE, signIn } from './support';

test('SC-MOB-014 — connexion à travers le proxy, bandeau, rechargement = déconnecté, rien de gardé', async ({
  baseURL,
  page,
}) => {
  const origins = new Set<string>();
  page.on('request', (request) => {
    if (request.url().startsWith('http')) origins.add(new URL(request.url()).origin);
  });
  await page.goto('/');
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expectNothingStored(page);

  await signIn(page);

  await expect(page.getByTestId('account-name')).toHaveText(NAME);
  await expect(page.getByText('Compte vérifié auprès du serveur')).toBeVisible();
  await expect(page.getByText('Jeton en mémoire seulement')).toBeVisible();
  await expect(page.getByText('Jeton présent dans le stockage sécurisé')).toHaveCount(0);
  await expect(page.getByText(NOTICE)).toBeVisible();
  expect([...origins], 'l’application n’appelle que sa propre origine').toEqual([baseURL]);
  await expectNothingStored(page);

  await page.reload();

  await expect(page.getByRole('button', { name: 'Se connecter' })).toBeVisible();
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expect(page.getByTestId('account-name')).toHaveCount(0);
  await expectNothingStored(page);
});

test('SC-MOB-017 — page de contrôle : le chiffrement est « non vérifiable ici »', async ({
  page,
}) => {
  await page.goto('/controle');
  await page.getByRole('button', { name: 'Écrire et relire' }).click();

  await expect(page.getByTestId('control-value')).toHaveText(/^Valeur retrouvée : TK-/);
  await expect(page.getByTestId('control-header')).toHaveText(
    'Fichier sans en-tête SQLite en clair : non vérifiable ici',
  );
  await expect(page.getByTestId('control-key')).toHaveText(
    'Ouverture refusée sans la clé : non vérifiable ici',
  );
  await expect(page.getByTestId('control-server')).toHaveText('Serveur : joignable');
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expectNothingStored(page);
});
