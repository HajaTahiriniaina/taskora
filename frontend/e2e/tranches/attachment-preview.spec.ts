import { expect } from '@playwright/test';

import { attachFile, seedCard } from '../support/attach';
import { createBoardAccount, waitApi } from '../support/boards';
import { cardModal } from '../support/cards';
import { storeSession } from '../support/session';
import { docxFile, expectServedBy, test } from '../support/tranches';

// Aperçu PDF d'un document bureautique (docs/specs/attachments.md, SC-ATTACH-008 ; de
// SC-ATTACH-010, le seul DOCX), conversion réelle par Gotenberg. La panne est dans attachment-preview-down.spec.ts.

const LOADING = 'Conversion du document en PDF… (seulement à la première ouverture)';

test(
  'SC-ATTACH-008 SC-ATTACH-010 (DOCX seulement) — un DOCX s’ouvre converti en PDF, avec état de chargement ; la seconde ouverture sert la même URL',
  { tag: '@tranches' },
  async ({ page, request }) => {
    test.slow(); // première conversion : démarrage de LibreOffice dans Gotenberg
    const alice = await createBoardAccount(request, 'SC-ATTACH-008', 'Alice');
    const { boardId, card } = await seedCard(request, alice, 'Aperçu 008');
    const name = 'compte-rendu-008.docx';
    const attachment = await attachFile(
      request,
      alice,
      card.id,
      docxFile(name, 'Document synthetique SC-ATTACH-008'),
    );
    const path = `/api/attachments/${attachment.id}/preview`;

    // La requête est retenue jusqu'aux assertions du chargement ; la réponse reste celle du serveur.
    let release!: () => void;
    const gate = new Promise<void>((resolve) => (release = resolve));
    await page.route(`**${path}`, async (route) => {
      await gate;
      await route.continue();
    });

    await storeSession(page, alice);
    await page.goto(`/boards/${boardId}?card=${card.id}`);
    await expect(cardModal(page)).toBeVisible();
    const link = page.getByRole('link', { exact: true, name });
    const viewer = page.getByRole('dialog', { name: `Aperçu de ${name}` });
    const frame = viewer.locator('iframe.doc');

    const first = waitApi(page, 'GET', path);
    await link.click();
    await expect(viewer.getByText(LOADING)).toBeVisible();
    await expect(frame).toHaveCount(0);
    release();

    const response = await first;
    expect(response.status(), `GET ${path}`).toBe(200);
    expectServedBy(response, 'attachment');
    const { url } = (await response.json()) as { url: string };
    expect(url).toMatch(/^\/uploads\//);
    await expect(frame).toHaveAttribute('src', url);
    await expect(viewer.getByText(LOADING)).toHaveCount(0);

    const served = await request.get(url);
    expect(served.status(), url).toBe(200);
    const head = String.fromCharCode(...new Uint8Array(await served.body()).slice(0, 5));
    expect(head).toBe('%PDF-');

    await viewer.getByRole('button', { name: 'Fermer' }).click();
    await expect(viewer).toHaveCount(0);
    const second = waitApi(page, 'GET', path);
    await link.click();
    const again = await second;
    expect(again.status(), `GET ${path}`).toBe(200);
    expectServedBy(again, 'attachment');
    expect(((await again.json()) as { url: string }).url).toBe(url);
    await expect(frame).toHaveAttribute('src', url);
  },
);
