import { APIResponse, expect, Page, test } from '@playwright/test';

import { TestAccount } from './support/accounts';
import {
  activityData,
  attachFile,
  AttachmentRef,
  cardDetail,
  expectServedName,
  fileOf,
  getContent,
  isNosniff,
  jpegFile,
  listAttachments,
  pdfFile,
  postAttachment,
  postUpload,
  seedCard,
} from './support/attach';
import { bearer, confirmDialog, createBoardAccount, expectToast, waitApi } from './support/boards';
import { cardModal, filePayload, pngFile } from './support/cards';
import { expectAttachmentT2Backend, raw } from './support/notif-attach';
import { storeSession } from './support/session';

// Écriture des pièces jointes (docs/specs/attachments.md SC-ATTACH-001 à 005, 011 à 014 ; contrat
// attachment-service.yaml, tranche T2). Renommer ou supprimer le fichier d'un autre : 403
// (E3, D-ATT-6 = b).

/** Fiche ouverte (?card=) avec la session du compte. */
async function openCard(page: Page, account: TestAccount, boardId: number, cardId: number) {
  await storeSession(page, account);
  await page.goto(`/boards/${boardId}?card=${cardId}`);
  await expect(cardModal(page)).toBeVisible();
}

function fileRow(page: Page, name: string) {
  return cardModal(page).locator('li.file:not(.pending)', { hasText: name });
}

/** Retient les envois de pièces jointes jusqu'à `release()` (progression observable). */
async function holdUploads(page: Page, cardId: number): Promise<() => void> {
  let release!: () => void;
  const gate = new Promise<void>((resolve) => (release = resolve));
  await page.route(`**/api/cards/${cardId}/attachments`, async (route) => {
    if (route.request().method() === 'POST') await gate;
    await route.continue();
  });
  return release;
}

/** PDF réel de la taille demandée (en-tête valide, remplissage en commentaires). */
function bigPdf(name: string, bytes: number) {
  const head = pdfFile(name);
  const filler = `% ${'x'.repeat(78)}\n`.repeat(Math.ceil(bytes / 81));
  return fileOf(name, 'application/pdf', atob(head.base64) + filler);
}

test.describe('Pièces jointes — envoi', () => {
  test(
    'SC-ATTACH-001 — « Pièce jointe » : PDF de 2 Mo avec barre de progression, 201 {name, mime, ext, url /uploads/AAAA/MM/<hex>/Rapport-final.pdf}, activité « attachment », compteur +1',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-001', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Envoi 001');
      const sent = bigPdf('Rapport final.pdf', 2 * 1024 * 1024);
      const size = atob(sent.base64).length;
      expect(size).toBeGreaterThanOrEqual(2 * 1024 * 1024);

      await openCard(page, alice, boardId, card.id);
      const release = await holdUploads(page, card.id);
      await page.locator('#card-attach-input').setInputFiles(filePayload(sent));
      await expect(
        cardModal(page).getByRole('progressbar', { name: 'Envoi de Rapport final.pdf' }),
      ).toBeVisible();
      const created = waitApi(page, 'POST', `/api/cards/${card.id}/attachments`);
      release();
      const response = await created;
      expect(response.status()).toBe(201);
      expectAttachmentT2Backend(response);
      const attachment = (await response.json()) as AttachmentRef;
      expect(attachment).toMatchObject({
        commentId: null,
        ext: 'pdf',
        image: false,
        mime: 'application/pdf',
        name: 'Rapport final.pdf',
        size,
        uploader: { id: alice.user.id },
      });
      expect(attachment.url).toMatch(/^\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\/Rapport-final\.pdf$/);

      // Barre retirée, pièce jointe listée, compteur à jour après rechargement.
      await expect(cardModal(page).getByRole('progressbar')).toHaveCount(0);
      await expect(fileRow(page, 'Rapport final.pdf')).toBeVisible();
      const detail = await cardDetail(request, alice, card.id);
      expect(detail.attachmentCount).toBe(1);
      expect(detail.attachments.map((a) => a.id)).toEqual([attachment.id]);
      expect(await activityData(request, alice, card.id, 'attachment')).toEqual([
        { name: 'Rapport final.pdf' },
      ]);
      // L'objet est bien stocké : /uploads/<clé> le sert, de la taille envoyée.
      const stored = await request.get(attachment.url, { maxRedirects: 0 });
      expect(stored.status()).toBe(200);
      expect((await stored.body()).length).toBe(size);
    },
  );

  test(
    'SC-ATTACH-001 — un simple membre peut joindre ; sans jeton 401 ; carte inexistante 404',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-001-droits', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-001-droits', 'Bob');
      const { card } = await seedCard(request, alice, 'Droits 001', [{ account: bob }]);

      const attachment = await attachFile(request, bob, card.id, pdfFile('Mémo de Bob.pdf'));
      expect(attachment.uploader).toMatchObject({ id: bob.user.id });
      expect(attachment.name).toBe('Mémo de Bob.pdf');

      const anonymous = await request.post(`/api/cards/${card.id}/attachments`, {
        multipart: { file: filePayload(pdfFile('anonyme.pdf')) },
      });
      expect(anonymous.status()).toBe(401);
      const unknown = await postAttachment(request, bob, 2_000_000_000, pdfFile('x.pdf'));
      expect(unknown.status()).toBe(404);
      expect((await listAttachments(request, bob, card.id)).map((a) => a.name)).toEqual([
        'Mémo de Bob.pdf',
      ]);
    },
  );

  test(
    'SC-ATTACH-002 — limites d’envoi : champ file absent → 400 « Fichier manquant ou trop volumineux (100 Mo max). » (carte et /api/uploads) ; un fichier de plus de 100 Mo est refusé par la fiche sans requête (voir SC-ATTACH-014)',
    { tag: '@attachment' },
    async ({ request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-002', 'Alice');
      const { card } = await seedCard(request, alice, 'Limites 002');
      const missing = 'Fichier manquant ou trop volumineux (100 Mo max).';

      const onCard = await request.post(`/api/cards/${card.id}/attachments`, {
        headers: bearer(alice),
        multipart: { autre: 'valeur' },
      });
      expect(onCard.status()).toBe(400);
      expect(await onCard.json()).toEqual({ error: missing });
      const onUploads = await request.post('/api/uploads', {
        headers: bearer(alice),
        multipart: { autre: 'valeur' },
      });
      expect(onUploads.status()).toBe(400);
      expect(await onUploads.json()).toEqual({ error: missing });
      // Aucune pièce jointe créée par les refus.
      expect(await listAttachments(request, alice, card.id)).toEqual([]);
    },
  );

  test(
    'SC-ATTACH-003 — type détecté sur le contenu : HTML nommé photo.png stocké en .bin, JPEG nommé image.jpeg.exe stocké en .jpg et image, PDF conservé, SVG jamais reconnu comme image ; contenu actif sous nosniff et CSP, SVG jamais affiché',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-003', 'Alice');
      const { card } = await seedCard(request, alice, 'Types 003');
      await page.goto('/');
      const html = fileOf('photo.png', 'image/png', '<html><script>alert("x")</script></html>');
      const svg = fileOf(
        'logo.svg',
        'image/svg+xml',
        '<svg xmlns="http://www.w3.org/2000/svg"><script>alert(1)</script></svg>',
      );
      const jpeg = await jpegFile(page, 'image.jpeg.exe');
      const pdf = pdfFile('doc.pdf');

      const fake = await attachFile(request, alice, card.id, html);
      expect(fake.url, 'faux PNG : extension remplacée').toMatch(/\.bin$/);
      expect(fake.image).toBe(false);
      expect(fake.name).toBe('photo.png');

      const vector = await attachFile(request, alice, card.id, svg);
      expect(vector.image, 'un SVG n’est jamais une image affichable').toBe(false);
      expect(vector.url).toMatch(/\.svg$/);

      const photo = await attachFile(request, alice, card.id, jpeg);
      expect(photo.url, 'vrai JPEG : extension forcée').toMatch(/\.jpg$/);
      expect(photo.image).toBe(true);
      expect(photo.mime).toBe('image/jpeg');

      const document = await attachFile(request, alice, card.id, pdf);
      expect(document.url).toMatch(/\/doc\.pdf$/);
      expect(document).toMatchObject({ image: false, mime: 'application/pdf' });

      // Diffusion : le faux PNG est servi comme téléchargement neutre ; le JPEG et le PDF avec
      // leur type ; tout contenu (actif compris) sous nosniff et CSP « default-src 'none' ».
      const served = async (a: AttachmentRef) => request.get(a.url, { maxRedirects: 0 });
      const fakeResponse = await served(fake);
      expect(fakeResponse.status()).toBe(200);
      expect(fakeResponse.headers()['content-type']).toBe('application/octet-stream');
      expect((await served(photo)).headers()['content-type']).toBe('image/jpeg');
      expect((await served(document)).headers()['content-type']).toMatch(/^application\/pdf/);
      for (const a of [fake, vector, photo, document]) {
        const headers = (await served(a)).headers();
        expect(isNosniff(headers['x-content-type-options']), a.url).toBe(true);
        expect(headers['content-security-policy'], a.url).toBe(
          "default-src 'none'; img-src 'self'",
        );
      }
      // Jamais de SVG affiché (contrat, SC-ATTACH-003).
      const headers = (await served(vector)).headers();
      expect(headers['content-type']).toBe('application/octet-stream');
      expect(headers['content-disposition']).toMatch(/^attachment/);
    },
  );

  test(
    'SC-ATTACH-005 — miniature : une image de plus de 640 px a une miniature WebP servie, une petite image n’en a pas',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-005', 'Alice');
      const { card } = await seedCard(request, alice, 'Miniatures 005');
      await page.goto('/');
      const large = await attachFile(
        request,
        alice,
        card.id,
        await pngFile(page, 'grande-005.png', 1600, 1000),
      );
      const small = await attachFile(
        request,
        alice,
        card.id,
        await pngFile(page, 'petite-005.png', 64, 48),
      );
      expect(large.image).toBe(true);
      expect(large.thumbUrl, 'miniature de l’image de 1600×1000').toMatch(
        /^\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\/[^/]+\.webp$/,
      );
      const thumb = await request.get(large.thumbUrl!, { maxRedirects: 0 });
      expect(thumb.status()).toBe(200);
      expect(thumb.headers()['content-type']).toBe('image/webp');
      expect(small.image).toBe(true);
      expect(small.thumbUrl).toBeNull();
    },
  );

  test(
    'SC-ATTACH-014 — trois fichiers glissés sur la fiche dont un de 120 Mo : deux envois avec barre de progression, un refus avec message ; un dépôt hors zone n’ouvre pas le fichier',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-014', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Dépôt 014');
      await openCard(page, alice, boardId, card.id);
      // La coquille de la fiche est visible avant son contenu : un dépôt émis trop tôt est perdu.
      await expect(
        cardModal(page).getByRole('button', { name: 'Glissez des fichiers ici ou parcourez' }),
      ).toBeVisible();
      const release = await holdUploads(page, card.id);
      const posted: number[] = [];
      page.on('response', (r) => {
        if (
          r.request().method() === 'POST' &&
          new URL(r.url()).pathname === `/api/cards/${card.id}/attachments`
        )
          posted.push(r.status());
      });

      // Le fichier de 120 Mo n'existe qu'en références vers un même bloc de 1 Mo : aucune copie.
      const files = await page.evaluateHandle(() => {
        const data = new DataTransfer();
        const block = new Blob([new Uint8Array(1024 * 1024)]);
        data.items.add(
          new File(
            Array.from({ length: 120 }, () => block),
            'gros-014.bin',
            { type: 'application/octet-stream' },
          ),
        );
        data.items.add(new File(['un'], 'un-014.txt', { type: 'text/plain' }));
        data.items.add(new File(['deux'], 'deux-014.txt', { type: 'text/plain' }));
        return data;
      });
      const modal = cardModal(page);
      // Le toast ne reste que 3,8 s : l'observation démarre avant le dépôt.
      const refused = expectToast(page, '« gros-014.bin » dépasse 100 Mo.');
      for (const type of ['dragenter', 'dragover', 'drop']) {
        await modal.dispatchEvent(type, { dataTransfer: files });
      }
      await refused;
      await expect(modal.getByRole('progressbar')).toHaveCount(2);
      await expect(modal.getByRole('progressbar', { name: 'Envoi de un-014.txt' })).toBeVisible();
      await expect(modal.getByRole('progressbar', { name: 'Envoi de deux-014.txt' })).toBeVisible();
      release();

      await expect.poll(() => posted).toEqual([201, 201]);
      await expect(modal.getByRole('progressbar')).toHaveCount(0);
      await expect(fileRow(page, 'un-014.txt')).toBeVisible();
      await expect(fileRow(page, 'deux-014.txt')).toBeVisible();
      const detail = await cardDetail(request, alice, card.id);
      expect(detail.attachments.map((a) => a.name).sort()).toEqual(['deux-014.txt', 'un-014.txt']);
      expect(detail.attachmentCount).toBe(2);

      // Dépôt hors de la fiche (sur le fond du tableau) : l'application neutralise l'ouverture du
      // fichier par le navigateur et n'envoie rien.
      const before = page.url();
      const prevented = await page.evaluate(() => {
        const data = new DataTransfer();
        data.items.add(new File(['x'], 'hors-zone.txt', { type: 'text/plain' }));
        const over = new DragEvent('dragover', {
          bubbles: true,
          cancelable: true,
          dataTransfer: data,
        });
        document.body.dispatchEvent(over);
        const drop = new DragEvent('drop', { bubbles: true, cancelable: true, dataTransfer: data });
        document.body.dispatchEvent(drop);
        return [over.defaultPrevented, drop.defaultPrevented];
      });
      expect(prevented).toEqual([true, true]);
      expect(page.url()).toBe(before);
      expect(posted).toEqual([201, 201]);
      expect((await listAttachments(request, alice, card.id)).length).toBe(2);
    },
  );

  test(
    'SC-ATTACH-071 — 50 fichiers déposés d’un coup : tous enregistrés, trois envois à la fois au plus ; un refus 429 est repris, un fichier annulé n’est pas envoyé',
    { tag: '@attachment' },
    async ({ page, request }) => {
      test.setTimeout(120_000);
      const alice = await createBoardAccount(request, 'SC-ATTACH-071', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Dépôt 071');
      const path = `/api/cards/${card.id}/attachments`;
      // Compté dans la page : Playwright peut annoncer la fin d'un envoi après le départ du suivant.
      await page.addInitScript((path) => {
        const uploads = { most: 0, running: 0 };
        Object.assign(window, { uploads });
        const paths = new WeakMap<XMLHttpRequest, string>();
        const { open, send } = XMLHttpRequest.prototype;
        XMLHttpRequest.prototype.open = function (method: string, url: string | URL) {
          paths.set(this, `${method} ${new URL(url, location.href).pathname}`);
          open.call(this, method, url, true);
        };
        XMLHttpRequest.prototype.send = function (body) {
          if (paths.get(this) === `POST ${path}`) {
            uploads.most = Math.max(uploads.most, ++uploads.running);
            this.addEventListener('readystatechange', () => {
              if (this.readyState === XMLHttpRequest.DONE) uploads.running--;
            });
          }
          send.call(this, body);
        };
      }, path);
      const counted = () =>
        page.evaluate(
          () => (window as unknown as { uploads: { most: number; running: number } }).uploads,
        );
      await openCard(page, alice, boardId, card.id);
      const modal = cardModal(page);
      await expect(
        modal.getByRole('button', { name: 'Glissez des fichiers ici ou parcourez' }),
      ).toBeVisible();

      let refused = 0;
      let release!: () => void;
      const gate = new Promise<void>((resolve) => (release = resolve));
      await page.route(`**${path}`, async (route) => {
        if (route.request().method() !== 'POST') return route.continue();
        await gate;
        // Le premier envoi reçoit le refus de nginx ; tous les autres vont au vrai serveur.
        if (!refused++)
          return route.fulfill({
            headers: { 'Retry-After': '1' },
            json: { error: 'Trop de requêtes. Réessayez dans quelques secondes.' },
            status: 429,
          });
        return route.continue();
      });

      const files = await page.evaluateHandle(() => {
        const data = new DataTransfer();
        for (let i = 1; i <= 51; i++)
          data.items.add(new File([`${i} `.repeat(8000)], `lot-${i}.txt`, { type: 'text/plain' }));
        return data;
      });
      for (const type of ['dragenter', 'dragover', 'drop'])
        await modal.dispatchEvent(type, { dataTransfer: files });
      await expect(modal.getByRole('progressbar')).toHaveCount(51);
      await expect.poll(async () => (await counted()).running).toBe(3);
      await modal.getByRole('button', { name: 'Annuler l’envoi de lot-51.txt' }).click();
      await expect(modal.getByRole('progressbar')).toHaveCount(50);
      release();

      await expect(modal.getByRole('progressbar')).toHaveCount(0, { timeout: 90_000 });
      const names = (await listAttachments(request, alice, card.id)).map((a) => a.name);
      expect(names.sort()).toEqual(Array.from({ length: 50 }, (_, i) => `lot-${i + 1}.txt`).sort());
      expect(await counted()).toEqual({ most: 3, running: 0 });
    },
  );

  test(
    'SC-ATTACH-004 — POST /api/uploads : 201 {url, name, mime, size, image:true} pour toute personne connectée (aucun tableau), 401 sans jeton, URL utilisable aussitôt',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const dave = await createBoardAccount(request, 'SC-ATTACH-004', 'Dave');
      await page.goto('/');
      const image = await pngFile(page, 'colle-004.png', 120, 80);
      const response = await postUpload(request, dave, image);
      expect(response.status()).toBe(201);
      expectAttachmentT2Backend(response);
      const stored = (await response.json()) as {
        image: boolean;
        mime: string;
        name: string;
        size: number;
        url: string;
      };
      expect(stored).toMatchObject({ image: true, mime: 'image/png', name: 'colle-004.png' });
      expect(stored.url).toMatch(
        /^\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\.png$|^\/uploads\/\d{4}\/\d{2}\/[a-f0-9]{32}\/[^/]+\.png$/,
      );
      expect(stored.size).toBe(atob(image.base64).length);
      // URL utilisable immédiatement, sans authentification.
      const fetched = await request.get(stored.url, { maxRedirects: 0 });
      expect(fetched.status()).toBe(200);
      expect(fetched.headers()['content-type']).toBe('image/png');

      const file = await postUpload(request, dave, fileOf('note-004.txt', 'text/plain', 'bonjour'));
      expect(file.status()).toBe(201);
      expect(await file.json()).toMatchObject({
        image: false,
        mime: 'text/plain',
        name: 'note-004.txt',
      });

      const anonymous = await postUpload(request, null, image);
      expect(anonymous.status()).toBe(401);
    },
  );

  test(
    'SC-ATTACH-004 — image collée dans la description de la fiche : POST /api/uploads 201, image affichée dans l’éditeur puis dans la fiche enregistrée',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-004-ui', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Description 004');
      await openCard(page, alice, boardId, card.id);
      await cardModal(page)
        .getByRole('button', { name: /Ajoutez une description/ })
        .click();
      const box = cardModal(page).locator('tk-rich-editor').getByRole('textbox');
      await expect(box).toBeVisible();
      await box.pressSequentially('Capture 004 ');

      const uploaded = waitApi(page, 'POST', '/api/uploads');
      await box.evaluate(async (element) => {
        const canvas = document.createElement('canvas');
        canvas.width = 64;
        canvas.height = 48;
        const context = canvas.getContext('2d')!;
        context.fillStyle = '#0ea5e9';
        context.fillRect(0, 0, 64, 48);
        const blob = await new Promise<Blob>((resolve) =>
          canvas.toBlob((b) => resolve(b!), 'image/png'),
        );
        const data = new DataTransfer();
        data.items.add(new File([blob], 'colle-description.png', { type: 'image/png' }));
        element.dispatchEvent(
          new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: data }),
        );
      });
      const response = await uploaded;
      expect(response.status()).toBe(201);
      expectAttachmentT2Backend(response);
      const stored = (await response.json()) as { image: boolean; url: string };
      expect(stored.image).toBe(true);
      await expect(box.locator('img')).toHaveAttribute('src', stored.url);

      const saved = waitApi(page, 'PATCH', `/api/cards/${card.id}`);
      await box.press('ControlOrMeta+Enter');
      expect((await saved).status()).toBe(200);
      const detail = await cardDetail(request, alice, card.id);
      expect(detail.description).toContain(`src="${stored.url}"`);

      // Rechargée : l'image est affichée et réellement décodée.
      await page.reload();
      await expect(cardModal(page)).toBeVisible();
      const shown = cardModal(page).locator('img[src="' + stored.url + '"]');
      await expect(shown).toBeVisible();
      await expect
        .poll(() => shown.evaluate((img: HTMLImageElement) => img.naturalWidth))
        .toBeGreaterThan(0);
    },
  );
});

test.describe('Pièces jointes — renommer, droits, supprimer', () => {
  test(
    'SC-ATTACH-011 — renommer « rapport.pdf » en « Rapport final » : nom Rapport final.pdf (extension conservée), téléchargement sous ce nom ; autre extension conservée ; nom vide refusé',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-011', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-011', 'Bob');
      const { boardId, card } = await seedCard(request, alice, 'Renommer 011', [{ account: bob }]);
      const sent = pdfFile('rapport.pdf');
      const attachment = await attachFile(request, bob, card.id, sent);

      // Bob renomme depuis la fiche.
      await openCard(page, bob, boardId, card.id);
      await expect(fileRow(page, 'rapport.pdf')).toBeVisible();
      // La ligne n'est plus retrouvée par son texte pendant la saisie (champ à la place du nom).
      const row = cardModal(page).locator('li.file:not(.pending)').first();
      await row.getByRole('button', { name: 'Renommer' }).click();
      const input = row.getByRole('textbox', { name: 'Nom de la pièce jointe' });
      await input.fill('Rapport final');
      const renamed = waitApi(page, 'PATCH', `/api/attachments/${attachment.id}`);
      await input.press('Enter');
      const response = await renamed;
      expect(response.status()).toBe(200);
      expectAttachmentT2Backend(response);
      expect(await response.json()).toMatchObject({ id: attachment.id, name: 'Rapport final.pdf' });
      await expect(fileRow(page, 'Rapport final.pdf')).toBeVisible();
      await page.reload();
      await expect(fileRow(page, 'Rapport final.pdf')).toBeVisible();
      expect((await listAttachments(request, bob, card.id)).map((a) => a.name)).toEqual([
        'Rapport final.pdf',
      ]);

      // Le téléchargement de la fiche porte le nouveau nom.
      const pending = page.waitForEvent('download');
      await fileRow(page, 'Rapport final.pdf').getByRole('link', { name: 'Télécharger' }).click();
      expect((await pending).suggestedFilename()).toBe('Rapport final.pdf');
      // Et l'amont le sert sous ce nom (l'attribut download du front ne le prouve pas).
      await expectServedName(request, attachment.url, 'Rapport final.pdf');

      // Autre extension : conservée telle quelle ; nom vide : 400 sans effet.
      const other = await raw(request, bob, 'PATCH', `/api/attachments/${attachment.id}`, {
        name: 'final.docx',
      });
      expect(other.status()).toBe(200);
      expect(await other.json()).toMatchObject({ name: 'final.docx' });
      for (const name of ['', '   ']) {
        const empty = await raw(request, bob, 'PATCH', `/api/attachments/${attachment.id}`, {
          name,
        });
        expect(empty.status(), `nom « ${name} »`).toBe(400);
      }
      expect((await listAttachments(request, bob, card.id)).map((a) => a.name)).toEqual([
        'final.docx',
      ]);
      // Le contenu n'a pas changé.
      const content = await getContent(request, bob, attachment.id);
      expect(content.status()).toBe(200);
    },
  );

  test(
    'SC-ATTACH-012 — le fichier de Bob : Carla (membre) ne peut ni le renommer ni le supprimer (403) et la fiche masque ces actions ; Bob, un admin et le propriétaire le peuvent',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-012', 'Alice');
      const bob = await createBoardAccount(request, 'SC-ATTACH-012', 'Bob');
      const carla = await createBoardAccount(request, 'SC-ATTACH-012', 'Carla');
      const dave = await createBoardAccount(request, 'SC-ATTACH-012', 'Dave');
      const { boardId, card } = await seedCard(request, alice, 'Droits 012', [
        { account: bob },
        { account: carla },
        { account: dave, role: 'admin' },
      ]);
      const ofBob = await attachFile(request, bob, card.id, pdfFile('de-bob.pdf'));
      const ofCarla = await attachFile(request, carla, card.id, pdfFile('de-carla.pdf'));

      // Fiche de Carla : les actions n'existent que sur son propre fichier.
      await openCard(page, carla, boardId, card.id);
      const bobRow = fileRow(page, 'de-bob.pdf');
      await expect(bobRow).toBeVisible();
      await expect(bobRow.getByRole('link', { name: 'Télécharger' })).toBeVisible();
      await expect(bobRow.getByRole('button', { name: 'Renommer' })).toHaveCount(0);
      await expect(bobRow.getByRole('button', { name: 'Supprimer' })).toHaveCount(0);
      const carlaRow = fileRow(page, 'de-carla.pdf');
      await expect(carlaRow.getByRole('button', { name: 'Renommer' })).toBeVisible();
      await expect(carlaRow.getByRole('button', { name: 'Supprimer' })).toBeVisible();

      // Même refus côté serveur, sans effet (E3, D-ATT-6 = b).
      const rename = await raw(request, carla, 'PATCH', `/api/attachments/${ofBob.id}`, {
        name: 'pirate.pdf',
      });
      expect(rename.status()).toBe(403);
      const remove = await raw(request, carla, 'DELETE', `/api/attachments/${ofBob.id}`);
      expect(remove.status()).toBe(403);
      const unchanged = await listAttachments(request, alice, card.id);
      expect(unchanged.map((a) => a.name).sort()).toEqual(['de-bob.pdf', 'de-carla.pdf']);

      // Fiche d'un administrateur : actions visibles sur le fichier de Bob.
      await openCard(page, dave, boardId, card.id);
      await expect(
        fileRow(page, 'de-bob.pdf').getByRole('button', { name: 'Renommer' }),
      ).toBeVisible();
      await expect(
        fileRow(page, 'de-bob.pdf').getByRole('button', { name: 'Supprimer' }),
      ).toBeVisible();

      // L'administrateur renomme (200), le propriétaire supprime celui de Carla (204), Bob le sien.
      const byAdmin = await raw(request, dave, 'PATCH', `/api/attachments/${ofBob.id}`, {
        name: 'revu.pdf',
      });
      expect(byAdmin.status()).toBe(200);
      expect(await byAdmin.json()).toMatchObject({ name: 'revu.pdf' });
      const byOwner = await raw(request, alice, 'DELETE', `/api/attachments/${ofCarla.id}`);
      expect(byOwner.status()).toBe(204);
      const byAuthor = await raw(request, bob, 'DELETE', `/api/attachments/${ofBob.id}`);
      expect(byAuthor.status()).toBe(204);
      expect(await listAttachments(request, alice, card.id)).toEqual([]);
    },
  );

  test(
    'SC-ATTACH-013 — supprimer l’image de couverture : confirmation, 204, plus de couverture, activité attachment_removed, original et miniature n’existent plus',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-013', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Suppression 013');
      await page.goto('/');
      const cover = await attachFile(
        request,
        alice,
        card.id,
        await pngFile(page, 'couverture-013.png', 1600, 1000),
      );
      expect(cover.thumbUrl).not.toBeNull();
      const thumbUrl = cover.thumbUrl!;
      const setCover = await raw(request, alice, 'PATCH', `/api/cards/${card.id}`, {
        coverAttachmentId: cover.id,
      });
      expect(setCover.status()).toBe(200);
      expect((await cardDetail(request, alice, card.id)).coverAttachmentId).toBe(cover.id);
      expect((await request.get(cover.url, { maxRedirects: 0 })).status()).toBe(200);
      expect((await request.get(thumbUrl, { maxRedirects: 0 })).status()).toBe(200);

      await openCard(page, alice, boardId, card.id);
      await fileRow(page, 'couverture-013.png').getByRole('button', { name: 'Supprimer' }).click();
      const dialog = confirmDialog(page, 'Supprimer la pièce jointe ?');
      await expect(dialog).toContainText('« couverture-013.png » sera supprimée définitivement.');
      const removed = waitApi(page, 'DELETE', `/api/attachments/${cover.id}`);
      await dialog.getByRole('button', { name: 'Supprimer' }).click();
      const response = await removed;
      expect(response.status()).toBe(204);
      expectAttachmentT2Backend(response);
      await expect(fileRow(page, 'couverture-013.png')).toHaveCount(0);

      const detail = await cardDetail(request, alice, card.id);
      expect(detail.attachments).toEqual([]);
      expect(detail.attachmentCount).toBe(0);
      expect(detail.coverAttachmentId).toBeNull();
      expect(detail.coverImage).toBeNull();
      expect(await activityData(request, alice, card.id, 'attachment_removed')).toEqual([
        { name: 'couverture-013.png' },
      ]);
      // Original et miniature supprimés du stockage.
      await expect
        .poll(async () => (await request.get(cover.url, { maxRedirects: 0 })).status())
        .toBe(404);
      await expect
        .poll(async () => (await request.get(thumbUrl, { maxRedirects: 0 })).status())
        .toBe(404);
      // Deuxième suppression : la pièce jointe n'existe plus.
      const again: APIResponse = await raw(
        request,
        alice,
        'DELETE',
        `/api/attachments/${cover.id}`,
      );
      expect(again.status()).toBe(404);
    },
  );

  test(
    'SC-ATTACH-013 — pièce jointe issue d’un commentaire : « Retirer » la délie de la liste (204) mais l’original reste servi et visible dans le commentaire',
    { tag: '@attachment' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-ATTACH-013-com', 'Alice');
      const { boardId, card } = await seedCard(request, alice, 'Commentaire 013');
      await page.goto('/');
      const upload = await postUpload(
        request,
        alice,
        await pngFile(page, 'dans-commentaire.png', 64, 48),
      );
      expect(upload.status()).toBe(201);
      const stored = (await upload.json()) as { url: string };
      const posted = await raw(request, alice, 'POST', `/api/cards/${card.id}/comments`, {
        content: `<p>Voir <img src="${stored.url}" alt="dans-commentaire.png"></p>`,
      });
      expect(posted.status()).toBe(201);
      const commentId = ((await posted.json()) as { id: number }).id;
      const listed = await listAttachments(request, alice, card.id);
      expect(listed).toHaveLength(1);
      expect(listed[0]).toMatchObject({ commentId, name: 'dans-commentaire.png', url: stored.url });

      await openCard(page, alice, boardId, card.id);
      await fileRow(page, 'dans-commentaire.png')
        .getByRole('button', { name: 'Supprimer' })
        .click();
      const dialog = confirmDialog(page, 'Retirer la pièce jointe ?');
      await expect(dialog).toContainText('reste visible dans son commentaire');
      const removed = waitApi(page, 'DELETE', `/api/attachments/${listed[0].id}`);
      await dialog.getByRole('button', { name: 'Retirer' }).click();
      expect((await removed).status()).toBe(204);
      await expect(fileRow(page, 'dans-commentaire.png')).toHaveCount(0);

      expect(await listAttachments(request, alice, card.id)).toEqual([]);
      // L'original reste sur le stockage : le commentaire l'affiche toujours.
      const original = await request.get(stored.url, { maxRedirects: 0 });
      expect(original.status()).toBe(200);
      await page.reload();
      const image = cardModal(page).locator(`.feed article.comment img[src="${stored.url}"]`);
      await expect(image).toBeVisible();
      await expect
        .poll(() => image.evaluate((img: HTMLImageElement) => img.naturalWidth))
        .toBeGreaterThan(0);
    },
  );
});
