import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { NotFoundComponent } from './not-found.component';

describe('NotFoundComponent', () => {
  it("SC-PROD-212 — dit en français que la page n'existe pas et mène à l'accueil", async () => {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(NotFoundComponent);
    await fixture.whenStable();
    const page = fixture.nativeElement as HTMLElement;

    expect(page.querySelectorAll('h1')).toHaveLength(1);
    expect(page.querySelector('h1')?.textContent?.trim()).toBe('Page introuvable');
    const link = page.querySelector<HTMLAnchorElement>('main a');
    expect(link?.textContent?.trim()).toBe('Retour à l’accueil');
    expect(link?.getAttribute('href')).toBe('/');
  });
});
