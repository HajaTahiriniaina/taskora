import { expect, test } from '@playwright/test';

// SC-PROD-211 et 212 : service jamais référencé, adresse inconnue annoncée au lieu d'une redirection muette.

test.describe('Adresse inconnue et robots', () => {
  test('SC-PROD-212 — adresse inconnue : page « introuvable » en français, puis accueil', async ({
    page,
  }) => {
    for (const path of ['/adresse/inconnue', '/boards/1/inconnu']) {
      await page.goto(path);
      await expect(page.getByRole('heading', { level: 1, name: 'Page introuvable' })).toBeVisible();
      expect(new URL(page.url()).pathname).toBe(path);
    }

    await page.getByRole('link', { name: 'Retour à l’accueil' }).click();
    await expect.poll(() => new URL(page.url()).pathname).toBe('/');
    await expect(page.getByRole('heading', { name: 'Page introuvable' })).toHaveCount(0);
  });

  test('SC-PROD-211 — robots.txt interdit tout, l’application demande à ne pas être référencée', async ({
    request,
  }) => {
    const robots = await request.get('/robots.txt');
    expect(robots.status()).toBe(200);
    expect(robots.headers()['content-type']).toContain('text/plain');
    expect(await robots.text()).toMatch(/^User-agent: \*\nDisallow: \/$/m);
    for (const path of ['/', '/robots.txt', '/manifest.webmanifest']) {
      const headers = (await request.get(path)).headers();
      expect(headers['x-robots-tag'], path).toBe('noindex, nofollow');
    }
  });
});
