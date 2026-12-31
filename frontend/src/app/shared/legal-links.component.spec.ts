import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { LegalLinksComponent } from './legal-links.component';

async function render(light?: boolean): Promise<HTMLElement> {
  TestBed.configureTestingModule({
    imports: [LegalLinksComponent],
    providers: [provideRouter([])],
  });
  const fixture = TestBed.createComponent(LegalLinksComponent);
  if (light !== undefined) fixture.componentRef.setInput('light', light);
  await fixture.whenStable();
  return fixture.nativeElement as HTMLElement;
}

describe('LegalLinksComponent', () => {
  it.each([undefined, true])(
    'SC-PROD-601 — navigation « Informations légales » avec les deux liens (light = %s)',
    async (light) => {
      const root = await render(light);

      const nav = root.querySelector('nav[aria-label="Informations légales"]');
      expect(nav, 'nav « Informations légales »').not.toBeNull();
      expect(
        Array.from(nav!.querySelectorAll('a'), (a) => [
          a.textContent?.trim(),
          a.getAttribute('href'),
        ]),
      ).toEqual([
        ['Mentions légales', '/mentions-legales'],
        ['Confidentialité', '/confidentialite'],
      ]);
    },
  );
});
