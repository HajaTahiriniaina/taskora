import { expect, Page, test } from '@playwright/test';

import { randomPassword } from './support/accounts';
import { inviteToken } from './support/invite-token';
import { TOKEN_KEY, USER_KEY } from './support/session';

// Mode invitation (mise-en-production.md, lot 1). Toute l'API est simulée par page.route : ces tests
// ne demandent que les fichiers de l'application, sans pile.

const EMAIL = 'invitee-sc-prod@example.com';
const REFUSED =
  "L'inscription se fait sur invitation. Demandez un nouveau lien à la personne qui vous a invité.";
const EXPIRED = "Ce lien n'est plus valable. Demandez-en un nouveau.";
const ON_INVITATION = 'L’inscription se fait sur invitation.';

interface Recorded {
  register: Record<string, unknown>[];
  reset: Record<string, unknown>[];
}

/** API simulée : configuration « invitation », inscription refusée, mot de passe changé une fois. */
async function mockApi(page: Page): Promise<Recorded> {
  const recorded: Recorded = { register: [], reset: [] };
  await page.route('**/api/**', (route) => route.fulfill({ json: { error: 'x' }, status: 404 }));
  await page.route('**/api/auth/config', (route) =>
    route.fulfill({ json: { registration: 'invitation' } }),
  );
  await page.route('**/api/auth/register', (route) => {
    recorded.register.push(route.request().postDataJSON() as Record<string, unknown>);
    return route.fulfill({ json: { error: REFUSED }, status: 403 });
  });
  await page.route('**/api/auth/password-reset', (route) => {
    recorded.reset.push(route.request().postDataJSON() as Record<string, unknown>);
    return recorded.reset.length === 1
      ? route.fulfill({ json: { error: EXPIRED }, status: 400 })
      : route.fulfill({ status: 204 });
  });
  return recorded;
}

/** Vrai si la valeur est dans localStorage, sessionStorage ou les cookies. */
function isPersisted(page: Page, value: string): Promise<boolean> {
  return page.evaluate(
    (needle) =>
      JSON.stringify([{ ...localStorage }, { ...sessionStorage }, document.cookie]).includes(
        needle,
      ),
    value,
  );
}

async function submitRegistration(page: Page, email?: string): Promise<void> {
  await page.getByLabel('Nom complet').fill('E2E Invitée');
  if (email) await page.getByLabel('Adresse e-mail').fill(email);
  await page.getByLabel('Mot de passe', { exact: true }).fill(randomPassword());
  await page.getByRole('button', { name: 'Créer mon compte' }).click();
}

test(
  'SC-PROD-109 — mode invitation : accueil, connexion et /register sans lien d’inscription, invitation expliquée',
  { tag: '@identity' },
  async ({ page }) => {
    await mockApi(page);

    for (const path of ['/', '/login']) {
      await page.goto(path);
      await expect(page.getByText(ON_INVITATION)).toBeVisible();
      await expect(page.locator('a[href="/register"]')).toHaveCount(0);
    }
    await page.goto('/register');
    await expect(page.getByRole('heading', { name: 'Inscription sur invitation' })).toBeVisible();
    await expect(page.getByLabel('Nom complet')).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Se connecter' })).toBeVisible();
  },
);

test(
  'SC-PROD-110 — lien valide : e-mail verrouillé, jeton absent de l’adresse, de l’historique et du stockage',
  { tag: '@identity' },
  async ({ page }) => {
    const recorded = await mockApi(page);
    const token = await inviteToken(EMAIL);
    await page.goto('/login');
    const entries = await page.evaluate(() => history.length);
    await page.goto(`/register#invite=${token}`);

    const email = page.getByLabel('Adresse e-mail');
    await expect(email).toHaveValue(EMAIL);
    await expect(email).not.toBeEditable();
    await expect(email).toBeEnabled();
    await expect(email).toHaveAccessibleDescription('Adresse fixée par l’invitation.');
    await expect(page).toHaveURL(/\/register$/);
    expect(await page.evaluate(() => history.length), 'aucune entrée ajoutée').toBe(entries + 1);

    await submitRegistration(page);
    await expect(page.getByRole('alert')).toHaveText(REFUSED);
    expect(recorded.register.map((b) => b['inviteToken'])).toEqual([token]);
    expect(await isPersisted(page, token)).toBe(false);

    await page.goBack();
    await expect(page).toHaveURL(/\/login$/);
    await page.goForward();
    await expect(page).toHaveURL(/\/register$/);
  },
);

test(
  'SC-PROD-110 — jeton refusé (403) : message du serveur, focus au mot de passe',
  { tag: '@identity' },
  async ({ page }) => {
    await mockApi(page);
    await page.goto(`/register#invite=${await inviteToken(EMAIL, { x: 1 })}`);

    await submitRegistration(page);

    await expect(page.getByRole('alert')).toHaveText(REFUSED);
    await expect(page.getByLabel('Mot de passe', { exact: true })).toBeFocused();
    await expect(page).toHaveURL(/\/register$/);
  },
);

test(
  'SC-PROD-110 — jeton illisible : e-mail libre, jeton envoyé, message du serveur',
  { tag: '@identity' },
  async ({ page }) => {
    const recorded = await mockApi(page);
    await page.goto('/register#invite=jeton-sans-point');

    await expect(page.getByLabel('Adresse e-mail')).toBeEditable();
    await expect(page.getByLabel('Adresse e-mail')).toHaveValue('');
    await expect(page).toHaveURL(/\/register$/);
    await submitRegistration(page, EMAIL);

    await expect(page.getByRole('alert')).toHaveText(REFUSED);
    expect(recorded.register.map((b) => b['inviteToken'])).toEqual(['jeton-sans-point']);
  },
);

test(
  'SC-PROD-110 — visiteur connecté : « Vous êtes déjà connecté », session conservée',
  { tag: '@identity' },
  async ({ page }) => {
    const recorded = await mockApi(page);
    const session = {
      token: `h.${btoa(JSON.stringify({ exp: 4102444800 }))}.s`,
      user: JSON.stringify({
        avatarColor: '#6366f1',
        email: 'connecte@example.com',
        id: 3,
        name: 'Alex',
      }),
    };
    await page.goto('/login');
    await page.evaluate(
      ([tokenKey, userKey, token, user]) => {
        localStorage.setItem(tokenKey, token);
        localStorage.setItem(userKey, user);
      },
      [TOKEN_KEY, USER_KEY, session.token, session.user],
    );
    const token = await inviteToken(EMAIL);
    await page.goto(`/register#invite=${token}`);

    await expect(page.getByRole('heading', { name: 'Vous êtes déjà connecté' })).toBeVisible();
    await expect(page.getByText('connecte@example.com')).toBeVisible();
    await expect(page.getByText(EMAIL)).toBeVisible();
    await expect(page.getByRole('link', { name: 'Aller à mes tableaux' })).toBeVisible();
    await expect(page).toHaveURL(/\/register$/);
    expect(recorded.register).toEqual([]);
    expect(await isPersisted(page, token)).toBe(false);
    const stored = await page.evaluate(
      ([tokenKey, userKey]) => [localStorage.getItem(tokenKey), localStorage.getItem(userKey)],
      [TOKEN_KEY, USER_KEY],
    );
    expect(stored[0] === session.token && stored[1] === session.user, 'session intacte').toBe(true);
  },
);

test(
  'SC-PROD-108 (front) — mot de passe perdu : refus puis changement, retour à la connexion',
  { tag: '@identity' },
  async ({ page }) => {
    const recorded = await mockApi(page);
    const token = 'jeton-factice.signature-factice';
    await page.goto(`/reset-password#token=${token}`);
    await expect(page.getByRole('heading', { name: 'Nouveau mot de passe' })).toBeVisible();
    await expect(page).toHaveURL(/\/reset-password$/);

    const field = page.getByLabel('Nouveau mot de passe', { exact: true });
    const submit = page.getByRole('button', { name: 'Changer le mot de passe' });
    await field.fill(randomPassword());
    await submit.click();
    await expect(page.getByRole('alert')).toHaveText(EXPIRED);
    await expect(field).toBeFocused();
    await submit.click();

    await expect(page).toHaveURL(/\/login$/);
    await expect(page.getByText('Mot de passe changé.')).toBeVisible();
    expect(recorded.reset.map((b) => b['token'])).toEqual([token, token]);
    expect(await isPersisted(page, token)).toBe(false);
  },
);
