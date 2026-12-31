import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { PrivacyComponent } from './privacy.component';

// SC-PROD-603 : ce que la page dit de la fin de session (SC-IMPORT-067, SC-PUSH-011).

/** Texte entre le h2 donné et le suivant. */
function section(title: string): string {
  TestBed.configureTestingModule({
    imports: [PrivacyComponent],
    providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
  });
  const fixture = TestBed.createComponent(PrivacyComponent);
  fixture.detectChanges();
  const root = fixture.nativeElement as HTMLElement;
  let node = Array.from(root.querySelectorAll('h2')).find(
    (h) => h.textContent?.trim() === title,
  )?.nextElementSibling;
  let text = '';
  for (; node && node.tagName !== 'H2'; node = node.nextElementSibling) text += node.textContent;
  return text.replace(/\s+/g, ' ');
}

describe('PrivacyComponent — fin de session', () => {
  it('SC-PROD-603 SC-IMPORT-067 — la clé et le jeton Trello sont effacés de la mémoire à la fin de la session', () => {
    expect(section('Import depuis Trello')).toContain(
      'Ils en sont effacés quand vous vous déconnectez, quand Taskora constate que votre session a expiré, ou quand vous fermez ou rechargez l’onglet',
    );
  });

  it('SC-PROD-603 SC-PUSH-011 — l’enregistrement « taskora-push » : contenu et effacement', () => {
    const text = section('Stockage dans votre navigateur');
    for (const fragment of [
      'taskora-push',
      'l’identifiant de votre compte et la date d’expiration de votre session',
      'Il ne contient ni votre jeton ni votre adresse e-mail',
      'effacé quand vous désactivez les notifications ou que vous cliquez sur « Déconnexion »',
      'Il est gardé si la session expire',
    ]) {
      expect(text).toContain(fragment);
    }
  });
});
