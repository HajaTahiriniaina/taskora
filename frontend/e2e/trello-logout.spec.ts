import { expect, Page, test } from '@playwright/test';

import { createBoardAccount } from './support/boards';
import { filePayload } from './support/cards';
import { loginViaUi } from './support/session';

// Accès Trello et déconnexion (docs/specs/trello-import.md, SC-IMPORT-067). Les deux routes d'import
// sont simulées : seule la mémoire de l'onglet est vérifiée.

const KEY = '0123456789abcdef0123456789abcdef';
const REFUSED = "Ce fichier n'est pas un export JSON de tableau Trello.";

async function openImport(page: Page) {
  await page.getByRole('button', { name: 'Importer depuis Trello' }).click();
  const dialog = page.getByRole('dialog', { name: 'Importer un tableau Trello' });
  await expect(dialog).toBeVisible();
  return { dialog, key: dialog.getByPlaceholder('Clé d’API (32 caractères)') };
}

test(
  'SC-IMPORT-067 — la clé Trello donnée dans l’onglet est oubliée à la déconnexion',
  { tag: '@board' },
  async ({ page, request }) => {
    const alice = await createBoardAccount(request, 'SC-IMPORT-067', 'Alice');
    await page.route('**/api/import/trello/check', (route) =>
      route.fulfill({ json: { fullName: 'Compte simulé', username: 'simule' } }),
    );
    await page.route('**/api/import/trello', (route) =>
      route.fulfill({ json: { error: REFUSED }, status: 400 }),
    );
    await loginViaUi(page, alice.email, alice.password);

    const first = await openImport(page);
    await first.key.fill(KEY);
    await first.dialog.getByPlaceholder('Jeton (ATTA…)').fill('jetonFactice'.repeat(6));
    await first.dialog
      .locator('input[type=file]')
      .setInputFiles(
        filePayload({ base64: 'e30=', mimeType: 'application/json', name: 'export.json' }),
      );
    await first.dialog.getByRole('button', { exact: true, name: 'Importer' }).click();
    await expect(first.dialog.getByTestId('import-error')).toHaveText(REFUSED);
    await first.dialog.getByRole('button', { name: 'Annuler' }).click();

    // Témoin : dans la même session, l'onglet se souvient de la clé.
    const again = await openImport(page);
    await expect(again.key).toHaveValue(KEY);
    await again.dialog.getByRole('button', { name: 'Annuler' }).click();

    await page.getByRole('button', { name: 'Menu utilisateur' }).click();
    await page.getByRole('button', { name: 'Déconnexion' }).click();
    await expect(page).toHaveURL(/\/login$/);

    // Reconnexion sans recharger la page : la mémoire de l'onglet est la même.
    await page.getByLabel('Adresse e-mail').fill(alice.email);
    await page.getByLabel('Mot de passe', { exact: true }).fill(alice.password);
    await page.getByRole('button', { name: 'Se connecter' }).click();
    await expect(page).toHaveURL(/\/boards$/);
    const after = await openImport(page);
    await expect(after.key).toHaveValue('');
  },
);
