import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Attachment } from '@taskora/core/models';
import { renderRich } from '@taskora/core/rich-text';

import { FileViewerComponent } from './file-viewer.component';

// Visionneuse d'e-mails : le filtre de style des contenus riches (SC-COMMENT-005) ne doit pas
// s'appliquer aux e-mails, affichés dans une iframe sandbox sans script.

const EML = [
  'From: alice@exemple.test',
  'Subject: Devis',
  'MIME-Version: 1.0',
  'Content-Type: text/html; charset=utf-8',
  '',
  '<html><body><table background="https://exemple.test/fond.png"><tr>' +
    '<td style="width: 600px; font-family: Arial; padding: 8px; background-image: url(https://exemple.test/a.png)">Bonjour</td>' +
    '</tr></table></body></html>',
].join('\r\n');

describe('FileViewerComponent — mise en forme des e-mails', () => {
  it('SC-COMMENT-005 — témoin : après un contenu riche, l’e-mail garde sa mise en forme', async () => {
    // Installe les règles de nettoyage des contenus riches sur le DOMPurify partagé.
    renderRich('<p style="color: red">x</p>');
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const fixture = TestBed.createComponent(FileViewerComponent);
    fixture.componentRef.setInput('attachment', {
      ext: 'eml',
      id: 5,
      image: false,
      mime: 'message/rfc822',
      name: 'devis.eml',
      size: EML.length,
      url: '/uploads/ab/devis.eml',
    } as Attachment);
    fixture.detectChanges();
    const request = TestBed.inject(HttpTestingController).expectOne('/api/attachments/5/content');
    // Tampon créé dans le realm du test : Angular refuse celui que rend TextEncoder sous jsdom.
    const bytes = new TextEncoder().encode(EML);
    const buffer = new ArrayBuffer(bytes.length);
    new Uint8Array(buffer).set(bytes);
    request.flush(buffer);

    const root = fixture.nativeElement as HTMLElement;
    const frame = await vi.waitFor(() => {
      const element = root.querySelector<HTMLIFrameElement>('iframe.mail-body');
      expect(element).not.toBeNull();
      return element!;
    });
    const mail = new DOMParser().parseFromString(frame.srcdoc, 'text/html');

    expect(frame.getAttribute('sandbox')).not.toMatch(/allow-scripts|allow-same-origin/);
    expect(mail.querySelector('td')!.getAttribute('style')).toBe(
      'width: 600px; font-family: Arial; padding: 8px; background-image: url(https://exemple.test/a.png)',
    );
    expect(mail.querySelector('table')!.getAttribute('background')).toBe(
      'https://exemple.test/fond.png',
    );
  });
});
