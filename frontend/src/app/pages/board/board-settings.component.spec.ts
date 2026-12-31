// Onglet Membres : lien d'inscription d'une personne invitée sans compte (SC-PROD-111).
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Board } from '@taskora/core/models';

import { ToastService } from '../../core/toast.service';
import { BoardSettingsComponent } from './board-settings.component';

const TOKEN = 'charge-factice.signature-factice';
const LINK = `${window.location.origin}/register#invite=${TOKEN}`;
const EMAIL = 'invitee@example.com';
const VALIDITY = 'Ce lien d’inscription est valable 7 jours.';

const BOARD = {
  background: '',
  customFields: [],
  description: null,
  id: 3,
  invitations: [],
  labels: [],
  lists: [],
  members: [],
  role: 'owner',
  showCardNumbers: false,
  title: 'Sprint',
} as unknown as Board;

let fixture: ComponentFixture<BoardSettingsComponent>;
let toast: { show: ReturnType<typeof vi.fn>; success: ReturnType<typeof vi.fn> };
let written: string[];

const root = () => fixture.nativeElement as HTMLElement;
const http = () => TestBed.inject(HttpTestingController);
const text = () => (root().textContent ?? '').replace(/\s+/g, ' ');
const button = (label: string) =>
  Array.from(root().querySelectorAll('button')).find((b) => b.textContent?.trim() === label);
const panel = () =>
  Array.from(root().querySelectorAll('[role="status"]')).find((e) =>
    e.textContent?.includes(VALIDITY),
  );
const linkField = () => {
  const label = Array.from(root().querySelectorAll('label')).find(
    (l) => l.textContent?.trim() === 'Lien d’inscription',
  );
  return label ? root().querySelector<HTMLInputElement>(`#${label.htmlFor}`) : null;
};
const toasts = () => JSON.stringify([toast.show.mock.calls, toast.success.mock.calls]);

async function settle() {
  for (let i = 0; i < 3; i++) {
    await new Promise((resolve) => setTimeout(resolve, 0));
    await fixture.whenStable();
  }
}

/** Presse-papiers du navigateur : absent (HTTP) si `writeText` n'est pas fourni. */
function clipboard(writeText?: (value: string) => Promise<void>) {
  Object.defineProperty(window.navigator, 'clipboard', {
    configurable: true,
    value: writeText ? { writeText } : undefined,
  });
}

async function setup() {
  // Absent de jsdom ; le composant l'appelle en différé pour garder l'onglet actif visible.
  Element.prototype.scrollIntoView ??= () => undefined;
  written = [];
  const setItem = Storage.prototype.setItem;
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(function (this: Storage, k, v) {
    written.push(`${k}=${v}`);
    setItem.call(this, k, v);
  });
  toast = { show: vi.fn(), success: vi.fn() };
  TestBed.configureTestingModule({
    imports: [BoardSettingsComponent],
    providers: [
      provideHttpClient(),
      provideHttpClientTesting(),
      provideRouter([]),
      { provide: ToastService, useValue: toast },
    ],
  });
  fixture = TestBed.createComponent(BoardSettingsComponent);
  fixture.componentRef.setInput('board', BOARD);
  fixture.componentRef.setInput('tab', 'members');
  await settle();
}

/** Saisit l'adresse et clique « Inviter » ; rend la requête, encore sans réponse. */
async function invite(email: string) {
  const input = root().querySelector<HTMLInputElement>('input[name="email"]')!;
  input.value = email;
  input.dispatchEvent(new Event('input'));
  fixture.detectChanges();
  button('Inviter')!.click();
  fixture.detectChanges();
  return http().expectOne('/api/boards/3/members');
}

async function answer(request: Awaited<ReturnType<typeof invite>>, body: Record<string, unknown>) {
  request.flush(body);
  // Une invitation recharge la liste des invitations du tableau.
  for (const reload of http().match('/api/boards/3')) reload.flush(BOARD);
  await settle();
}

const invited = { message: 'Invitation enregistrée', signupToken: TOKEN, status: 'invited' };

describe('BoardSettingsComponent — lien d’inscription', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    clipboard();
  });

  afterEach(() => {
    try {
      http().verify();
    } finally {
      TestBed.resetTestingModule();
      vi.restoreAllMocks();
      clipboard();
      localStorage.clear();
      sessionStorage.clear();
    }
  });

  it('SC-PROD-111 — invitation avec signupToken : encart annoncé sous le formulaire (adresse, validité, « Copier le lien »)', async () => {
    await setup();
    await answer(await invite(EMAIL), invited);

    expect(panel(), 'encart role="status"').toBeDefined();
    expect(text()).toContain(EMAIL);
    expect(button('Copier le lien')).toBeDefined();
    const form = root().querySelector('form.invite')!;
    expect(form.compareDocumentPosition(panel()!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(linkField(), 'pas de champ avant une copie impossible').toBeNull();
    expect(toasts()).not.toContain(TOKEN);
  });

  it('SC-PROD-111 — copie réussie : lien <origine>/register#invite=<jeton> dans le presse-papiers, confirmation, rien en toast ni en stockage', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined);
    clipboard(writeText);
    await setup();
    await answer(await invite(EMAIL), invited);
    expect(text()).not.toMatch(/copié/i);

    button('Copier le lien')!.click();
    await settle();

    expect(writeText).toHaveBeenCalledExactlyOnceWith(LINK);
    expect(/copié/i.test(text()) || /copié/i.test(toasts()), 'confirmation').toBe(true);
    expect(linkField()).toBeNull();
    expect(toasts()).not.toContain(TOKEN);
    expect(JSON.stringify([{ ...localStorage }, { ...sessionStorage }, written])).not.toContain(
      TOKEN,
    );
    expect(document.cookie).not.toContain(TOKEN);
  });

  it.each([
    ['absent (HTTP)', undefined],
    ['refusé', () => Promise.reject(new DOMException('refusé', 'NotAllowedError'))],
  ])(
    'SC-PROD-111 — presse-papiers %s : champ « Lien d’inscription » en lecture seule, focalisé et sélectionné, consigne manuelle',
    async (_case, writeText) => {
      clipboard(writeText);
      await setup();
      await answer(await invite(EMAIL), invited);

      button('Copier le lien')!.click();
      await settle();

      const field = linkField()!;
      expect(field, 'champ libellé').not.toBeNull();
      expect(field.value).toBe(LINK);
      expect(field.readOnly).toBe(true);
      expect(document.activeElement).toBe(field);
      expect([field.selectionStart, field.selectionEnd]).toEqual([0, LINK.length]);
      expect(text()).toMatch(/copiez/i);
      expect(toasts()).not.toContain(TOKEN);
      expect(JSON.stringify([{ ...localStorage }, { ...sessionStorage }, written])).not.toContain(
        TOKEN,
      );
    },
  );

  it.each([
    ['« invited » sans signupToken', { message: 'Invitation enregistrée', status: 'invited' }],
    [
      '« added »',
      {
        member: { avatarColor: '#000000', email: EMAIL, id: 9, name: 'Dominique', role: 'member' },
        signupToken: TOKEN,
        status: 'added',
      },
    ],
  ])('SC-PROD-111 — réponse %s : pas d’encart', async (_case, body) => {
    await setup();
    await answer(await invite(EMAIL), body);

    expect(panel()).toBeUndefined();
    expect(button('Copier le lien')).toBeUndefined();
    expect(text()).not.toContain(VALIDITY);
  });

  it('SC-PROD-111 — une nouvelle invitation retire l’encart précédent dès l’envoi, même si elle échoue', async () => {
    clipboard();
    await setup();
    await answer(await invite(EMAIL), invited);
    button('Copier le lien')!.click();
    await settle();
    expect(linkField()).not.toBeNull();

    const next = await invite('autre@example.com');
    fixture.detectChanges(); // pas de whenStable : la requête est encore ouverte
    expect(text()).not.toContain(VALIDITY);
    expect(button('Copier le lien')).toBeUndefined();
    expect(linkField()).toBeNull();

    next.flush({ error: 'Erreur' }, { status: 500, statusText: 'Internal Server Error' });
    await settle();
    expect(panel()).toBeUndefined();
  });
});
