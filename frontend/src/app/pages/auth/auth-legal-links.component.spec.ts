import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { LoginComponent } from './login.component';
import { RegisterComponent } from './register.component';
import { ResetPasswordComponent } from './reset-password.component';

interface Screen {
  component: Type<unknown>;
  /** Fragment de l'adresse (lien de mot de passe). */
  fragment?: string;
  h1: string;
  /** Dernier élément attendu avant les liens légaux. */
  last: string;
  /** Réponse de /api/auth/config ; absente : l'écran ne la demande pas. */
  registration?: 'invitation' | 'public';
}

const SUBMIT = 'main button.btn-block';
const LOGIN_LINK = 'main a[href="/login"]';

const SCREENS: [string, Screen][] = [
  [
    'connexion',
    { component: LoginComponent, h1: 'Connexion', last: SUBMIT, registration: 'public' },
  ],
  [
    'connexion, sur invitation',
    { component: LoginComponent, h1: 'Connexion', last: SUBMIT, registration: 'invitation' },
  ],
  [
    'inscription',
    { component: RegisterComponent, h1: 'Créer un compte', last: SUBMIT, registration: 'public' },
  ],
  [
    'inscription, sur invitation',
    {
      component: RegisterComponent,
      h1: 'Inscription sur invitation',
      last: LOGIN_LINK,
      registration: 'invitation',
    },
  ],
  [
    'nouveau mot de passe',
    {
      component: ResetPasswordComponent,
      fragment: 'token=jeton-factice.signature-factice',
      h1: 'Nouveau mot de passe',
      last: SUBMIT,
    },
  ],
  [
    'nouveau mot de passe, lien incomplet',
    { component: ResetPasswordComponent, h1: 'Nouveau mot de passe', last: LOGIN_LINK },
  ],
];

describe('Connexion, inscription et mot de passe : liens légaux', () => {
  it.each(SCREENS)(
    'SC-PROD-601 — %s : liens légaux au bas de la colonne principale',
    async (_label, { component, fragment, h1, last, registration }) => {
      TestBed.configureTestingModule({
        imports: [component],
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideRouter([]),
          ...(fragment ? [{ provide: ActivatedRoute, useValue: { fragment: of(fragment) } }] : []),
        ],
      });
      const fixture = TestBed.createComponent(component);
      if (registration) {
        TestBed.inject(HttpTestingController).expectOne('/api/auth/config').flush({ registration });
      }
      await fixture.whenStable();
      const root = fixture.nativeElement as HTMLElement;

      expect(root.querySelector('main h1')?.textContent?.trim()).toBe(h1);
      const navs = root.querySelectorAll('main nav[aria-label="Informations légales"]');
      expect(navs, 'liens légaux dans <main>').toHaveLength(1);
      expect(Array.from(navs[0].querySelectorAll('a'), (a) => a.getAttribute('href'))).toEqual([
        '/mentions-legales',
        '/confidentialite',
      ]);
      const before = root.querySelector(last)!;
      expect(before, last).not.toBeNull();
      expect(before.compareDocumentPosition(navs[0]) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(
        0,
      );
    },
  );
});
