import { expect } from '@playwright/test';

import { attachFile, seedCard } from '../support/attach';
import { createBoardAccount, waitApi } from '../support/boards';
import { cardModal } from '../support/cards';
import { raw } from '../support/notif-attach';
import { storeSession } from '../support/session';
import { docxFile, expectServedBy, test } from '../support/tranches';

// Aperçu PDF, convertisseur en panne (SC-ATTACH-008, DV-23). Jouée par la CI dans une seconde
// passe, après « docker compose stop converter ».

const FAILURE = 'La conversion du document a échoué. Téléchargez-le pour l’ouvrir.';

test(
  'SC-ATTACH-008 — convertisseur arrêté : 502 (encore au second GET), message affiché, le téléchargement rend l’original',
  { tag: '@convertisseur-arrete' },
  async ({ page, request }) => {
    test.slow();
    const alice = await createBoardAccount(request, 'SC-ATTACH-008', 'Alice');
    const { boardId, card } = await seedCard(request, alice, 'Panne 008');
    const name = 'panne-008.docx';
    const file = docxFile(name, 'Document synthetique de la panne');
    const attachment = await attachFile(request, alice, card.id, file);
    const path = `/api/attachments/${attachment.id}/preview`;

    await storeSession(page, alice);
    await page.goto(`/boards/${boardId}?card=${card.id}`);
    await expect(cardModal(page)).toBeVisible();
    const preview = waitApi(page, 'GET', path);
    await page.getByRole('link', { exact: true, name }).click();

    const response = await preview;
    expect(response.status(), `GET ${path}`).toBe(502);
    expectServedBy(response, 'attachment');
    expect(((await response.json()) as { error: string }).error).toBe(FAILURE);
    const viewer = page.getByRole('dialog', { name: `Aperçu de ${name}` });
    await expect(viewer.getByText(FAILURE, { exact: true })).toBeVisible();
    await expect(viewer.locator('iframe')).toHaveCount(0);

    const downloading = page.waitForEvent('download');
    await viewer.locator('.v-body').getByRole('link', { name: 'Télécharger' }).click();
    const download = await downloading;
    expect(download.suggestedFilename()).toBe(name);
    const received: number[] = [];
    const stream = (await download.createReadStream()) as unknown as AsyncIterable<Uint8Array>;
    for await (const chunk of stream) {
      for (const byte of chunk) received.push(byte);
    }
    const original = Array.from(atob(file.base64), (c) => c.charCodeAt(0));
    expect(received, 'octets téléchargés').toEqual(original);

    // Aucun previewKey enregistré par l'échec : sinon ce second GET rendrait 200.
    const again = await raw(request, alice, 'GET', path);
    expect(again.status(), `second GET ${path}`).toBe(502);
    expectServedBy(again, 'attachment');
    expect(((await again.json()) as { error: string }).error).toBe(FAILURE);
  },
);
