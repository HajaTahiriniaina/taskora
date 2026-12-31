import { expect, Page, test } from '@playwright/test';

import { TOKEN_KEY } from './support/session';

// Pages légales et polices hébergées (docs/specs/mise-en-production.md, lot 6).
// Ni compte ni API : ces pages ne lisent que des fichiers servis. La pile de CI n'a pas de legal.json
// (index.html en 200) ; les tests qui en dépendent le remplacent par page.route. Valeurs fictives.

const LINKS = [
  { link: 'Mentions légales', path: '/mentions-legales' },
  { link: 'Confidentialité', path: '/confidentialite' },
];

const SCREENS = ['/', '/login', '/register', '/reset-password'];

const ALL_PATHS = [...SCREENS, ...LINKS.map((l) => l.path)];

const INFO = {
  backupRetention: 'Sauvegardes : durée fictive',
  contactEmail: 'contact.tres.long.sans.aucune.coupure@sous-domaine.exemple.invalid',
  dataCountry: 'Pays fictif',
  editorAddress: '1 rue Fictive\n00000 Villefictive',
  editorName: 'Éditeur Fictif',
  hostAddress: '2 rue Inventée',
  hostContact: 'hebergeur@exemple.invalid',
  hostName: 'Hébergeur Fictif',
  legalBasis: 'Base légale fictive',
  logRetention: 'Journaux : durée fictive',
  publicationDirector: 'Direction Fictive',
  requestDelay: 'Délai fictif',
  supervisoryAuthority: 'Autorité fictive',
};

const legalNav = (page: Page) => page.getByRole('navigation', { name: 'Informations légales' });

const definitions = (page: Page) => page.getByRole('definition');

async function expectLegalPage(page: Page, link: string, path: string): Promise<void> {
  await expect(page).toHaveURL((url) => url.pathname === path);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(link);
}

for (const screen of SCREENS) {
  test(
    `SC-PROD-601 — depuis ${screen} : les deux pages légales s'ouvrent par un clic`,
    { tag: '@legal' },
    async ({ page }) => {
      for (const { link, path } of LINKS) {
        await page.goto(screen);
        await expect(legalNav(page), `liens légaux sur ${screen}`).toBeVisible();
        await legalNav(page).getByRole('link', { name: link }).click();
        await expectLegalPage(page, link, path);
      }
    },
  );
}

for (const { link, path } of LINKS) {
  test(
    `SC-PROD-601 — ${path} : ouverture directe sans session, puis retour à l'accueil`,
    { tag: '@legal' },
    async ({ page }) => {
      await page.goto(path);
      await expectLegalPage(page, link, path);
      await expect(legalNav(page)).toBeVisible();
      await page.getByRole('link', { name: 'Retour à l’accueil' }).click();
      await expect(page).toHaveURL((url) => url.pathname === '/');
    },
  );

  test(
    `SC-PROD-601 — ${path} : ouverture directe avec une session, sans redirection`,
    { tag: '@legal' },
    async ({ page }) => {
      await page.goto('/');
      // Jeton de test non expiré, à signature factice, construit dans le navigateur.
      await page.evaluate((key) => {
        const encode = (value: object) => btoa(JSON.stringify(value)).replace(/=+$/, '');
        const exp = Math.floor(Date.now() / 1000) + 3600;
        localStorage.setItem(key, [encode({ alg: 'none' }), encode({ exp }), 'factice'].join('.'));
      }, TOKEN_KEY);

      await page.goto(path);

      await expectLegalPage(page, link, path);
      expect(await page.evaluate((key) => localStorage.getItem(key) !== null, TOKEN_KEY)).toBe(
        true,
      );
    },
  );
}

test(
  'SC-PROD-602 — legal.json rempli : valeurs affichées, retours à la ligne conservés',
  { tag: '@legal' },
  async ({ page }) => {
    await page.route('**/legal.json', (route) => route.fulfill({ json: INFO }));

    await page.goto('/mentions-legales');
    await expect(definitions(page)).toHaveText([
      INFO.editorName,
      /1 rue Fictive\s+00000 Villefictive/,
      INFO.contactEmail,
      INFO.publicationDirector,
      INFO.hostName,
      INFO.hostAddress,
      INFO.hostContact,
    ]);
    await expect(definitions(page).nth(1)).toHaveCSS('white-space', 'pre-line');

    await page.goto('/confidentialite');
    for (const value of [
      INFO.editorName,
      INFO.contactEmail,
      INFO.hostName,
      INFO.logRetention,
      INFO.backupRetention,
      INFO.legalBasis,
      INFO.supervisoryAuthority,
      INFO.dataCountry,
      INFO.requestDelay,
    ]) {
      await expect(definitions(page).filter({ hasText: value })).toBeVisible();
    }
    // Fichier complet : plus aucune valeur à compléter.
    await expect(definitions(page).filter({ hasText: 'À compléter' })).toHaveCount(0);
  },
);

test(
  'SC-PROD-602 — legal.json absent (index.html en 200) : « À compléter » partout',
  { tag: '@legal' },
  async ({ page }) => {
    await page.route('**/legal.json', (route) =>
      route.fulfill({
        body: '<!doctype html><html><body></body></html>',
        contentType: 'text/html',
      }),
    );

    await page.goto('/mentions-legales');
    await expect(definitions(page)).toHaveText(Array<string>(7).fill('À compléter'));

    await page.goto('/confidentialite');
    await expect(page.getByRole('heading', { level: 1 })).toHaveText('Confidentialité');
    // Les quatre premières définitions sont celles du responsable des données.
    for (const index of [0, 1, 2, 3]) {
      await expect(definitions(page).nth(index)).toHaveText('À compléter');
    }
    // Avec les durées de conservation (2) et les droits (4).
    await expect(definitions(page).filter({ hasText: 'À compléter' })).toHaveCount(10);
  },
);

test(
  'SC-PROD-602 — éditeur non professionnel sans adresse : « Non publiée » sur les deux pages',
  { tag: '@legal' },
  async ({ page }) => {
    await page.route('**/legal.json', (route) =>
      route.fulfill({ json: { ...INFO, editorAddress: undefined, nonProfessionalEditor: true } }),
    );

    for (const { path } of LINKS) {
      await page.goto(path);
      await expect(definitions(page).nth(1)).toHaveText('Non publiée (éditeur non professionnel)');
      await expect(definitions(page).filter({ hasText: 'À compléter' })).toHaveCount(0);
    }
  },
);

for (const { link, path } of LINKS) {
  test(
    `SC-PROD-601 — ${path} à 320 px : aucun défilement horizontal`,
    { tag: '@legal' },
    async ({ page }) => {
      await page.route('**/legal.json', (route) => route.fulfill({ json: INFO }));
      await page.setViewportSize({ height: 640, width: 320 });
      await page.goto(path);
      await expectLegalPage(page, link, path);
      await expect(definitions(page).filter({ hasText: INFO.editorName })).toBeVisible();

      const width = await page.evaluate(() => document.documentElement.scrollWidth);
      expect(width).toBeLessThanOrEqual(320);
    },
  );
}

for (const path of ALL_PATHS) {
  test(
    `SC-PROD-604 — ${path} : aucune requête ni <link> vers un hôte tiers, polices servies par l'application`,
    { tag: '@legal' },
    async ({ baseURL, context, page }) => {
      const origin = new URL(baseURL ?? '').origin;
      const foreign = (url: string) =>
        !/^(data|blob):/.test(url) && new URL(url, origin).origin !== origin;
      const thirdParty: string[] = [];
      const fonts: { status: number; url: string }[] = [];
      context.on('request', (request) => {
        if (foreign(request.url())) thirdParty.push(request.url());
      });
      context.on('response', (response) => {
        if (response.request().resourceType() === 'font') {
          fonts.push({ status: response.status(), url: response.url() });
        }
      });
      // Rien ne sort de la machine de test : la requête tierce est notée puis coupée.
      await context.route(
        (url) => url.protocol.startsWith('http') && url.origin !== origin,
        (route) => route.abort(),
      );

      await page.goto(path);
      expect(thirdParty, 'requêtes vers un hôte tiers').toEqual([]);
      await page.evaluate(() => document.fonts.ready);
      for (const family of ['Inter', 'Plus Jakarta Sans']) {
        await expect
          .poll(
            () =>
              page.evaluate(
                (name) =>
                  Array.from(document.fonts).some(
                    (face) => face.family.replace(/["']/g, '') === name && face.status === 'loaded',
                  ),
                family,
              ),
            { message: `police « ${family} » chargée` },
          )
          .toBe(true);
      }

      expect(thirdParty, 'requêtes vers un hôte tiers').toEqual([]);
      expect(fonts.length, 'fichiers de police reçus').toBeGreaterThan(0);
      expect(fonts.filter((f) => foreign(f.url) || f.status >= 400)).toEqual([]);

      const html = await (await context.request.get(path)).text();
      const links = Array.from(html.matchAll(/<link\b[^>]*?\bhref\s*=\s*["']?([^"'\s>]+)/gi));
      expect(
        links.map((m) => m[1]).filter((href) => /^(https?:)?\/\//i.test(href) && foreign(href)),
        '<link> tiers dans le HTML servi',
      ).toEqual([]);
    },
  );
}

for (const [file, author] of [
  ['inter-OFL.txt', 'The Inter Project Authors'],
  ['plus-jakarta-sans-OFL.txt', 'The Plus Jakarta Sans Project Authors'],
]) {
  test(
    `SC-PROD-604 — /licenses/${file} : licence OFL publiée en texte`,
    { tag: '@legal' },
    async ({ request }) => {
      const response = await request.get(`/licenses/${file}`);

      expect(response.status()).toBe(200);
      expect(response.headers()['content-type']).toContain('text/plain');
      const body = await response.text();
      expect(body).toContain('SIL OPEN FONT LICENSE');
      expect(body).toContain(author);
    },
  );
}
