import { expect, test } from '@playwright/test';

import {
  capture,
  expectLargeTargets,
  expectNothingStored,
  expectReadable,
  NAME,
  NOTICE,
  openBoards,
  signIn,
  watchPage,
} from './support';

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

  await expect(page.getByRole('heading', { name: 'Mes tableaux' })).toBeVisible();
  await page.getByRole('button', { name: 'Réglages' }).click();
  await expect(page.getByTestId('account-name')).toHaveText(NAME);
  await expect(page.getByText('Compte vérifié auprès du serveur')).toBeVisible();
  await expect(page.getByText('Jeton en mémoire seulement')).toBeVisible();
  await expect(page.getByText('Jeton présent dans le stockage sécurisé')).toHaveCount(0);
  await expect(page.getByText(NOTICE)).toBeVisible();
  expect([...origins], 'l’application n’appelle que sa propre origine').toEqual([baseURL]);
  await expectNothingStored(page);

  await page.getByRole('button', { name: 'Retour' }).click();
  await expect(page.getByTestId('boards-list')).toBeVisible();
  await page.reload();

  await expect(page.getByRole('button', { name: 'Se connecter' })).toBeVisible();
  await expect(page.getByText(NOTICE)).toBeVisible();
  await expect(page.getByTestId('account-name')).toHaveCount(0);
  await expectNothingStored(page);
});

test('SC-MOB-017 — réglages : le chiffrement est « non vérifiable ici »', async ({ page }) => {
  await page.goto('/reglages');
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

test('SC-MOB-049 — tableaux et cartes se lisent, images comprises, rien de gardé', async ({
  baseURL,
  page,
}) => {
  const watch = watchPage(page);
  await openBoards(page);

  const titles = page.getByTestId('boards-list').getByRole('heading');
  await expect(titles).toHaveText(['Chantier Horizon', 'Réunions', 'Grand tableau']);
  await expect(page.getByTestId('sync-status')).toContainText('Synchronisé aujourd’hui à');
  await expectLargeTargets(page);
  await capture(page, 'tableaux');

  await page.getByTestId('board-1').click();
  await expect(page.getByTestId('list-11')).toContainText('À faire');
  await expect(page.getByTestId('card-101')).toContainText('Électricité');
  await expect(page.getByTestId('card-101').locator('img')).toHaveJSProperty('naturalWidth', 320);
  await expectLargeTargets(page);
  await capture(page, 'tableau');

  await page.getByTestId('card-101').click();
  await expect(page.getByTestId('card-title')).toHaveText('Poser le tableau électrique');
  await expect(page.getByTestId('card-description').locator('img')).toHaveJSProperty(
    'naturalWidth',
    640,
  );
  await expect(page.getByTestId('comment-1')).toContainText('mur porteur évité');
  await expect(page.getByTestId('attachment-2')).toContainText('non disponibles ici');
  await expect(page.getByRole('button', { name: /Garder/ })).toHaveCount(0);
  await expectLargeTargets(page);
  await capture(page, 'carte');

  await page.getByTestId('open-1').click();
  await expect(page.getByTestId('image-viewer').locator('img')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByTestId('image-viewer')).toHaveCount(0);

  await expectNothingStored(page);
  expect(watch.problems).toEqual([]);
  expect([...watch.origins]).toEqual([baseURL]);
});

test('SC-MOB-044 — lien d’un commentaire : autre onglet, l’application reste en place', async ({
  context,
  page,
}) => {
  await context.route('https://exemple.test/**', (route) => route.fulfill({ body: 'dehors' }));
  await openBoards(page);
  await page.getByTestId('board-1').click();
  await page.getByTestId('card-101').click();

  const [outside] = await Promise.all([
    context.waitForEvent('page'),
    page.getByTestId('comment-2').getByRole('link').click(),
  ]);

  expect(outside.url()).toBe('https://exemple.test/plans');
  await expect(page).toHaveURL(/\/tableaux\/1\/cartes\/101$/);
});

test('SC-MOB-040 — réseau coupé : tout reste lisible, avec l’heure de synchronisation', async ({
  context,
  page,
}) => {
  await openBoards(page);
  await page.getByTestId('board-1').click();
  await page.getByTestId('card-101').click();
  await expect(page.getByTestId('card-title')).toBeVisible();
  await page.getByTestId('card-back').click();
  await expect(page.getByTestId('card-101')).toBeVisible();
  await context.setOffline(true);

  await expect(page.getByTestId('sync-status').last()).toContainText('Hors ligne');
  await page.getByTestId('card-103').click();
  await expect(page.getByTestId('card-title').last()).toContainText('Relancer le fournisseur');
  await expect(page.getByTestId('sync-status').last()).toContainText('aujourd’hui à');
  await capture(page, 'hors-ligne');
});

test('SC-MOB-051 — 2 000 cartes : défilement jusqu’au bout, peu de cartes dans la page', async ({
  page,
}) => {
  await openBoards(page);
  await page.getByTestId('board-2').click();
  const cards = page.locator('[data-card]');
  await expect(cards.first()).toContainText('Tâche 1');
  expect(await cards.count()).toBeLessThan(40);

  const column = page.getByTestId('list-scroll-21');
  // Les hauteurs se précisent en défilant : aller en bas jusqu'à ce que la dernière carte y soit.
  await expect(async () => {
    await column.evaluate((el) => el.scrollTo(0, el.scrollHeight));
    await expect(page.getByTestId('card-22000')).toBeInViewport({ timeout: 200 });
  }).toPass();
  expect(await cards.count()).toBeLessThan(40);

  await page.getByRole('searchbox').fill('tâche 1234');
  await expect(cards).toHaveCount(1);
  await expect(cards).toContainText('Tâche 1234');
});

test('SC-MOB-048 — thème sombre et gros caractères', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await openBoards(page);
  await capture(page, 'tableaux-sombre');
  await page.getByTestId('board-1').click();
  await expect(page.getByTestId('card-101')).toBeVisible();
  await capture(page, 'tableau-sombre');
  await page.getByTestId('card-101').click();
  await expect(page.getByTestId('card-title')).toBeVisible();
  await capture(page, 'carte-sombre');
  const author = page.getByTestId('comment-1').locator('.author');
  const [name, date] = [
    (await author.locator('b').boundingBox())!,
    (await author.locator('span').boundingBox())!,
  ];
  expect(date.x - (name.x + name.width), 'auteur et date séparés').toBeGreaterThanOrEqual(4);
  await expectReadable(page.getByTestId('comment-2').getByRole('link'));

  await page.addStyleTag({ content: 'html { font-size: 200% }' });
  const overflow = await page
    .locator('tk-card ion-content')
    .evaluate((el) => el.scrollWidth - el.clientWidth);
  expect(overflow, 'rien ne dépasse en largeur').toBeLessThanOrEqual(0);
});

test('SC-MOB-048 — connexion et confirmation lisibles en thème sombre', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.goto('/');
  const box = async (testId: string) => (await page.getByTestId(testId).boundingBox())!;
  const email = await box('login-email');
  expect(
    (await box('login-password')).y - (email.y + email.height),
    'champs séparés',
  ).toBeGreaterThanOrEqual(8);
  await capture(page, 'connexion-sombre');

  await openBoards(page);
  await page.getByRole('button', { name: 'Réglages' }).click();
  await page.getByTestId('account-logout').click();
  const buttons = page.locator('ion-alert button');
  await expect(buttons).toHaveText(['Annuler', 'Se déconnecter']);
  await capture(page, 'deconnexion-sombre');
  for (const button of await buttons.all()) {
    await expectReadable(button);
    await expect(button).toHaveCSS('text-transform', 'none');
  }
});
