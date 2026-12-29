import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';

import { authInterceptor } from '../../core/auth.interceptor';
import { AuthService } from '../../core/auth.service';
import { ToastService } from '../../core/toast.service';
import { DashboardComponent } from './dashboard.component';

// Fenêtre « Importer depuis Trello » : refus de POST /api/import/trello (SC-IMPORT-003,
// docs/specs/trello-import.md : message dans la fenêtre d'import).

const IMPORT_URL = '/api/import/trello';
const CHECK_URL = '/api/import/trello/check';
const TOO_BIG = 'Fichier trop volumineux (20 Mo max).';
const INVALID_JSON = 'JSON invalide.';
const NOT_AN_EXPORT = "Ce fichier n'est pas un export JSON de tableau Trello.";
const DEFAULT_ERROR = 'Une erreur est survenue.';
const TRELLO_REFUSED =
  'Trello a refusé la clé ou le jeton (expiré ou révoqué ?). Générez un nouveau jeton.';
/** Alerte propre à l'import : distincte de celle de tk-trello-access, qui peut coexister. */
const IMPORT_ERROR = '[role="dialog"] [data-testid="import-error"]';

async function setup() {
  localStorage.setItem(
    'taskora.user',
    JSON.stringify({ avatarColor: '#6366f1', email: 'a@example.com', id: 1, name: 'Alice' }),
  );
  const toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    imports: [DashboardComponent],
    providers: [
      provideHttpClient(withInterceptors([authInterceptor])),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
  vi.spyOn(router, 'navigateByUrl').mockResolvedValue(true);
  const http = TestBed.inject(HttpTestingController);
  const fixture = TestBed.createComponent(DashboardComponent);
  await fixture.whenStable();
  http.expectOne('/api/boards').flush([]);
  await fixture.whenStable();
  const root = fixture.nativeElement as HTMLElement;
  return { auth: TestBed.inject(AuthService), fixture, http, navigate, root, toast };
}

type Context = Awaited<ReturnType<typeof setup>>;

function button(root: ParentNode, text: string): HTMLButtonElement {
  const found = Array.from(root.querySelectorAll('button')).find(
    (b) => b.textContent?.trim() === text,
  );
  if (!found) throw new Error(`bouton introuvable : ${text}`);
  return found;
}

function dialog(root: HTMLElement): HTMLElement {
  const found = root.querySelector<HTMLElement>('[role="dialog"]');
  if (!found) throw new Error('fenêtre d’import absente');
  return found;
}

const importError = (root: HTMLElement) => root.querySelector<HTMLElement>(IMPORT_ERROR);

async function click(fixture: ComponentFixture<unknown>, element: HTMLElement) {
  element.click();
  await fixture.whenStable();
}

async function chooseFile({ fixture, root }: Context, name: string) {
  const input = dialog(root).querySelector<HTMLInputElement>('input[type=file]')!;
  Object.defineProperty(input, 'files', {
    configurable: true,
    value: [new File(['{}'], name, { type: 'application/json' })],
  });
  input.dispatchEvent(new Event('change'));
  await fixture.whenStable();
}

/** Ouvre la fenêtre, choisit un fichier et, sauf demande contraire, décoche la copie des fichiers. */
async function openWithFile(context: Context, copy = false) {
  const { fixture, root } = context;
  await click(fixture, button(root, 'Importer depuis Trello'));
  if (!copy) await click(fixture, dialog(root).querySelector<HTMLInputElement>('.copy-opt input')!);
  await chooseFile(context, 'export.json');
}

/** Lance l'import et répond par le refus donné. */
async function refuse(
  { fixture, http, root }: Context,
  body: null | object | string,
  status = 400,
) {
  await click(fixture, button(dialog(root), 'Importer'));
  http.expectOne(IMPORT_URL).flush(body, { status, statusText: 'Refus' });
  await fixture.whenStable();
}

describe('DashboardComponent — refus d’import Trello', () => {
  beforeEach(() => localStorage.clear());
  afterEach(() => {
    vi.restoreAllMocks();
    localStorage.clear();
  });

  it.each([TOO_BIG, INVALID_JSON, NOT_AN_EXPORT])(
    'SC-IMPORT-003 — refus 400 « %s » : message exact dans la fenêtre, qui reste ouverte',
    async (message) => {
      const context = await setup();
      const { http, navigate, root, toast } = context;
      await openWithFile(context);
      expect(importError(root)).toBeNull();

      await refuse(context, { error: message });

      const alert = importError(root);
      expect(alert, 'alerte dans la fenêtre d’import').not.toBeNull();
      expect(alert!.getAttribute('role')).toBe('alert');
      expect(alert!.textContent?.trim()).toBe(message);
      expect(button(dialog(root), 'Importer').disabled).toBe(false);
      expect(navigate).not.toHaveBeenCalled();
      // La notification existante reste.
      expect(toast.show).toHaveBeenCalledExactlyOnceWith(message, 'error');
      http.verify();
    },
  );

  it.each([
    ['error l’emporte sur message', { error: INVALID_JSON, message: 'autre' }, INVALID_JSON],
    ['repli sur message', { message: 'Requête refusée.' }, 'Requête refusée.'],
    ['corps JSON sans error ni message', {}, DEFAULT_ERROR],
    ['corps non JSON', '<html>502 Bad Gateway</html>', DEFAULT_ERROR],
    ['corps vide', null, DEFAULT_ERROR],
  ] as const)('SC-IMPORT-003 — %s', async (_case, body, expected) => {
    const context = await setup();
    await openWithFile(context);

    await refuse(context, body, 502);

    expect(importError(context.root)?.textContent?.trim()).toBe(expected);
    expect(button(dialog(context.root), 'Importer').disabled).toBe(false);
  });

  it.each<[string, object, string]>([
    ['`error` objet', { error: { code: 1 }, message: INVALID_JSON }, INVALID_JSON],
    ['`error` nombre', { error: 502, message: INVALID_JSON }, INVALID_JSON],
    ['`error` tableau', { error: ['a'], message: INVALID_JSON }, INVALID_JSON],
    ['`error` booléen', { error: false, message: INVALID_JSON }, INVALID_JSON],
    ['`error` null', { error: null, message: INVALID_JSON }, INVALID_JSON],
    ['`error` vide', { error: '', message: INVALID_JSON }, INVALID_JSON],
    ['`error` blanc', { error: '   ', message: INVALID_JSON }, INVALID_JSON],
    ['rien de textuel', { error: { code: 1 }, message: 12 }, DEFAULT_ERROR],
    ['chaînes blanches', { error: ' ', message: '' }, DEFAULT_ERROR],
  ])('SC-IMPORT-003 — message serveur, %s', async (_label, body, expected) => {
    const context = await setup();
    await openWithFile(context);

    await refuse(context, body);

    expect(importError(context.root)?.textContent?.trim()).toBe(expected);
  });

  it('SC-IMPORT-003 — erreur réseau : message par défaut dans la fenêtre', async () => {
    const context = await setup();
    const { fixture, http, root } = context;
    await openWithFile(context);

    await click(fixture, button(dialog(root), 'Importer'));
    http.expectOne(IMPORT_URL).error(new ProgressEvent('error'));
    await fixture.whenStable();

    expect(importError(root)?.textContent?.trim()).toBe(DEFAULT_ERROR);
  });

  it('SC-IMPORT-003 — le HTML d’un message serveur est affiché en texte, jamais interprété', async () => {
    const message = '<img src="x" onerror="alert(1)"><b>gras</b> &amp; <script>alert(2)</script>';
    const context = await setup();
    await openWithFile(context);

    await refuse(context, { error: message });

    const alert = importError(context.root);
    expect(alert?.textContent?.trim()).toBe(message);
    expect(alert!.querySelector('img, b, script')).toBeNull();
  });

  it('SC-IMPORT-003 — l’alerte disparaît au choix d’un autre fichier', async () => {
    const context = await setup();
    await openWithFile(context);
    await refuse(context, { error: INVALID_JSON });
    expect(importError(context.root)).not.toBeNull();

    await chooseFile(context, 'autre.json');

    expect(importError(context.root)).toBeNull();
  });

  it('SC-IMPORT-003 — l’alerte disparaît au lancement d’un nouvel import, puis montre le nouveau refus', async () => {
    const context = await setup();
    const { fixture, http, root } = context;
    await openWithFile(context);
    await refuse(context, { error: INVALID_JSON });
    expect(importError(root)).not.toBeNull();

    await click(fixture, button(dialog(root), 'Importer'));
    const request = http.expectOne(IMPORT_URL);
    expect(importError(root)).toBeNull();

    request.flush({ error: NOT_AN_EXPORT }, { status: 400, statusText: 'Bad Request' });
    await fixture.whenStable();
    expect(importError(root)?.textContent?.trim()).toBe(NOT_AN_EXPORT);
  });

  it('SC-IMPORT-003 — nouvel import arrêté par la vérification Trello : seule l’alerte Trello reste', async () => {
    const context = await setup();
    const { fixture, http, root } = context;
    await openWithFile(context);
    await refuse(context, { error: INVALID_JSON });
    expect(importError(root)).not.toBeNull();

    // La copie est recochée : tk-trello-access vérifie les identifiants avant tout import.
    await click(fixture, dialog(root).querySelector<HTMLInputElement>('.copy-opt input')!);
    for (const [name, value] of [
      ['key', 'a'.repeat(32)],
      ['token', 'b'.repeat(64)],
    ]) {
      const input = dialog(root).querySelector<HTMLInputElement>(`input[name="${name}"]`)!;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      await fixture.whenStable();
    }
    await click(fixture, button(dialog(root), 'Importer'));
    http
      .expectOne(CHECK_URL)
      .flush({ error: TRELLO_REFUSED }, { status: 422, statusText: 'Unprocessable Content' });
    await vi.waitFor(() =>
      expect(dialog(root).querySelector('tk-trello-access [role="alert"]')).not.toBeNull(),
    );

    expect(importError(root)).toBeNull();
    const alerts = dialog(root).querySelectorAll('[role="alert"]');
    expect(alerts).toHaveLength(1);
    expect(alerts[0].closest('tk-trello-access')).not.toBeNull();
    expect(alerts[0].textContent?.trim()).toBe(TRELLO_REFUSED);
    http.expectNone(IMPORT_URL);
  });

  it.each(['Annuler', 'Fermer'])(
    'SC-IMPORT-003 — l’alerte disparaît à la réouverture de la fenêtre (bouton « %s »)',
    async (close) => {
      const context = await setup();
      const { fixture, root } = context;
      await openWithFile(context);
      await refuse(context, { error: INVALID_JSON });
      expect(importError(root)).not.toBeNull();

      const closeButton =
        close === 'Fermer'
          ? dialog(root).querySelector<HTMLButtonElement>('button[aria-label="Fermer"]')!
          : button(dialog(root), close);
      await click(fixture, closeButton);
      expect(root.querySelector('[role="dialog"]')).toBeNull();
      await click(fixture, button(root, 'Importer depuis Trello'));

      expect(dialog(root)).toBeTruthy();
      expect(importError(root)).toBeNull();
    },
  );

  it('SC-IMPORT-003 — 401 : déconnexion et notification de session inchangées', async () => {
    const context = await setup();
    await openWithFile(context);

    await refuse(context, { message: 'Invalid JWT Token' }, 401);

    expect(context.auth.user()).toBeNull();
    expect(context.toast.show).toHaveBeenCalledExactlyOnceWith(
      'Votre session a expiré, reconnectez-vous.',
      'error',
    );
  });
});
