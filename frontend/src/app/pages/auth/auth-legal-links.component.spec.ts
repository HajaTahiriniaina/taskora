import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { LoginComponent } from './login.component';
import { RegisterComponent } from './register.component';

const SCREENS: [string, Type<unknown>][] = [
  ['connexion', LoginComponent],
  ['inscription', RegisterComponent],
];

describe('Connexion et inscription : liens légaux', () => {
  it.each(SCREENS)(
    'SC-PROD-601 — %s : liens légaux au bas de la colonne principale',
    async (_label, component) => {
      TestBed.configureTestingModule({
        imports: [component],
        providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
      });
      const fixture = TestBed.createComponent(component);
      await fixture.whenStable();
      const root = fixture.nativeElement as HTMLElement;

      const nav = root.querySelector('main nav[aria-label="Informations légales"]');
      expect(nav, 'liens légaux dans <main>').not.toBeNull();
      expect(Array.from(nav!.querySelectorAll('a'), (a) => a.getAttribute('href'))).toEqual([
        '/mentions-legales',
        '/confidentialite',
      ]);
      const submit = root.querySelector('main button.btn-block')!;
      expect(submit.compareDocumentPosition(nav!) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(0);
    },
  );
});
