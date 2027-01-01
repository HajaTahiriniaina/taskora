import { expect, Page } from '@playwright/test';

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
