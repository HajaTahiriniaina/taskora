// SC-MOB-044 : texte riche venu du serveur ou de la base, jamais digne de confiance.
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { FakeExternalLinks, FakeFileStore, FakeLocalStore, SERVER } from '../../../testing/fakes';
import { attachment, summary } from '../../../testing/fixtures';
import { cleanDocument, providers, settle, signedIn } from '../../../testing/harness';
import { readRepoFile } from '../../../testing/repo-files';
import { FilesService } from '../core/files.service';
import { SessionService } from '../core/session.service';
import { RichTextComponent } from './rich-text.component';

const CORPUS = JSON.parse(
  readRepoFile('../services/board-service/src/test/resources/rich-text-corpus/inputs.json'),
) as { cases: { id: string; input: string }[] };

describe('Texte riche', () => {
  let fixture: ComponentFixture<RichTextComponent>;
  let links: FakeExternalLinks;

  async function render(content: string, attachments = [attachment(1)], files?: FakeFileStore) {
    const local = new FakeLocalStore();
    await local.saveBoards(local.generation, [summary(1)]);
    await local.saveFile(local.generation, {
      boardId: 1,
      cardId: 1,
      kind: 'thumb',
      mime: 'image/*',
      name: 'mini',
      path: 'thumbs/mini.webp',
      size: 1,
      source: '/uploads/mini.webp',
      usedAt: 1,
    });
    links = providers({ files, local, secure: signedIn() }).links;
    await TestBed.inject(SessionService).restore();
    await TestBed.inject(FilesService).load();
    fixture = TestBed.createComponent(RichTextComponent);
    document.body.appendChild(fixture.nativeElement);
    fixture.componentRef.setInput('content', content);
    fixture.componentRef.setInput('attachments', attachments);
    await settle(fixture);
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(cleanDocument);

  it('SC-MOB-044 corpus hostile : ni script, ni gestionnaire, ni adresse dangereuse, ni image distante', async () => {
    expect(CORPUS.cases.length).toBeGreaterThan(20);
    const host = await render('');
    for (const { id, input } of CORPUS.cases) {
      fixture.componentRef.setInput('content', input);
      await settle(fixture);
      for (const element of host.querySelectorAll('*')) {
        expect(
          /^(script|iframe|object|embed|style|form|svg|math|link|meta|base|img)$/i.test(
            element.tagName,
          ),
          `${id} : <${element.tagName}>`,
        ).toBe(false);
        for (const { name, value } of element.attributes) {
          expect(name.startsWith('on'), `${id} : ${name}`).toBe(false);
          if (['action', 'formaction', 'href', 'src', 'xlink:href'].includes(name)) {
            expect(value, `${id} : ${name}`).toMatch(/^(https?:\/\/|mailto:)/i);
          }
          if (name === 'style') {
            expect(value, `${id} : style`).not.toMatch(/url|expression|position/i);
          }
        }
      }
    }
  });

  it('SC-MOB-044 lien : ouvert hors de l’application, la page ne change pas', async () => {
    const host = await render(
      '<p><a href="https://exemple.test/a?b=1">site</a> <a href="/boards/3">carte</a> <a href="/uploads/x.pdf">fichier</a> <a href="mailto:a@b.test">courriel</a></p>',
    );

    for (const link of host.querySelectorAll('a')) {
      const click = new MouseEvent('click', { bubbles: true, cancelable: true });
      link.dispatchEvent(click);
      expect(click.defaultPrevented).toBe(true);
    }

    expect(links.opened).toEqual([
      'https://exemple.test/a?b=1',
      `${SERVER}/boards/3`,
      `${SERVER}/uploads/x.pdf`,
      'mailto:a@b.test',
    ]);
  });

  it.each([
    'javascript:alert(1)',
    'intent://x#Intent;end',
    'file:///data/a',
    'content://x',
    'tel:1',
    '',
  ])('SC-MOB-044 %s n’est jamais ouvert, d’où qu’il vienne', async (url) => {
    await render('');

    await links.open(url);

    expect(links.opened).toEqual([]);
  });

  it('SC-MOB-044 image de la carte : copie du téléphone ; autres images : un lien, rien de distant', async () => {
    const host = await render(
      '<p><img src="/uploads/photo.png" alt="Façade"><img src="/uploads/absente.png"><img src="https://pisteur.test/p.gif"></p>',
      [attachment(1, { image: true, thumbUrl: '/uploads/mini.webp', url: '/uploads/photo.png' })],
    );

    const images = [...host.querySelectorAll('img')];
    expect(images.map((i) => i.getAttribute('src'))).toEqual([
      'https://localhost/_capacitor_file_/thumbs/mini.webp',
    ]);
    expect(images[0].alt).toBe('Façade');
    expect([...host.querySelectorAll('a')].map((a) => a.getAttribute('href'))).toEqual([
      `${SERVER}/uploads/absente.png`,
      'https://pisteur.test/p.gif',
    ]);
  });

  it('cases d’une liste de tâches visibles mais non modifiables', async () => {
    const host = await render(
      '<ul data-type="taskList"><li data-checked="true"><label><input type="checkbox"></label><div>x</div></li></ul>',
    );

    const box = host.querySelector('input')!;
    expect([box.disabled, box.checked]).toEqual([true, true]);
  });
});
