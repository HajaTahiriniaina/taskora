import { expect, Page } from '@playwright/test';

import { createBoardAccount, waitApi } from './support/boards';
import {
  activitiesOfType,
  addMember,
  api,
  attach,
  boardWithLists,
  byT2,
  call,
  CardDetailDto,
  cardModal,
  cardTile,
  createCard,
  expectError,
  expectNoMarker,
  expectNotificationsExactly,
  expectT2Upstream,
  filePayload,
  getCard,
  gotoCard,
  listCards,
  openCardByUrl,
  patchCard,
  pngFile,
  reloadBoard,
  test,
  textFile,
  uploadFile,
  waitNotifications,
} from './support/cards';

// Échéance, achèvement, couverture et rendu de la description (docs/specs/cards.md,
// phase-3-board-service.md §7.3), tranche T2.

const BAD_COVER = 'Seule une image jointe à cette carte peut servir de couverture.';

function dueInput(page: Page) {
  return cardModal(page).getByLabel('Date limite', { exact: true });
}

/** Saisit l'échéance dans le sélecteur de la fiche (« '' » : bouton « Retirer »). */
async function chooseDue(page: Page, cardId: number, value: string) {
  const patched = waitApi(page, 'PATCH', `/api/cards/${cardId}`);
  if (value) await dueInput(page).fill(value);
  else await cardModal(page).getByRole('button', { name: 'Retirer la date limite' }).click();
  const response = await patched;
  expect(response.status()).toBe(200);
  expectT2Upstream(response);
  return {
    sent: response.request().postDataJSON() as { dueDate: null | string },
    stored: ((await response.json()) as CardDetailDto).dueDate,
  };
}

test.describe('Échéance des cartes', () => {
  test.use({ timezoneId: 'Europe/Paris' });

  test(
    'SC-CARD-013 — sélecteur de date de la fiche : échéance enregistrée, activités due_set / due_removed, notification card_due ; même date renvoyée (E32 selon l’amont)',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-013', 'Alice');
      const bob = await createBoardAccount(request, 'SC-CARD-013', 'Bob');
      const { board, lists } = await boardWithLists(request, alice, ['À faire', 'Témoins']);
      await addMember(request, alice, board.id, bob);
      const card = await createCard(request, alice, lists[0].id, 'Livraison');
      await api(request, alice, 'POST', `/api/cards/${card.id}/assignees`, 200, {
        userId: bob.user.id,
      });
      const dueNotice = {
        message: `${alice.name} a fixé l'échéance de « Livraison » au 01/12/2026`,
        type: 'card_due',
      };
      const dueNotices = (count: number, label: string) =>
        expectNotificationsExactly(
          request,
          { actor: alice, listId: lists[1].id },
          bob,
          board.id,
          'card_due',
          Array<string>(count).fill(dueNotice.message),
          label,
        );

      await openCardByUrl(page, alice, board.id, card.id);
      const set = await chooseDue(page, card.id, '2026-12-01T17:00');
      expect(set.sent).toEqual({ dueDate: '2026-12-01T16:00:00.000Z' });
      expect(set.stored).toBe('2026-12-01T16:00:00+00:00');
      await expect(cardModal(page)).toContainText('a fixé la date limite au');
      expect(await activitiesOfType(request, alice, card.id, 'due_set')).toEqual([
        { due: '2026-12-01T16:00:00+00:00' },
      ]);
      expect(await waitNotifications(request, bob, board.id, 2)).toContainEqual(dueNotice);

      const removed = await chooseDue(page, card.id, '');
      expect(removed.sent).toEqual({ dueDate: null });
      expect(removed.stored).toBeNull();
      await expect(dueInput(page)).toHaveValue('');
      await expect(cardModal(page)).toContainText('a retiré la date limite');
      expect(await activitiesOfType(request, alice, card.id, 'due_removed')).toHaveLength(1);
      await dueNotices(1, 'retirer ne notifie pas');

      // La même date envoyée deux fois de suite.
      const due = { dueDate: '2026-12-01T16:00:00.000Z' };
      await patchCard(request, alice, card.id, due);
      await patchCard(request, alice, card.id, due);
      // E32 (ordre de travail §1.3) : board-service ne renotifie pas. Symfony renotifie ; et comme
      // il relit l'échéance en heure de Paris (E31), il voit un changement et journalise à nouveau.
      const expected = byT2({
        board: { activities: 2, notices: 2 },
        symfony: { activities: 3, notices: 3 },
      });
      expect(await activitiesOfType(request, alice, card.id, 'due_set')).toHaveLength(
        expected.activities,
      );
      await dueNotices(expected.notices, 'même date renvoyée deux fois');
    },
  );

  test(
    'SC-CARD-042 — l’instant choisi à Paris (hiver et été) réaffiché après rechargement ; filtre « en retard » (E31 selon l’amont)',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-042', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Rendez-vous');

      await openCardByUrl(page, alice, board.id, card.id);
      for (const season of [
        {
          chosen: '2026-12-01T17:00',
          // E31 (B-ADR-11 §2) : board-service relit en UTC, le même instant. Symfony relit
          // l'heure UTC stockée comme une heure de Paris : écart constaté, non corrigé.
          reread: byT2({
            board: { input: '2026-12-01T17:00', value: '2026-12-01T16:00:00+00:00' },
            symfony: { input: '2026-12-01T16:00', value: '2026-12-01T16:00:00+01:00' },
          }),
          sent: '2026-12-01T16:00:00.000Z',
        },
        {
          chosen: '2027-07-15T17:00',
          reread: byT2({
            board: { input: '2027-07-15T17:00', value: '2027-07-15T15:00:00+00:00' },
            symfony: { input: '2027-07-15T15:00', value: '2027-07-15T15:00:00+02:00' },
          }),
          sent: '2027-07-15T15:00:00.000Z',
        },
      ]) {
        const set = await chooseDue(page, card.id, season.chosen);
        expect(set.sent).toEqual({ dueDate: season.sent });
        const detail = await gotoCard(page, board.id, card.id);
        expect(detail.dueDate, season.chosen).toBe(season.reread.value);
        await expect(dueInput(page)).toHaveValue(season.reread.input);
      }

      const removed = await chooseDue(page, card.id, '');
      expect(removed.stored).toBeNull();
      expect(await activitiesOfType(request, alice, card.id, 'due_removed')).toHaveLength(1);

      // Filtre « en retard » à la demi-heure près.
      const minutes = (n: number) => new Date(Date.now() + n * 60_000).toISOString();
      const late = await createCard(request, alice, lists[0].id, 'Passée');
      const soon = await createCard(request, alice, lists[0].id, 'À venir');
      await patchCard(request, alice, late.id, { dueDate: minutes(-30) });
      await patchCard(request, alice, soon.id, { dueDate: minutes(30) });
      const overdue = await listCards(request, alice, lists[0].id, '?due=overdue');
      // E31 : sur Symfony, la comparaison à l'heure de Paris classe en retard une échéance future.
      expect(overdue.items.map((c) => c.title)).toEqual(
        byT2({ board: ['Passée'], symfony: ['Passée', 'À venir'] }),
      );
    },
  );
});

test.describe('Achèvement, couverture et description', () => {
  test(
    'SC-CARD-015 — case « Terminé » : terminer depuis le tableau, rouvrir depuis la fiche ; activités et filtre de statut',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-015', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Corvée');
      await createCard(request, alice, lists[0].id, 'Autre');
      const url = `/api/cards/${card.id}`;
      const status = async (value: 'done' | 'open') =>
        (await listCards(request, alice, lists[0].id, `?status=${value}`)).items.map(
          (c) => c.title,
        );

      await openCardByUrl(page, alice, board.id, card.id);
      await page.goto(`/boards/${board.id}`);
      const done = waitApi(page, 'PATCH', url);
      await cardTile(page, 'Corvée')
        .getByRole('button', { name: 'Marquer comme terminée' })
        .click();
      const doneResponse = await done;
      expect(doneResponse.status()).toBe(200);
      expectT2Upstream(doneResponse);
      expect(doneResponse.request().postDataJSON()).toEqual({ completed: true });
      expect(await status('done')).toEqual(['Corvée']);
      expect(await status('open')).toEqual(['Autre']);

      await reloadBoard(page, board.id);
      await expect(
        cardTile(page, 'Corvée').getByRole('button', { name: 'Marquer comme non terminée' }),
      ).toBeVisible();
      await cardTile(page, 'Corvée').getByRole('heading', { level: 3 }).click();
      const reopened = waitApi(page, 'PATCH', url);
      await cardModal(page).getByRole('button', { exact: true, name: 'Rouvrir' }).click();
      const reopenResponse = await reopened;
      expect(reopenResponse.status()).toBe(200);
      expectT2Upstream(reopenResponse);
      expect(reopenResponse.request().postDataJSON()).toEqual({ completed: false });
      await expect(cardModal(page)).toContainText('a marqué cette carte comme non terminée');
      expect(await status('done')).toEqual([]);
      expect(await status('open')).toEqual(['Corvée', 'Autre']);
      expect(await activitiesOfType(request, alice, card.id, 'completed')).toHaveLength(1);
      expect(await activitiesOfType(request, alice, card.id, 'reopened')).toHaveLength(1);
    },
  );

  test(
    'SC-CARD-018 / SC-CARD-037 — couverture image : bouton de la pièce jointe, menu Couverture sur une image de commentaire (miniature), refus des non-images et des images d’une autre carte',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-018', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Illustrée');
      const other = await createCard(request, alice, lists[0].id, 'Voisine');
      await patchCard(request, alice, card.id, { cover: '#ec4899' });
      const url = `/api/cards/${card.id}`;

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      const uploaded = waitApi(page, 'POST', `${url}/attachments`);
      const chooser = page.waitForEvent('filechooser');
      await modal.getByRole('button', { name: 'Pièce jointe' }).click();
      await (await chooser).setFiles(filePayload(await pngFile(page, 'jointe.png')));
      const uploadResponse = await uploaded;
      expect(uploadResponse.status()).toBe(201);
      expectNoMarker(uploadResponse);
      const image = (await uploadResponse.json()) as CardDetailDto['attachments'][number];

      const covered = waitApi(page, 'PATCH', url);
      await modal.getByRole('button', { name: 'Utiliser comme couverture' }).click();
      const coverResponse = await covered;
      expect(coverResponse.status()).toBe(200);
      expectT2Upstream(coverResponse);
      expect(coverResponse.request().postDataJSON()).toEqual({ coverAttachmentId: image.id });
      const detail = (await coverResponse.json()) as CardDetailDto;
      expect(detail).toMatchObject({ cover: null, coverAttachmentId: image.id });
      expect(detail.coverImage).toBe(image.thumbUrl);
      await expect(modal.getByRole('img', { name: 'Couverture de la carte' })).toHaveAttribute(
        'src',
        detail.coverImage!,
      );
      expect((await activitiesOfType(request, alice, card.id, 'cover_set'))[0]).toEqual({
        image: 'jointe.png',
      });

      // Image postée dans un commentaire (sans miniature) : générée au choix de la couverture.
      const stored = (await (
        await uploadFile(
          request,
          alice,
          '/api/uploads',
          await pngFile(page, 'grande.png', 4000, 2500),
        )
      ).json()) as { url: string };
      await api(request, alice, 'POST', `${url}/comments`, 201, {
        content: `<p><img src="${stored.url}" alt="grande.png"></p>`,
      });
      const posted = (await getCard(request, alice, card.id)).attachments.find(
        (a) => a.name === 'grande.png',
      )!;
      expect(posted.thumbUrl, 'image de commentaire sans miniature').toBeNull();

      await gotoCard(page, board.id, card.id);
      await modal.getByRole('button', { exact: true, name: 'Couverture' }).click();
      const chosen = waitApi(page, 'PATCH', url);
      await modal.getByRole('button', { name: 'Utiliser grande.png' }).click();
      const chosenResponse = await chosen;
      expect(chosenResponse.status()).toBe(200);
      expectT2Upstream(chosenResponse);
      const withThumb = (await chosenResponse.json()) as CardDetailDto;
      expect(withThumb.coverAttachmentId).toBe(posted.id);
      expect(withThumb.coverImage).toMatch(/^\/uploads\//);
      expect(withThumb.coverImage, 'miniature, pas l’original').not.toBe(posted.url);
      expect(withThumb.attachments.find((a) => a.id === posted.id)!.thumbUrl).toBe(
        withThumb.coverImage,
      );
      await reloadBoard(page, board.id);
      await modal.getByRole('button', { exact: true, name: 'Fermer' }).click();
      const preview = cardTile(page, 'Illustrée').locator('img');
      await expect(preview).toHaveAttribute('src', withThumb.coverImage!);
      await expect
        .poll(() => preview.evaluate((img: HTMLImageElement) => img.naturalWidth))
        .toBeGreaterThan(0);
      expect(
        await preview.evaluate((img: HTMLImageElement) =>
          Math.max(img.naturalWidth, img.naturalHeight),
        ),
        'miniature ≤ 640 px',
      ).toBeLessThanOrEqual(640);

      // Refus : non-image, image d'une autre carte ; aucune modification.
      const pdf = await attach(request, alice, card.id, textFile('note.pdf', 'application/pdf'));
      const foreign = await attach(request, alice, other.id, await pngFile(page, 'voisine.png'));
      for (const id of [pdf.id, foreign.id]) {
        await expectError(
          await call(request, alice, 'PATCH', url, { coverAttachmentId: id }),
          400,
          BAD_COVER,
        );
      }
      expect((await getCard(request, alice, card.id)).coverAttachmentId).toBe(posted.id);
      const cleared = await patchCard(request, alice, card.id, { coverAttachmentId: null });
      expect([cleared.cover, cleared.coverAttachmentId, cleared.coverImage]).toEqual([
        null,
        null,
        null,
      ]);
      expect(await activitiesOfType(request, alice, card.id, 'cover_removed')).toHaveLength(1);
    },
  );

  test(
    'SC-CARD-018 — visionneuse « Mettre en couverture » puis menu Couverture « Importer une image » : couverture enregistrée par l’amont T2',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-018', 'Bea');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Galerie');
      const url = `/api/cards/${card.id}`;
      const seen = await attach(request, alice, card.id, await pngFile(page, 'visee.png'));

      await openCardByUrl(page, alice, board.id, card.id);
      const modal = cardModal(page);
      await modal.getByRole('link', { exact: true, name: 'visee.png' }).click();
      const viewer = page.locator('tk-file-viewer');
      const covered = waitApi(page, 'PATCH', url);
      await viewer.getByRole('button', { name: 'Mettre en couverture' }).click();
      const coverResponse = await covered;
      expect(coverResponse.status()).toBe(200);
      expectT2Upstream(coverResponse);
      expect(coverResponse.request().postDataJSON()).toEqual({ coverAttachmentId: seen.id });
      await expect(viewer.getByRole('button', { name: 'Couverture' })).toBeVisible();
      await viewer.getByRole('button', { exact: true, name: 'Fermer' }).click();
      await expect(viewer).toHaveCount(0);

      await modal.getByRole('button', { exact: true, name: 'Couverture' }).click();
      const uploaded = waitApi(page, 'POST', `${url}/attachments`);
      const chosen = waitApi(page, 'PATCH', url);
      const chooser = page.waitForEvent('filechooser');
      await modal.getByRole('button', { name: 'Importer une image' }).click();
      await (await chooser).setFiles(filePayload(await pngFile(page, 'importee.png')));
      const uploadResponse = await uploaded;
      expect(uploadResponse.status()).toBe(201);
      expectNoMarker(uploadResponse);
      const imported = (await uploadResponse.json()) as CardDetailDto['attachments'][number];
      const importedCover = await chosen;
      expect(importedCover.status()).toBe(200);
      expectT2Upstream(importedCover);
      expect(importedCover.request().postDataJSON()).toEqual({ coverAttachmentId: imported.id });
      const detail = (await importedCover.json()) as CardDetailDto;
      expect(detail.coverImage).toBe(imported.thumbUrl);
      await expect(modal.getByRole('img', { name: 'Couverture de la carte' })).toHaveAttribute(
        'src',
        detail.coverImage!,
      );
      expect(
        (await activitiesOfType(request, alice, card.id, 'cover_set'))
          .map((data) => data['image'])
          .sort(),
      ).toEqual(['importee.png', 'visee.png']);
    },
  );

  test(
    'SC-CARD-041 — rich-view sur les descriptions servies par l’amont T2 : aucun script, gestionnaire on* ni javascript:, liens avec rel et target forcés',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-041', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const rich = await createCard(request, alice, lists[0].id, 'Riche');
      const legacy = await createCard(request, alice, lists[0].id, 'Héritée');
      const run = 'document.documentElement.dataset.xss=1';
      const html = [
        '<h2>Titre sûr</h2>',
        `<p onclick="${run}" style="color: #dc2626; background-image: url(javascript:${run})">Texte coloré</p>`,
        `<script>${run}</script>`,
        `<img src="x" onerror="${run}">`,
        `<svg onload="${run}"><script>${run}</script></svg>`,
        `<iframe src="javascript:${run}"></iframe>`,
        `<p><a href="javascript:${run}">piège un</a></p>`,
        `<p><a href="JaVaScRiPt:${run}">piège deux</a></p>`,
        `<p><a href="&#106;avascript:${run}">piège trois</a></p>`,
        `<p><a href="data:text/html;base64,PHNjcmlwdD4=">piège quatre</a></p>`,
        '<p><a href="https://exemple.test/page" target="_self" rel="opener">lien sûr</a></p>',
        '<ul data-type="taskList"><li data-type="taskItem" data-checked="true"><p>Tâche faite</p></li></ul>',
        `<p><span data-type="mention" data-id="${alice.user.id}" data-label="Alice">@Alice</span></p>`,
        `<object data="javascript:${run}"></object><form action="javascript:${run}"><button>Envoyer</button></form>`,
      ].join('');
      const markdown = [
        'Texte **hérité**',
        '',
        `[piège markdown](javascript:${run})`,
        '',
        `Image <img src=x onerror="${run}"> et <a href="https://exemple.test/md" onclick="${run}">lien markdown</a>`,
        '',
        `<script>${run}</script>`,
      ].join('\n');

      const cleaned = (await patchCard(request, alice, rich.id, { description: html }))
        .description!;
      expect(cleaned).toContain('Titre sûr');
      expect(cleaned).not.toMatch(/<(script|svg|iframe|object|form)\b/i);
      expect(cleaned).not.toMatch(/<[^>]*\son[a-z]+\s*=/i);
      expect(cleaned).not.toMatch(/javascript:|url\(/i);
      expect(cleaned).toMatch(/rel="noopener noreferrer"/);
      expect(cleaned).toMatch(/target="_blank"/);
      // Markdown hérité : stocké tel quel, c'est le rendu qui protège.
      expect(
        (await patchCard(request, alice, legacy.id, { description: markdown })).description,
      ).toBe(markdown);

      const dialogs: string[] = [];
      page.on('dialog', (d) => {
        dialogs.push(d.message());
        void d.dismiss();
      });
      await openCardByUrl(page, alice, board.id, rich.id);
      for (const [id, visible, safeLink] of [
        [rich.id, 'Titre sûr', 'lien sûr'],
        [legacy.id, 'hérité', 'lien markdown'],
      ] as const) {
        if (id !== rich.id) await gotoCard(page, board.id, id);
        const view = cardModal(page).locator('tk-rich-view');
        await expect(view).toContainText(visible);
        await expect(view.getByRole('link', { name: safeLink })).toHaveAttribute(
          'target',
          '_blank',
        );
        const report = await view.evaluate((root) => {
          const elements = [...root.querySelectorAll('*')];
          return {
            attributes: elements.flatMap((el) =>
              [...el.attributes]
                .filter(
                  (a) =>
                    /^on/i.test(a.name) ||
                    /^\s*(javascript|data:text|vbscript):/i.test(a.value) ||
                    /url\(/i.test(a.value),
                )
                .map((a) => `${el.tagName} ${a.name}`),
            ),
            links: [...root.querySelectorAll('a')].filter(
              (a) =>
                a.getAttribute('target') !== '_blank' ||
                a.getAttribute('rel') !== 'noopener noreferrer',
            ).length,
            tags: elements
              .map((el) => el.tagName.toLowerCase())
              .filter((t) =>
                ['button', 'embed', 'form', 'iframe', 'object', 'script', 'style', 'svg'].includes(
                  t,
                ),
              ),
          };
        });
        expect(report).toEqual({ attributes: [], links: 0, tags: [] });
        // Les images en erreur ont fini de charger : leur gestionnaire n'a rien exécuté.
        await expect
          .poll(() =>
            view.evaluate((root) => [...root.querySelectorAll('img')].every((i) => i.complete)),
          )
          .toBe(true);
        await expect(page.locator('html')).not.toHaveAttribute('data-xss', /.*/);
      }
      expect(dialogs).toEqual([]);
    },
  );
});
