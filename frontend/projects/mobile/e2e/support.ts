import { expect, Locator, Page } from '@playwright/test';

const env = process.env;
export const EMAIL = env['TASKORA_EMAIL']!;
export const NAME = env['TASKORA_NAME']!;
export const PASSWORD = env['TASKORA_PASSWORD']!;
export const NOTICE = 'Mode essai navigateur : données non chiffrées, non conservées';

export async function signIn(page: Page) {
  await page.getByLabel('E-mail').fill(EMAIL);
  await page.getByLabel('Mot de passe').fill(PASSWORD);
  await page.getByRole('button', { name: 'Se connecter' }).click();
}

/** Rien sur le disque : aucun des stockages que le navigateur garde après la fermeture de la page. */
export async function expectNothingStored(page: Page) {
  const stored = await page.evaluate(async () => ({
    caches: await caches.keys(),
    databases: (await indexedDB.databases()).map((db) => db.name),
    local: Object.keys(localStorage),
    session: Object.keys(sessionStorage),
    workers: (await navigator.serviceWorker.getRegistrations()).length,
  }));
  const directory = await page.evaluate(async () => {
    const names: string[] = [];
    const root = await navigator.storage.getDirectory();
    for await (const name of (root as unknown as { keys(): AsyncIterable<string> }).keys()) {
      names.push(name);
    }
    return names;
  });

  expect({ ...stored, directory }).toEqual({
    caches: [],
    databases: [],
    directory: [],
    local: [],
    session: [],
    workers: 0,
  });
  expect(await page.context().cookies()).toEqual([]);
}

/** Connexion, puis attente de la première synchronisation complète. */
export async function openBoards(page: Page) {
  await page.goto('/');
  await signIn(page);
  await expect(page.getByTestId('boards-list')).toBeVisible();
  await expect(page.getByTestId('boards-list')).not.toContainText('Pas encore sur ce téléphone');
  await expect(page.getByTestId('sync-status')).toContainText('Synchronisé');
}

/** Images des écrans, jointes au compte rendu de la CI. Aucune page avec un mot de passe. */
export async function capture(page: Page, name: string) {
  // Transition d'Ionic entre deux pages.
  await page.waitForTimeout(400);
  await page.screenshot({ path: `reports/mobile-captures/navigateur-${name}.png` });
}

/** Boutons d'au moins 48 px de côté sur la page affichée. */
export async function expectLargeTargets(page: Page) {
  await page.waitForTimeout(400);
  const small = await page.locator('.ion-page:not(.ion-page-hidden) button').evaluateAll((all) =>
    all
      .map((el) => ({ box: el.getBoundingClientRect(), name: el.outerHTML.slice(0, 120) }))
      .filter(({ box }) => box.width > 0 && (box.width < 47.5 || box.height < 47.5))
      .map(({ name }) => name),
  );
  expect(small).toEqual([]);
}

/** Contraste WCAG AA entre le texte et le premier fond opaque derrière lui. */
export async function expectReadable(target: Locator) {
  const ratio = await target.evaluate((el) => {
    const channels = (css: string) => {
      const context = document.createElement('canvas').getContext('2d')!;
      context.fillStyle = css;
      context.fillRect(0, 0, 1, 1);
      return [...context.getImageData(0, 0, 1, 1).data];
    };
    const luminance = (rgb: number[]) => {
      const [r, g, b] = rgb
        .slice(0, 3)
        .map((c) => c / 255)
        .map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4));
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };
    let behind: Element | null = el;
    while (behind && channels(getComputedStyle(behind).backgroundColor)[3] < 255) {
      behind = behind.parentElement;
    }
    if (!behind) return 0;
    const [high, low] = [getComputedStyle(el).color, getComputedStyle(behind).backgroundColor]
      .map((css) => luminance(channels(css)))
      .sort((a, b) => b - a);
    return (high + 0.05) / (low + 0.05);
  });
  expect(ratio, 'contraste').toBeGreaterThanOrEqual(4.5);
}

/** Origines appelées et erreurs, dont celles de la politique de sécurité du contenu. */
export function watchPage(page: Page) {
  const watch = { origins: new Set<string>(), problems: [] as string[] };
  page.on('request', (request) => {
    if (request.url().startsWith('http')) watch.origins.add(new URL(request.url()).origin);
  });
  page.on('console', (message) => {
    if (message.type() === 'error') watch.problems.push(message.text());
  });
  page.on('pageerror', (error) => watch.problems.push(String(error)));
  return watch;
}
