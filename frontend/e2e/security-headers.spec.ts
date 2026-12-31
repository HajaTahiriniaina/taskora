import { expect, Page, test } from '@playwright/test';

import { attachFile, fileOf, pdfFile, seedCard } from './support/attach';
import { createBoardAccount } from './support/boards';
import { cardModal, gotoCard, patchCard, pngFile } from './support/cards';
import { storeSession } from './support/session';

// SC-PROD-205 : en-têtes de l'application et CSP posés par nginx. Toute violation de la CSP écrite par
// Chromium dans la console (cadres compris) fait échouer le test.

// Les polices passent en local au lot 6 (SC-PROD-604) ; jusque-là la CSP bloque ces deux hôtes, qu'elle
// n'autorise volontairement pas. Ce filtre disparaît avec l'intégration du lot 6.
const PENDING_FONTS = /https:\/\/fonts\.(?:googleapis|gstatic)\.com/;

function watchCsp(page: Page): string[] {
  const violations: string[] = [];
  page.on('console', (message) => {
    const text = message.text();
    if (/Content Security Policy/i.test(text) && !PENDING_FONTS.test(text)) violations.push(text);
  });
  return violations;
}

function directives(csp: string): Map<string, string[]> {
  return new Map(
    csp
      .split(';')
      .map((part) => part.trim().split(/\s+/))
      .filter((words) => words[0])
      .map(([name, ...values]) => [name, values]),
  );
}

test.describe('En-têtes de sécurité', () => {
  test('SC-PROD-205 — application, ressources statiques et service worker portent les en-têtes, /uploads/ garde sa CSP', async ({
    request,
  }) => {
    for (const path of ['/', '/boards/1', '/index.html', '/push-sw.js', '/manifest.webmanifest']) {
      const response = await request.get(path);
      expect(response.status(), path).toBe(200);
      const headers = response.headers();
      expect(headers['x-content-type-options'], path).toBe('nosniff');
      expect(headers['referrer-policy'], path).toBe('same-origin');
      expect(headers['x-frame-options'], path).toBe('DENY');
      const csp = directives(headers['content-security-policy'] ?? '');
      expect(csp.get('default-src'), path).toEqual(["'self'"]);
      expect(csp.get('script-src'), path).toEqual(["'self'"]);
      expect(csp.get('frame-ancestors'), path).toEqual(["'none'"]);
      expect(csp.get('object-src'), path).toEqual(["'none'"]);
      expect(csp.get('base-uri'), path).toEqual(["'self'"]);
      expect(csp.get('form-action'), path).toEqual(["'self'"]);
      const all = headers['content-security-policy'];
      expect(all, path).not.toContain('unsafe-eval');
      expect(all, path).not.toContain('fonts.googleapis.com');
      expect(all, path).not.toContain('fonts.gstatic.com');
    }
    const missing = await request.get('/uploads/absent.png');
    expect(missing.headers()['content-security-policy']).toBe("default-src 'none'; img-src 'self'");
  });

  test('SC-PROD-205 — accueil, connexion, éditeur et visionneuses sans violation de la CSP', async ({
    page,
    request,
  }) => {
    const violations = watchCsp(page);
    for (const path of ['/', '/login', '/register']) {
      await page.goto(path);
      await expect(page.locator('tk-root')).not.toBeEmpty();
    }

    const alice = await createBoardAccount(request, 'SC-PROD-205', 'Alice');
    const { boardId, card } = await seedCard(request, alice, 'CSP 205', []);
    const mail =
      'From: Ada <ada@example.com>\r\nTo: Bob <bob@example.com>\r\nSubject: Style\r\n' +
      'MIME-Version: 1.0\r\nContent-Type: text/html; charset=utf-8\r\n\r\n' +
      '<html><head><style>p { color: red }</style></head><body><p style="font-weight: bold">Corps</p></body></html>\r\n';
    await page.goto('/');
    const files = [
      await pngFile(page, 'image-205.png', 320, 200),
      pdfFile('document-205.pdf'),
      fileOf('classeur-205.csv', 'text/csv', 'nom,ville\nAda,Paris\n'),
      fileOf('message-205.eml', 'message/rfc822', mail),
    ];
    for (const file of files) await attachFile(request, alice, card.id, file);
    // Couleur en attribut « style », gardée par la liste blanche du texte riche.
    await patchCard(request, alice, card.id, {
      description: '<p><span style="color: #ff0000">Texte coloré</span></p>',
    });

    await storeSession(page, alice);
    await gotoCard(page, boardId, card.id);
    const modal = cardModal(page);
    await expect(modal.getByText('Texte coloré')).toHaveCSS('color', 'rgb(255, 0, 0)');

    for (const file of files) {
      await gotoCard(page, boardId, card.id);
      await page.getByRole('link', { exact: true, name: file.name }).click();
      const viewer = page.getByRole('dialog', { name: `Aperçu de ${file.name}` });
      await expect(viewer).toBeVisible();
      if (file.name.endsWith('.png')) {
        await expect
          .poll(() => viewer.locator('img').evaluate((img: HTMLImageElement) => img.naturalWidth))
          .toBeGreaterThan(0);
      } else if (file.name.endsWith('.pdf')) {
        await expect(viewer.locator('iframe.doc')).toBeVisible();
      } else if (file.name.endsWith('.csv')) {
        await expect(viewer.getByRole('cell', { exact: true, name: 'Paris' })).toBeVisible();
      } else {
        await expect(page.frameLocator('iframe.mail-body').getByText('Corps')).toHaveCSS(
          'color',
          'rgb(255, 0, 0)',
        );
      }
    }

    // Éditeur Tiptap : styles injectés à l'exécution.
    await patchCard(request, alice, card.id, { description: '' });
    await gotoCard(page, boardId, card.id);
    await modal.getByRole('button', { name: 'Ajoutez une description plus détaillée…' }).click();
    const editor = modal.locator('.ProseMirror');
    await expect(editor).toBeFocused();
    await page.keyboard.type('Texte');
    await expect(editor).toContainText('Texte');
    await expect(editor).toHaveCSS('white-space', /pre-wrap|break-spaces/);

    // Service worker des notifications.
    const registered = await page.evaluate(async () => {
      await navigator.serviceWorker.register('/push-sw.js', { scope: '/' });
      await navigator.serviceWorker.ready;
      return true;
    });
    expect(registered).toBe(true);

    expect(violations).toEqual([]);
  });
});
