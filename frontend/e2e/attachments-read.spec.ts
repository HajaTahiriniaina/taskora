import { expect, Page, test } from '@playwright/test';
import { readFileSync } from 'node:fs';

import { TestAccount } from './support/accounts';
import {
  allBytes,
  annotate,
  annotateUndeclared,
  attachFile,
  AttachmentRef,
  bytesOf,
  declaredBackend,
  expectServedName,
  fileOf,
  getContent,
  isNosniff,
  listAttachments,
  pdfFile,
  seedCard,
} from './support/attach';
import { bearer, createBoardAccount } from './support/boards';
import { cardModal, filePayload, pngFile } from './support/cards';
import { expectAttachmentT1Backend, expectAttachmentT2Backend, raw } from './support/notif-attach';
import { storeSession } from './support/session';

// Lecture des pièces jointes (docs/specs/attachments.md ; contrat attachment-service.yaml) :
// /uploads/<clé> public, GET /api/attachments/{id}/content, accès d'un non-membre, clés
// invalides, visionneuses de la fiche. Les écarts entre le pilote `local` de Symfony et
// attachment-service (DV-10) ne sont exigés ou affirmés que selon l'amont déclaré.

const CONTENT_SAMPLES = (): { content: string | Uint8Array; mime: string; name: string }[] => [
  { content: 'nom,ville\nAda,Paris\nÉmile,Lyon\n', mime: 'text/csv', name: 'liste.csv' },
  { content: '{"clé":"valeur","liste":[1,2,3]}', mime: 'application/json', name: 'donnees.json' },
  {
    content: 'Première ligne\r\nSeconde ligne — accentuée é\n',
    mime: 'text/plain',
    name: 'note.txt',
  },
  {
    content:
      'From: Ada <ada@example.com>\r\nTo: Bob <bob@example.com>\r\nSubject: Sujet de test\r\n' +
      'Date: Tue, 01 Dec 2026 10:00:00 +0100\r\nMIME-Version: 1.0\r\n' +
      'Content-Type: text/plain; charset=utf-8\r\n\r\nCorps du message.\r\n',
    mime: 'message/rfc822',
    name: 'message.eml',
  },
  { content: allBytes(), mime: 'application/octet-stream', name: 'octets.bin' },
];

function declaredAttachmentBackend(): string | undefined {
  return declaredBackend('E2E_ATTACHMENT_T1_BACKEND');
}

/**
 * Règles de diffusion de /uploads (attachments.md § Diffusion). Le pilote `local` de Symfony
 * sert les fichiers comme des fichiers statiques de FrankenPHP (type d'après l'extension, aucun
 * Content-Disposition, `?download=1` ignoré) : seul attachment-service applique la règle exacte
 * (contrat, DV-10). Elle n'est donc exigée que lorsque l'amont déclaré est `attachment` ; sur tous
 * les amonts, un contenu actif ne reste affichable que sous la CSP et nosniff de nginx.
 */
function expectDeliveryRules(
  headers: Record<string, string>,
  disposition: 'attachment' | 'inline',
  contentType: string,
): void {
  expect(isNosniff(headers['x-content-type-options'])).toBe(true);
  expect(headers['content-security-policy']).toBe("default-src 'none'; img-src 'self'");
  annotateUndeclared(
    'E2E_ATTACHMENT_T1_BACKEND',
    'type et Content-Disposition exacts de /uploads non vérifiés',
  );
  if (declaredAttachmentBackend() === 'attachment') {
    expect(headers['content-type']).toMatch(new RegExp(`^${contentType.replace('/', '\\/')}`));
    expect(headers['content-disposition'], 'Content-Disposition obligatoire').toBeDefined();
    expect(headers['content-disposition']).toMatch(new RegExp(`^${disposition}`));
  }
}

function key(url: string): string {
  return url.replace(/^\/uploads\//, '');
}

test.describe('Pièces jointes — lecture', () => {
  test(
    'SC-ATTACH-009 — contenu brut CSV, JSON, texte, EML et binaire : 200, application/octet-stream, Content-Length = taille, nosniff, octets identiques à l’envoi',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-009', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-009', 'Bob');
      const { card } = await seedCard(request, alice, 'Contenu 009', [{ account: bob }]);

      for (const sample of CONTENT_SAMPLES()) {
        const sent = fileOf(sample.name, sample.mime, sample.content);
        const attachment = await attachFile(request, alice, card.id, sent);
        expect(attachment.name, sample.name).toBe(sample.name);

        // Le propriétaire comme un simple membre lisent les mêmes octets.
        for (const reader of [alice, bob]) {
          const response = await getContent(request, reader, attachment.id);
          expect(response.status(), `${sample.name} lu par ${reader.user.name}`).toBe(200);
          expectAttachmentT1Backend(response);
          const headers = response.headers();
          expect(headers['content-type'], sample.name).toBe('application/octet-stream');
          expect(isNosniff(headers['x-content-type-options']), sample.name).toBe(true);
          expect(Number(headers['content-length']), sample.name).toBe(attachment.size);
          expect(await bytesOf(response), `octets de ${sample.name}`).toBe(sent.base64);
        }
        expect(attachment.size).toBe(atob(sent.base64).length);
      }
    },
  );

  test(
    'SC-ATTACH-009 — sans jeton 401, jeton falsifié 401, identifiant invalide ou inexistant 404',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-009-err', 'Alice');
      const { card } = await seedCard(request, alice, 'Erreurs 009');
      const attachment = await attachFile(
        request,
        alice,
        card.id,
        fileOf('a.txt', 'text/plain', 'a'),
      );

      const anonymous = await getContent(request, null, attachment.id);
      expect(anonymous.status()).toBe(401);
      const forged = await request.get(`/api/attachments/${attachment.id}/content`, {
        headers: { Authorization: 'Bearer pas.un.jeton' },
      });
      expect(forged.status()).toBe(401);

      for (const id of ['abc', '0', '-1', '2000000000', '99999999999']) {
        const response = await getContent(request, alice, id);
        expect(response.status(), `GET /api/attachments/${id}/content`).toBe(404);
      }
      // Toujours lisible ensuite : aucun effet.
      expect((await getContent(request, alice, attachment.id)).status()).toBe(200);
    },
  );

  test(
    'SC-ATTACH-009 — carte à la corbeille : le contenu n’est plus servi (404) et revient à la restauration',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-009-trash', 'Alice');
      const { card } = await seedCard(request, alice, 'Corbeille 009');
      const attachment = await attachFile(
        request,
        alice,
        card.id,
        fileOf('c.txt', 'text/plain', 'c'),
      );
      expect((await getContent(request, alice, attachment.id)).status()).toBe(200);

      const trashed = await raw(request, alice, 'DELETE', `/api/cards/${card.id}`);
      expect(trashed.status(), `DELETE /api/cards/${card.id}`).toBe(204);
      expect((await getContent(request, alice, attachment.id)).status()).toBe(404);

      const restored = await raw(request, alice, 'POST', `/api/trash/cards/${card.id}/restore`);
      expect(restored.status()).toBe(200);
      expect((await getContent(request, alice, attachment.id)).status()).toBe(200);
    },
  );

  test(
    'SC-ATTACH-017 — un non-membre est refusé sur la liste, le contenu, le renommage, la suppression et l’envoi, sans fuite de données ; la pièce jointe reste intacte',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-017', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-017', 'Bob');
      const { card } = await seedCard(request, alice, 'Privé 017');
      const secret = fileOf('secret-017.txt', 'text/plain', 'contenu confidentiel 017');
      const attachment = await attachFile(request, alice, card.id, secret);

      // E1 / U8-a : un non-membre reçoit exactement 404 « Ressource introuvable. », sur
      // attachment-service (contrat, A-ATT-6) comme sur Symfony (BoardAccess::memberOfChild). Le
      // corps est exigé pour qu'une route cassée (« No route found ») ne passe pas pour un refus.
      const attempts: {
        label: string;
        response: Promise<import('@playwright/test').APIResponse>;
      }[] = [
        {
          label: `GET /api/cards/${card.id}/attachments`,
          response: raw(request, bob, 'GET', `/api/cards/${card.id}/attachments`),
        },
        {
          label: `GET /api/attachments/${attachment.id}/content`,
          response: getContent(request, bob, attachment.id),
        },
        {
          label: `PATCH /api/attachments/${attachment.id}`,
          response: raw(request, bob, 'PATCH', `/api/attachments/${attachment.id}`, {
            name: 'pirate.txt',
          }),
        },
        {
          label: `DELETE /api/attachments/${attachment.id}`,
          response: raw(request, bob, 'DELETE', `/api/attachments/${attachment.id}`),
        },
        {
          label: `POST /api/cards/${card.id}/attachments`,
          response: request.post(`/api/cards/${card.id}/attachments`, {
            headers: bearer(bob),
            multipart: { file: filePayload(fileOf('intrus.txt', 'text/plain', 'intrus')) },
          }),
        },
      ];
      for (const { label, response } of attempts) {
        const result = await response;
        expect(result.status(), label).toBe(404);
        const text = await result.text();
        expect(JSON.parse(text), label).toEqual({ error: 'Ressource introuvable.' });
        expect(text, `${label} : aucune fuite`).not.toContain('secret-017');
        expect(text, `${label} : aucune fuite`).not.toContain('confidentiel');
        expect(text, `${label} : aucune fuite`).not.toContain(key(attachment.url));
      }

      // Aucun effet : nom, contenu et nombre de pièces jointes inchangés.
      const list = await listAttachments(request, alice, card.id);
      expect(list.map((a) => a.name)).toEqual(['secret-017.txt']);
      const content = await getContent(request, alice, attachment.id);
      expect(await bytesOf(content)).toBe(secret.base64);
    },
  );

  test(
    'SC-ATTACH-015 — /uploads/<clé> est servi sans authentification, octets identiques, nosniff et CSP, aucun listage de dossier (type et disposition exacts exigés sur attachment-service)',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-015', 'Alice');
      const { card } = await seedCard(request, alice, 'Public 015');
      const sent = fileOf('Mémo 015.txt', 'text/plain', 'contenu servi à qui connaît la clé');
      const attachment = await attachFile(request, alice, card.id, sent);
      expect(attachment.url).toMatch(
        /^\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\/[A-Za-z0-9][A-Za-z0-9._-]{0,119}$/,
      );

      // Aucun jeton, aucun cookie : le fichier est servi (écart E5 : la clé fait office de secret).
      const response = await request.get(attachment.url, { maxRedirects: 0 });
      expect(response.status(), attachment.url).toBe(200);
      expectAttachmentT1Backend(response);
      expect(await bytesOf(response)).toBe(sent.base64);
      const headers = response.headers();
      expect(isNosniff(headers['x-content-type-options'])).toBe(true);
      expect(headers['content-security-policy']).toBe("default-src 'none'; img-src 'self'");
      expectDeliveryRules(headers, 'attachment', 'application/octet-stream');

      // HEAD : mêmes statut et en-têtes, sans corps.
      const head = await request.head(attachment.url, { maxRedirects: 0 });
      expect(head.status()).toBe(200);
      expect(head.headers()['content-type']).toBe(headers['content-type']);

      // Aucun listage : le dossier de la clé et ses parents ne répondent pas.
      const folder = attachment.url.slice(0, attachment.url.lastIndexOf('/') + 1);
      const month = folder.split('/').slice(0, 4).join('/') + '/';
      for (const path of ['/uploads/', month, folder]) {
        const listing = await request.get(path, { maxRedirects: 0 });
        expect(listing.status(), path).toBe(404);
      }
    },
  );

  test(
    'SC-ATTACH-006 — un PDF est affiché, octets identiques ; ?download=1 le sert aussi (sur attachment-service : téléchargement forcé sous le nom de la pièce jointe, accents conservés)',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-006', 'Alice');
      const { card } = await seedCard(request, alice, 'Diffusion 006');
      const name = 'Échéancier été.pdf';
      const sent = pdfFile(name);
      const attachment = await attachFile(request, alice, card.id, sent);
      expect(attachment).toMatchObject({ ext: 'pdf', mime: 'application/pdf', name });

      const inline = await request.get(attachment.url, { maxRedirects: 0 });
      expect(inline.status()).toBe(200);
      expect(inline.headers()['content-type']).toMatch(/^application\/pdf/);
      expect(await bytesOf(inline)).toBe(sent.base64);
      expectDeliveryRules(inline.headers(), 'inline', 'application/pdf');

      const download = await request.get(`${attachment.url}?download=1`, { maxRedirects: 0 });
      expect(download.status()).toBe(200);
      expect(await bytesOf(download)).toBe(sent.base64);
      const disposition = download.headers()['content-disposition'] ?? '';
      annotateUndeclared(
        'E2E_ATTACHMENT_T1_BACKEND',
        'téléchargement forcé par ?download=1 et nom encodé non vérifiés',
      );
      if (declaredAttachmentBackend() === 'attachment') {
        // Contrat d'attachment-service : téléchargement forcé sous le nom de la pièce jointe.
        expect(disposition).toMatch(/^attachment/);
        const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1];
        expect(encoded, 'nom encodé UTF-8 (RFC 5987)').toBeDefined();
        expect(decodeURIComponent(encoded!)).toBe(name);
        expect(disposition).toMatch(/filename="?[\x20-\x7e]+"?/);
      }
    },
  );

  test(
    'SC-ATTACH-007 — clés invalides sous /uploads : 404 sur tout le corpus (hors motif, majuscules, nom trop long, fichier caché, traversée encodée, %0A final) ; clé valide suivie de « / » : 404 sur attachment-service, écart 301 affirmé sur Symfony',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-007', 'Alice');
      const { card } = await seedCard(request, alice, 'Clés 007');
      // Contenu sentinelle : sa présence dans une réponse de refus serait une fuite du fichier.
      const sentinel = `sentinelle-007-${alice.user.id}-ne-doit-pas-fuiter`;
      const attachment = await attachFile(
        request,
        alice,
        card.id,
        fileOf('v.txt', 'text/plain', sentinel),
      );
      const valid = key(attachment.url);
      const [year, month, hex] = valid.split('/');
      const upperHex = hex.toUpperCase();
      const corpus = [
        `${year}/${month}/abc/x`,
        `${year}/${month}/${hex}/.htaccess`,
        `${year}/${month}/${upperHex}/v.txt`,
        `${year}/${month}/${hex}/${'a'.repeat(121)}.txt`,
        `${year}/${month}/${hex}/..%2F..%2F..%2Fetc%2Fpasswd`,
        `${year}/${month}/${hex}/v.txt%0A`,
        `${year}/${month}/${hex}%2Fv.txt%2F..%2F..`,
        `${year}/${month}/${hex}/`,
        `${year}/${month}/`,
        `${year}/`,
        `${year}/${month}/${'0'.repeat(32)}/absent.txt`,
        `${year}/${month}/${hex}.png`,
      ];
      for (const path of corpus) {
        const response = await request.get(`/uploads/${path}`, { maxRedirects: 0 });
        expect(response.status(), `/uploads/${path}`).toBe(404);
        const body = await response.text();
        expect(body, `/uploads/${path}`).not.toContain('root:');
        expect(body, `/uploads/${path}`).not.toContain(sentinel);
      }
      // Clé valide suivie de « / ». Contrat attachment-service.yaml, GET /uploads/{key}, point 1 :
      // correspondance totale de KeyPattern sur le chemin brut, toute clé hors motif → 404 HTML.
      // Écart constaté sur le pilote local de Symfony (famille DV-10 / D-ATT-13) : 301.
      const slashed = await request.get(`/uploads/${valid}/`, { maxRedirects: 0 });
      expect(await slashed.text(), `/uploads/${valid}/ : aucun octet du fichier`).not.toContain(
        sentinel,
      );
      expectAttachmentT1Backend(slashed);
      if (declaredAttachmentBackend() === 'attachment') {
        expect(slashed.status(), `/uploads/${valid}/`).toBe(404);
      } else if (declaredAttachmentBackend() === 'symfony') {
        annotate(
          'écart',
          'GET /uploads/<clé>/ répond 301 sur le pilote local de Symfony ; le contrat (attachment-service.yaml, /uploads/{key}, point 1) demande 404 (DV-10 / D-ATT-13).',
        );
        expect(slashed.status(), `/uploads/${valid}/ (écart Symfony)`).toBe(301);
      } else {
        annotateUndeclared(
          'E2E_ATTACHMENT_T1_BACKEND',
          'statut exact de /uploads/<clé>/ (404 attachment, écart 301 Symfony)',
        );
        expect([301, 404], `/uploads/${valid}/`).toContain(slashed.status());
      }
      // Toute méthode autre que GET/HEAD sur une clé valide : un refus 4xx (contrat : 404 ;
      // FrankenPHP : 405), jamais un succès ni une erreur serveur.
      const post = await request.post(attachment.url);
      expect(post.status()).toBeGreaterThanOrEqual(400);
      expect(post.status()).toBeLessThan(500);
      // La clé valide reste servie.
      expect((await request.get(attachment.url, { maxRedirects: 0 })).status()).toBe(200);
    },
  );
});

/** Ouvre la fiche (?card=) puis la visionneuse de la pièce jointe de ce nom. */
async function openViewer(page: Page, name: string) {
  await page.getByRole('link', { exact: true, name }).click();
  const viewer = page.getByRole('dialog', { name: `Aperçu de ${name}` });
  await expect(viewer).toBeVisible();
  return viewer;
}

async function openCard(page: Page, account: TestAccount, boardId: number, cardId: number) {
  await storeSession(page, account);
  await page.goto(`/boards/${boardId}?card=${cardId}`);
  await expect(cardModal(page)).toBeVisible();
}

test.describe('Pièces jointes — visionneuses de la fiche', () => {
  test(
    'SC-ATTACH-010 — texte, CSV, JSON et PDF s’ouvrent dans la visionneuse adaptée ; ← → naviguent, Échap ferme',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-010', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-010', 'Bob');
      const { boardId, card } = await seedCard(request, alice, 'Visionneuse 010', [
        { account: bob },
      ]);
      await page.goto('/');
      const png = await pngFile(page, 'image-010.png', 40, 30);
      const files: AttachmentRef[] = [];
      for (const f of [
        fileOf('texte-010.txt', 'text/plain', 'Ligne un du texte 010\nLigne deux'),
        fileOf('tableau-010.csv', 'text/csv', 'prenom,ville\nAda,Paris\nGrace,Lyon\n'),
        fileOf('donnees-010.json', 'application/json', '{"projet":"Taskora","etapes":[1,2]}'),
        pdfFile('rapport-010.pdf'),
        png,
      ]) {
        files.push(await attachFile(request, alice, card.id, f));
      }
      expect(files[4]).toMatchObject({ image: true, mime: 'image/png' });

      // Bob (simple membre) ouvre la fiche : mêmes aperçus.
      await openCard(page, bob, boardId, card.id);
      await expect(cardModal(page).locator('li.file:not(.pending)')).toHaveCount(5);

      let viewer = await openViewer(page, 'texte-010.txt');
      await expect(viewer.locator('pre')).toContainText('Ligne un du texte 010');
      await expect(viewer.locator('pre')).toContainText('Ligne deux');
      // Navigation au clavier d'une pièce jointe à l'autre (le focus reste dans la page : un
      // cadre PDF le garderait pour lui).
      const title = page.locator('tk-file-viewer .v-title b');
      const first = await title.textContent();
      await page.keyboard.press('ArrowRight');
      await expect.poll(() => title.textContent()).not.toBe(first);
      await page.keyboard.press('ArrowLeft');
      await expect.poll(() => title.textContent()).toBe(first);
      await page.keyboard.press('Escape');
      await expect(viewer).toHaveCount(0);

      viewer = await openViewer(page, 'tableau-010.csv');
      await expect(viewer.locator('table.grid th', { hasText: /^A$/ })).toBeVisible();
      await expect(viewer.getByRole('cell', { exact: true, name: 'Grace' })).toBeVisible();
      await expect(viewer.getByRole('cell', { exact: true, name: 'Lyon' })).toBeVisible();
      await page.keyboard.press('Escape');
      await expect(viewer).toHaveCount(0);

      viewer = await openViewer(page, 'donnees-010.json');
      await expect(viewer.locator('tk-json-node').first()).toContainText('projet');
      await expect(viewer.locator('tk-json-node').first()).toContainText('Taskora');
      await page.keyboard.press('Escape');
      await expect(viewer).toHaveCount(0);

      // Image : affichée depuis /uploads, réellement décodée.
      viewer = await openViewer(page, 'image-010.png');
      const image = viewer.locator('img');
      await expect(image).toHaveAttribute('src', files[4].url);
      await expect
        .poll(() => image.evaluate((img: HTMLImageElement) => img.naturalWidth))
        .toBeGreaterThan(0);
      await page.keyboard.press('Escape');
      await expect(viewer).toHaveCount(0);

      viewer = await openViewer(page, 'rapport-010.pdf');
      const frame = viewer.locator('iframe.doc');
      await expect(frame).toHaveAttribute(
        'src',
        /\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\/rapport-010\.pdf/,
      );
      // Le cadre PDF garde le focus clavier : fermeture par le bouton.
      await viewer.getByRole('button', { name: 'Fermer' }).click();
      await expect(viewer).toHaveCount(0);
    },
  );

  test(
    'SC-ATTACH-010 — e-mail EML : en-têtes et corps, HTML nettoyé dans un cadre isolé sans scripts, images distantes bloquées par défaut',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-010-eml', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Courriel 010');
      const html =
        '<html><body><h1>Titre du courriel</h1><p>Bonjour Bob</p>' +
        '<script>window.parent.__eml_script_ran = true; document.title = "pwn";</script>' +
        '<img src="https://tracker.example.invalid/pixel.png" alt="pixel distant">' +
        '<a href="javascript:window.parent.__eml_link = true">lien piégé</a></body></html>';
      const eml =
        'From: Ada <ada@example.com>\r\nTo: Bob <bob@example.com>\r\nSubject: Sujet 010 piégé\r\n' +
        'Date: Tue, 01 Dec 2026 10:00:00 +0100\r\nMIME-Version: 1.0\r\n' +
        `Content-Type: text/html; charset=utf-8\r\n\r\n${html}\r\n`;
      await attachFile(request, alice, card.id, fileOf('courriel-010.eml', 'message/rfc822', eml));

      // L'hôte distant du pixel est intercepté pour compter les requêtes réellement émises
      // (SC-ATTACH-010 : images distantes bloquées par défaut).
      let remoteRequests = 0;
      await page.route('https://tracker.example.invalid/**', async (route) => {
        remoteRequests += 1;
        await route.fulfill({
          body: '<svg xmlns="http://www.w3.org/2000/svg" width="8" height="8"/>',
          contentType: 'image/svg+xml',
        });
      });

      await openCard(page, alice, boardId, card.id);
      const viewer = await openViewer(page, 'courriel-010.eml');
      await expect(viewer.getByRole('heading', { name: 'Sujet 010 piégé' })).toBeVisible();
      await expect(viewer.getByText('Ada <ada@example.com>')).toBeVisible();
      await expect(viewer.getByText('Bob <bob@example.com>')).toBeVisible();

      const frameElement = viewer.locator('iframe.mail-body');
      await expect(frameElement).toBeVisible();
      // Cadre isolé : l'attribut doit exister (absent = tous les droits), sans droit de script ni
      // d'origine commune, et sans aucun jeton hors liste blanche.
      await expect(frameElement).toHaveAttribute('sandbox', /.*/);
      const sandbox = await frameElement.getAttribute('sandbox');
      expect(sandbox).not.toBeNull();
      expect(sandbox).not.toContain('allow-scripts');
      expect(sandbox).not.toContain('allow-same-origin');
      const allowed = ['allow-popups', 'allow-popups-to-escape-sandbox'];
      const tokens = sandbox!.toLowerCase().split(/\s+/).filter(Boolean);
      expect(tokens.filter((token) => !allowed.includes(token))).toEqual([]);
      const body = page.frameLocator('iframe.mail-body');
      await expect(body.getByRole('heading', { name: 'Titre du courriel' })).toBeVisible();
      await expect(body.getByText('Bonjour Bob')).toBeVisible();
      // Script retiré du document ; rien ne s'est exécuté.
      await expect(body.locator('script')).toHaveCount(0);
      expect(
        await page.evaluate(
          () => (window as unknown as Record<string, unknown>)['__eml_script_ran'],
        ),
      ).toBeUndefined();
      expect(await body.locator('body').evaluate((e) => e.ownerDocument.title)).not.toBe('pwn');
      // Lien javascript: neutralisé : le texte reste, sans aucune cible javascript:.
      const trap = body.locator('a', { hasText: 'lien piégé' });
      await expect(trap).toHaveCount(1);
      expect(await trap.getAttribute('href')).toBeNull();
      await expect(body.locator('[href^="javascript:" i]')).toHaveCount(0);
      // Images distantes bloquées par défaut : CSP du cadre sans http(s), image traitée par le
      // navigateur sans être chargée, aucune requête émise vers l'hôte distant.
      const csp = body.locator('meta[http-equiv="Content-Security-Policy"]');
      await expect(csp).toHaveAttribute('content', /(^|;)\s*img-src data:\s*(;|$)/);
      expect(await csp.getAttribute('content')).not.toMatch(/https?:/);
      const pixel = body.locator('img[alt="pixel distant"]');
      await expect(pixel).toHaveAttribute('src', 'https://tracker.example.invalid/pixel.png');
      await expect.poll(() => pixel.evaluate((img: HTMLImageElement) => img.complete)).toBe(true);
      expect(await pixel.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(0);
      expect(remoteRequests, 'requêtes distantes avant autorisation').toBe(0);
      await expect(viewer.getByText('Les images externes sont masquées')).toBeVisible();
      // Après autorisation, l'image est demandée et chargée (preuve que le compteur voit le cadre).
      await viewer.getByRole('button', { name: 'Afficher les images' }).click();
      await expect
        .poll(() => remoteRequests, { message: 'requêtes distantes après autorisation' })
        .toBeGreaterThanOrEqual(1);
      await expect
        .poll(() => pixel.evaluate((img: HTMLImageElement) => img.naturalWidth))
        .toBeGreaterThan(0);
    },
  );

  test(
    'SC-ATTACH-010 — le bouton Télécharger de la fiche enregistre le fichier sous le nom de la pièce jointe, octets identiques',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-006-ui', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Téléchargement');
      const name = 'Relevé de février.txt';
      const text = 'Relevé : 1 234,50 € — accents é è à';
      const attachment = await attachFile(
        request,
        alice,
        card.id,
        fileOf(name, 'text/plain', text),
      );
      await expectServedName(request, attachment.url, name);

      await openCard(page, alice, boardId, card.id);
      const row = cardModal(page).locator('li.file', { hasText: name });
      const pending = page.waitForEvent('download');
      await row.getByRole('link', { name: 'Télécharger' }).click();
      const download = await pending;
      expect(download.suggestedFilename()).toBe(name);
      const saved = await download.path();
      expect(readFileSync(saved, 'utf8')).toBe(text);
    },
  );
});

// Les routes de la fiche (liste) sont lues par l'application elle-même : l'amont est contrôlé
// quand il est déclaré.
test(
  'SC-ATTACH-017 — la fiche d’un membre liste ses pièces jointes ; l’amont de la liste est celui déclaré',
  { tag: '@attachment' },
  async ({ request }) => {
    const alice = await createBoardAccount(request, 'SC-ATTACH-017-liste', 'Alice');
    const bob = await createBoardAccount(request, 'SC-ATTACH-017-liste', 'Bob');
    const { card } = await seedCard(request, alice, 'Liste 017', [{ account: bob }]);
    await attachFile(request, alice, card.id, fileOf('un.txt', 'text/plain', '1'));
    await attachFile(request, alice, card.id, fileOf('deux.txt', 'text/plain', '2'));
    const response = await raw(request, bob, 'GET', `/api/cards/${card.id}/attachments`);
    expect(response.status()).toBe(200);
    expectAttachmentT2Backend(response);
    const list = (await response.json()) as AttachmentRef[];
    expect(list.map((a) => a.name).sort()).toEqual(['deux.txt', 'un.txt']);
    for (const a of list) {
      expect(a.uploader).toMatchObject({ id: alice.user.id });
      expect(a.url).toMatch(/^\/uploads\//);
    }
    // Jeton absent : 401.
    expect((await request.get(`/api/cards/${card.id}/attachments`)).status()).toBe(401);
  },
);
