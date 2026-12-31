import { expect, test } from '@playwright/test';

test.describe('Service jamais référencé', () => {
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
