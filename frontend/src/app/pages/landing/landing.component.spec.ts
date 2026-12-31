import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';

import { LegalLinksComponent } from '../../shared/legal-links.component';
import { LandingComponent } from './landing.component';

describe('LandingComponent', () => {
  it('SC-PROD-601 — accueil : liens légaux dans le pied de page, en version claire sur fond sombre', async () => {
    TestBed.configureTestingModule({
      imports: [LandingComponent],
      providers: [provideRouter([])],
    });
    const fixture = TestBed.createComponent(LandingComponent);
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;

    const nav = root.querySelector('footer nav[aria-label="Informations légales"]');
    expect(nav, 'liens légaux dans <footer>').not.toBeNull();
    expect(Array.from(nav!.querySelectorAll('a'), (a) => a.getAttribute('href'))).toEqual([
      '/mentions-legales',
      '/confidentialite',
    ]);
    const links = fixture.debugElement.query(By.directive(LegalLinksComponent));
    expect((links.componentInstance as LegalLinksComponent).light()).toBe(true);
  });
});
