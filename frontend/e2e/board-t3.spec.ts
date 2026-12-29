import { expect, Page } from '@playwright/test';

import { confirmDialog, createBoardAccount, expectToast, suffix } from './support/boards';
import {
  activities,
  activitiesOfType,
  api,
  boardWithLists,
  byT3,
  call,
  CardDetailDto,
  cardModal,
  cardTile,
  createCard,
  createCards,
  expectError,
  getBoard,
  getCard,
  gotoBoard,
  gotoCard,
  listCards,
  openBoard,
  openCardByUrl,
  openCardFromBoard,
  patchCard,
  reloadBoard,
  test,
} from './support/cards';
import {
  addItem,
  checklistBox,
  ChecklistItemDto,
  checklistProgress,
  checklistRows,
  codePoints,
  createField,
  createLabel,
  fieldBlock,
  FieldDto,
  fieldInput,
  historyLines,
  LabelDto,
  openSettingsTab,
  optionChips,
  OptionDto,
  patchItem,
  sentBody,
  setValue,
  t3Action,
  tileChecklist,
  tileChips,
  tileLabels,
} from './support/t3';

// Étiquettes, checklists et champs personnalisés (docs/specs/cards.md SC-CARD-011, 012, 019, 020,
// 022), tranche T3 (ordre de travail T3 §7). Aucune page modifiée : les mêmes tests passent sur
// les cinq configurations ; chaque requête T3 est servie par Symfony en C0 à C2, par
// board-service en C3 et C4 (marqueur vérifié par t3Action, api() et la fixture `upstreams`).

const NAME_REQUIRED = 'Le champ "name" est obligatoire.';
const CONTENT_REQUIRED = 'Le champ "content" est obligatoire.';
const NOT_FOUND = 'Ressource introuvable.';

/** Ferme le tiroir des paramètres. */
async function closeSettings(page: Page) {
  const drawer = page.getByRole('dialog', { name: 'Paramètres du tableau' });
  await drawer.getByRole('button', { exact: true, name: 'Fermer' }).click();
  await expect(drawer).toHaveCount(0);
}

/** Saisie au clavier dans un champ texte, nombre ou lien de la fiche, validée en quittant le champ. */
async function typeValue(page: Page, fieldId: number, value: string) {
  const input = fieldInput(page, fieldId);
  await input.fill(value);
  await input.press('Tab');
}

/** Phrase d'historique présente `count` fois (une par défaut) dans la fiche. */
async function expectHistory(page: Page, sentence: string, count = 1) {
  await expect(historyLines(page).filter({ hasText: sentence }), sentence).toHaveCount(count);
}

test.describe('Étiquettes du tableau', () => {
  test(
    'SC-CARD-011 — onglet Étiquettes : créer « Client » #0ea5e9, renommer, supprimer après confirmation ; l’étiquette disparaît des tuiles et de la fiche après rechargement ; nom de 80 → 60, vide, couleur par défaut à l’API',
    { tag: '@board' },
    async ({ page, request, upstreams }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-011', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const cards = await createCards(request, alice, lists[0].id, ['Devis', 'Relance']);
      const titles = cards.map((c) => c.title);

      await openBoard(page, alice, board.id);
      let drawer = await openSettingsTab(page, 'Étiquettes');
      const form = drawer.locator('form').filter({ hasText: 'Nouvelle étiquette' });
      await form.getByPlaceholder('Nom de l’étiquette').fill('Client');
      await form.getByRole('button', { exact: true, name: '#0ea5e9' }).click();
      const created = await t3Action(page, 'POST', `/api/boards/${board.id}/labels`, 201, () =>
        form.getByRole('button', { name: 'Créer l’étiquette' }).click(),
      );
      expect(sentBody(created)).toEqual({ color: '#0ea5e9', name: 'Client' });
      const label = (await created.json()) as LabelDto;
      expect(label).toEqual({ color: '#0ea5e9', id: expect.any(Number), name: 'Client' });
      await expect(drawer.getByText('Client', { exact: true })).toBeVisible();

      // L'étiquette posée sur les deux cartes (route T2), visible sur les tuiles.
      for (const card of cards) await patchCard(request, alice, card.id, { labelIds: [label.id] });
      await reloadBoard(page, board.id);
      for (const title of titles) await expect(tileLabels(page, title)).toHaveText(['Client']);

      // Renommer.
      drawer = await openSettingsTab(page, 'Étiquettes');
      await drawer
        .getByRole('listitem')
        .filter({ has: page.getByText('Client', { exact: true }) })
        .getByRole('button', { name: 'Modifier' })
        .click();
      const edit = drawer.locator('.label-edit');
      await edit.getByRole('textbox').fill('Client VIP');
      const renamed = await t3Action(page, 'PATCH', `/api/labels/${label.id}`, 200, () =>
        edit.getByRole('button', { name: 'Enregistrer' }).click(),
      );
      expect(sentBody(renamed)).toEqual({ color: '#0ea5e9', name: 'Client VIP' });
      expect(await renamed.json()).toEqual({ ...label, name: 'Client VIP' });
      const row = drawer
        .getByRole('listitem')
        .filter({ has: page.getByText('Client VIP', { exact: true }) });
      await expect(row).toHaveCount(1);
      for (const title of titles) await expect(tileLabels(page, title)).toHaveText(['Client VIP']);

      // Supprimer : la confirmation est exigée ; « Annuler » n'envoie rien.
      await row.getByRole('button', { name: 'Supprimer' }).click();
      let dialog = confirmDialog(page, 'Supprimer l’étiquette ?');
      await expect(dialog).toContainText(
        '« Client VIP » sera retirée de toutes les cartes du tableau.',
      );
      await dialog.getByRole('button', { exact: true, name: 'Annuler' }).click();
      await expect(dialog).toHaveCount(0);
      await expect(row).toHaveCount(1);
      expect(upstreams.matching('DELETE', /^\/api\/labels\//), 'rien sans confirmation').toEqual(
        [],
      );
      expect((await getBoard(request, alice, board.id)).labels).toContainEqual({
        ...label,
        name: 'Client VIP',
      });

      await row.getByRole('button', { name: 'Supprimer' }).click();
      dialog = confirmDialog(page, 'Supprimer l’étiquette ?');
      await t3Action(page, 'DELETE', `/api/labels/${label.id}`, 204, () =>
        dialog.getByRole('button', { exact: true, name: 'Supprimer' }).click(),
      );
      await expect(row).toHaveCount(0);
      for (const title of titles) await expect(tileLabels(page, title)).toHaveCount(0);

      // Après rechargement : ni sur les tuiles, ni dans la fiche, ni à l'API.
      await reloadBoard(page, board.id);
      for (const title of titles) {
        await expect(cardTile(page, title)).toBeVisible();
        await expect(tileLabels(page, title)).toHaveCount(0);
      }
      await openCardFromBoard(page, cards[0].id, 'Devis');
      await expect(
        cardModal(page).getByRole('button', { name: 'Gérer les étiquettes' }),
      ).toBeVisible();
      await expect(cardModal(page).locator('span.label')).toHaveCount(0);
      expect((await getBoard(request, alice, board.id)).labels.map((l) => l.id)).not.toContain(
        label.id,
      );
      for (const card of cards) {
        expect((await getCard(request, alice, card.id)).labelIds).toEqual([]);
        // Parité (D-T3-5, défaut a) : aucune entrée label_removed à la suppression.
        expect(await activitiesOfType(request, alice, card.id, 'label_removed')).toEqual([]);
      }
      await expectError(
        await call(request, alice, 'PATCH', `/api/labels/${label.id}`, { name: 'Revenue' }),
        404,
        NOT_FOUND,
      );

      // Limites à l'API : nom de 80 points de code → 60 (emoji entier), vide → 400, couleur absente.
      const long = `${'a'.repeat(59)}🙂${'b'.repeat(20)}`;
      expect(codePoints(long)).toBe(80);
      expect(await createLabel(request, alice, board.id, { name: long })).toEqual({
        color: '#6366f1',
        id: expect.any(Number),
        name: `${'a'.repeat(59)}🙂`,
      });
      await expectError(
        await call(request, alice, 'POST', `/api/boards/${board.id}/labels`, { name: '   ' }),
        400,
        NAME_REQUIRED,
      );
    },
  );
});

test.describe('Checklist de la fiche', () => {
  test(
    'SC-CARD-012 — checklist de la fiche : ajout en dernière position, coche, barre de progression, décoche, renommage, suppression ; compteur n/m sur l’aperçu ; activités checklist_* dans l’historique',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-012', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Livraison');
      const limits = await createCard(request, alice, lists[0].id, 'Limites');
      const prepare = await addItem(request, alice, card.id, 'Préparer');
      const reread = await addItem(request, alice, card.id, 'Relire');
      expect([prepare.position, reread.position]).toEqual([0, 1]);

      await openCardByUrl(page, alice, board.id, card.id);
      await expect(checklistRows(page)).toHaveText(['Préparer', 'Relire']);
      await expect(checklistProgress(page)).toHaveText('0%');

      // Ajout par la fiche : dernière position.
      const input = cardModal(page).getByPlaceholder('Ajouter un élément…');
      await input.fill('Écrire les tests');
      const added = await t3Action(page, 'POST', `/api/cards/${card.id}/checklist`, 201, () =>
        input.press('Enter'),
      );
      expect(sentBody(added)).toEqual({ content: 'Écrire les tests' });
      const item = (await added.json()) as ChecklistItemDto;
      expect(item).toEqual({
        content: 'Écrire les tests',
        done: false,
        id: expect.any(Number),
        position: 2,
      });
      await expect(checklistRows(page)).toHaveText(['Préparer', 'Relire', 'Écrire les tests']);

      // Cocher : barre à 33 %, compteur 1/3 sur l'aperçu (aussi après rechargement).
      const checked = await t3Action(page, 'PATCH', `/api/checklist/${item.id}`, 200, () =>
        checklistBox(page, 'Écrire les tests').check(),
      );
      expect(sentBody(checked)).toEqual({ done: true });
      expect(await checked.json()).toEqual({ ...item, done: true });
      await expect(checklistProgress(page)).toHaveText('33%');
      await expect(cardModal(page).locator('.progress .fill')).toHaveAttribute(
        'style',
        /width:\s*33%/,
      );
      await expect(tileChecklist(page, 'Livraison')).toHaveText('1/3');
      await gotoBoard(page, board.id);
      await expect(tileChecklist(page, 'Livraison')).toHaveText('1/3');

      // Décocher.
      await openCardFromBoard(page, card.id, 'Livraison');
      await expect(checklistBox(page, 'Écrire les tests')).toBeChecked();
      const unchecked = await t3Action(page, 'PATCH', `/api/checklist/${item.id}`, 200, () =>
        checklistBox(page, 'Écrire les tests').uncheck(),
      );
      expect(sentBody(unchecked)).toEqual({ done: false });
      await expect(checklistProgress(page)).toHaveText('0%');

      // Renommer (l'interface n'offre pas de renommage : route T3 par l'API) ; `done` identique.
      const renamed = await patchItem(request, alice, item.id, { content: 'Écrire les tests e2e' });
      expect(renamed).toEqual({ ...item, content: 'Écrire les tests e2e' });
      expect(await patchItem(request, alice, item.id, { done: false })).toEqual(renamed);

      // Supprimer par la fiche (sans confirmation, comme aujourd'hui).
      await gotoCard(page, board.id, card.id);
      await expect(checklistRows(page)).toHaveText(['Préparer', 'Relire', 'Écrire les tests e2e']);
      for (const [removed, left] of [
        [renamed, ['Préparer', 'Relire']],
        [prepare, ['Relire']],
      ] as const) {
        await t3Action(page, 'DELETE', `/api/checklist/${removed.id}`, 204, () =>
          checklistRows(page)
            .filter({ hasText: removed.content })
            .getByRole('button', { name: 'Supprimer' })
            .click(),
        );
        await expect(checklistRows(page)).toHaveText([...left]);
      }

      // Ajout après suppressions : E25 corrigé (ordre de travail T3 §1.4 point 5, §1.6) —
      // board-service place l'élément à max(position) + 1 ; Symfony au nombre d'éléments (doublon).
      await input.fill('Livrer');
      const last = await t3Action(page, 'POST', `/api/cards/${card.id}/checklist`, 201, () =>
        input.press('Enter'),
      );
      expect(((await last.json()) as ChecklistItemDto).position).toBe(
        byT3({ board: 2, symfony: 1 }),
      );
      await gotoCard(page, board.id, card.id);
      await expect(checklistRows(page)).toHaveCount(2);
      const shown = (await checklistRows(page).allInnerTexts()).map((t) => t.trim());
      // E25 : board-service relit par `position, id` ; Symfony par position seule (les deux
      // éléments en position 1 ne sont pas départagés) : comparaison sans ordre.
      expect(byT3({ board: shown, symfony: [...shown].sort() })).toEqual(
        byT3({ board: ['Relire', 'Livrer'], symfony: ['Livrer', 'Relire'] }),
      );
      await expect(checklistProgress(page)).toHaveText('0%');
      for (const sentence of [
        'a ajouté Écrire les tests à la checklist',
        'a terminé Écrire les tests',
        'a marqué Écrire les tests comme non terminé',
        'a supprimé Écrire les tests e2e de la checklist',
        'a supprimé Préparer de la checklist',
        'a ajouté Livrer à la checklist',
      ]) {
        await expectHistory(page, sentence);
      }
      await gotoBoard(page, board.id);
      await expect(tileChecklist(page, 'Livraison')).toHaveText('0/2');

      // Activités exactes ; renommer et renvoyer `done` identique n'en créent aucune.
      const history = (await activities(request, alice, card.id))
        .filter((a) => a.type.startsWith('checklist_'))
        .sort((x, y) => x.id - y.id)
        .map((a) => [a.type, a.data]);
      expect(history).toEqual([
        ['checklist_added', { item: 'Préparer' }],
        ['checklist_added', { item: 'Relire' }],
        ['checklist_added', { item: 'Écrire les tests' }],
        ['checklist_done', { item: 'Écrire les tests' }],
        ['checklist_undone', { item: 'Écrire les tests' }],
        ['checklist_removed', { item: 'Écrire les tests e2e' }],
        ['checklist_removed', { item: 'Préparer' }],
        ['checklist_added', { item: 'Livrer' }],
      ]);
      expect(await getCard(request, alice, card.id)).toMatchObject({
        checklistDone: 0,
        checklistTotal: 2,
      });

      // Limites à l'API : contenu vide → 400 sans écriture ; 300 caractères → 255.
      await expectError(
        await call(request, alice, 'POST', `/api/cards/${limits.id}/checklist`, { content: ' ' }),
        400,
        CONTENT_REQUIRED,
      );
      expect((await addItem(request, alice, limits.id, 'x'.repeat(300))).content).toBe(
        'x'.repeat(255),
      );
      expect((await getCard(request, alice, limits.id)).checklist.map((i) => i.content)).toEqual([
        'x'.repeat(255),
      ]);
    },
  );
});

test.describe('Champs personnalisés', () => {
  test.use({ timezoneId: 'Europe/Paris' });

  test(
    'SC-CARD-019 — onglet Champs : champ « Liste déroulante » avec une option non ASCII, libellé vide ignoré ; options nettoyées à l’API (id de 8 hexadécimaux, couleur par défaut, 80 / 60, type invalide)',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-019', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Fiche');
      const budget = await createField(request, alice, board.id, {
        name: 'Budget',
        type: 'number',
      });
      expect(budget).toMatchObject({ options: [], position: 0, showOnCard: true, type: 'number' });

      await openBoard(page, alice, board.id);
      const drawer = await openSettingsTab(page, 'Champs');
      await expect(fieldBlock(drawer, 'Nombre')).toHaveCount(1);
      const form = drawer.locator('form').filter({ hasText: 'Nouveau champ' });
      await form.getByPlaceholder('Nom du champ (ex. Client)').fill('Client');
      await form.getByRole('button', { name: 'Liste déroulante' }).click();
      const option = form.getByPlaceholder('Ajouter une option puis Entrée');
      await option.fill('ACME');
      await option.press('Enter');
      await option.fill('   ');
      await form.getByRole('button', { exact: true, name: 'Ajouter' }).click();
      await option.fill('Crème brûlée 東京');
      await option.press('Enter');
      await expect(optionChips(form), 'libellé vide ignoré').toHaveText([
        'ACME',
        'Crème brûlée 東京',
      ]);
      await expect(form.getByRole('checkbox', { name: 'Afficher sur la carte' })).toBeChecked();

      const created = await t3Action(
        page,
        'POST',
        `/api/boards/${board.id}/custom-fields`,
        201,
        () => form.getByRole('button', { name: 'Créer le champ' }).click(),
      );
      const sent = sentBody(created) as { options: OptionDto[] };
      const frontId = expect.stringMatching(/^[0-9a-z]{1,8}$/);
      expect(sent).toEqual({
        name: 'Client',
        options: [
          { color: '#0ea5e9', id: frontId, label: 'ACME' },
          { color: '#6366f1', id: frontId, label: 'Crème brûlée 東京' },
        ],
        showOnCard: true,
        type: 'select',
      });
      const field = (await created.json()) as FieldDto;
      expect(field).toEqual({
        id: expect.any(Number),
        name: 'Client',
        options: sent.options,
        position: 1,
        showOnCard: true,
        type: 'select',
      });
      await expectToast(page, 'Champ « Client » ajouté à toutes les cartes');
      await expect(optionChips(fieldBlock(drawer, 'Liste déroulante'))).toHaveText([
        'ACME',
        'Crème brûlée 東京',
      ]);

      // Relu après rechargement : onglet Champs et liste de la fiche.
      await reloadBoard(page, board.id);
      const again = await openSettingsTab(page, 'Champs');
      await expect(optionChips(fieldBlock(again, 'Liste déroulante'))).toHaveText([
        'ACME',
        'Crème brûlée 東京',
      ]);
      await closeSettings(page);
      await openCardFromBoard(page, card.id, 'Fiche');
      await expect(fieldInput(page, field.id).locator('option')).toHaveText([
        '—',
        'ACME',
        'Crème brûlée 東京',
      ]);
      expect((await getBoard(request, alice, board.id)).customFields).toContainEqual(field);

      // Nettoyage des options à l'API : libellé vide ignoré, trim, id généré, couleur par défaut.
      const hex = expect.stringMatching(/^[0-9a-f]{8}$/);
      expect(
        await createField(request, alice, board.id, {
          name: 'Client API',
          options: [{ color: '#ef4444', label: 'ACME' }, { label: '' }, { label: '  Société  ' }],
          type: 'select',
        }),
      ).toEqual({
        id: expect.any(Number),
        name: 'Client API',
        options: [
          { color: '#ef4444', id: hex, label: 'ACME' },
          { color: '#94a3b8', id: hex, label: 'Société' },
        ],
        position: 2,
        showOnCard: true,
        type: 'select',
      });
      const long = await createField(request, alice, board.id, {
        name: 'N'.repeat(100),
        options: [{ id: 'long0001', label: 'L'.repeat(100) }],
        type: 'select',
      });
      expect([long.name, long.options[0].label]).toEqual(['N'.repeat(80), 'L'.repeat(60)]);
      const fieldsUrl = `/api/boards/${board.id}/custom-fields`;
      await expectError(
        await call(request, alice, 'POST', fieldsUrl, { name: 'Brut', type: 'json' }),
        400,
        'Type de champ invalide.',
      );
      await expectError(
        await call(request, alice, 'POST', fieldsUrl, { name: '  ', type: 'text' }),
        400,
        NAME_REQUIRED,
      );
    },
  );

  test(
    'SC-CARD-020 — fiche : une valeur de chaque type saisie à l’écran, réaffichée après rechargement, aperçu si showOnCard ; « javascript:alert(1) » refusée (toast « URL invalide. ») ; historique field_set / field_cleared',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-020', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['À faire']);
      const card = await createCard(request, alice, lists[0].id, 'Commande');
      const s = suffix();
      const field = (data: Record<string, unknown>) => createField(request, alice, board.id, data);
      const amount = await field({ name: 'Montant', type: 'number' });
      const due = await field({ name: 'Échéance client', type: 'date' });
      const blocking = await field({ name: 'Bloquant', type: 'checkbox' });
      const client = await field({
        name: 'Client',
        options: [
          { color: '#ef4444', id: `acme${s}`, label: 'ACME' },
          { color: '#22c55e', id: `glob${s}`, label: 'Globex' },
        ],
        type: 'select',
      });
      const link = await field({ name: 'Maquette', type: 'url' });
      const note = await field({ name: 'Note', type: 'text' });
      const hidden = await field({ name: 'Note interne', showOnCard: false, type: 'text' });
      expect(hidden.showOnCard).toBe(false);
      const valueUrl = (f: FieldDto) => `/api/cards/${card.id}/custom-fields/${f.id}`;

      await openCardByUrl(page, alice, board.id, card.id);
      const entries: [FieldDto, string | true, unknown, () => Promise<void>][] = [
        [amount, '12.50', 12.5, () => typeValue(page, amount.id, '12.50')],
        [due, '2026-12-01', '2026-12-01', () => fieldInput(page, due.id).fill('2026-12-01')],
        [blocking, true, true, () => fieldInput(page, blocking.id).check()],
        [
          client,
          `glob${s}`,
          `glob${s}`,
          async () => {
            await fieldInput(page, client.id).selectOption({ label: 'Globex' });
          },
        ],
        [
          link,
          'https://exemple.fr/maquette',
          'https://exemple.fr/maquette',
          () => typeValue(page, link.id, 'https://exemple.fr/maquette'),
        ],
        [
          note,
          'Livraison à Montréal 🚚',
          'Livraison à Montréal 🚚',
          () => typeValue(page, note.id, 'Livraison à Montréal 🚚'),
        ],
        [hidden, 'Confidentiel', 'Confidentiel', () => typeValue(page, hidden.id, 'Confidentiel')],
      ];
      for (const [f, sent, stored, action] of entries) {
        const response = await t3Action(page, 'PUT', valueUrl(f), 200, action);
        expect(sentBody(response), f.name).toEqual({ value: sent });
        const detail = (await response.json()) as CardDetailDto;
        expect(detail.customValues[String(f.id)], f.name).toEqual(stored);
        expect(detail.id).toBe(card.id);
      }

      // URL refusée par les deux amonts (FILTER_VALIDATE_URL, H4) : toast exact, rien d'écrit,
      // le lien affiché reste l'URL enregistrée.
      const refused = await t3Action(page, 'PUT', valueUrl(link), 400, () =>
        typeValue(page, link.id, 'javascript:alert(1)'),
      );
      expect(sentBody(refused)).toEqual({ value: 'javascript:alert(1)' });
      expect(await refused.json()).toEqual({ error: 'URL invalide.' });
      await expectToast(page, 'URL invalide.');
      await expect(cardModal(page).getByRole('link', { name: 'Ouvrir le lien' })).toHaveAttribute(
        'href',
        'https://exemple.fr/maquette',
      );
      expect((await getCard(request, alice, card.id)).customValues[String(link.id)]).toBe(
        'https://exemple.fr/maquette',
      );

      // Réaffichage après rechargement.
      await gotoCard(page, board.id, card.id);
      await expect(fieldInput(page, amount.id)).toHaveValue('12.5');
      await expect(fieldInput(page, due.id)).toHaveValue('2026-12-01');
      await expect(fieldInput(page, blocking.id)).toBeChecked();
      await expect(fieldInput(page, client.id)).toHaveValue(`glob${s}`);
      await expect(fieldInput(page, link.id)).toHaveValue('https://exemple.fr/maquette');
      await expect(fieldInput(page, note.id)).toHaveValue('Livraison à Montréal 🚚');
      await expect(fieldInput(page, hidden.id)).toHaveValue('Confidentiel');

      // Aperçu : les champs showOnCard seulement, dans l'ordre des champs.
      await gotoBoard(page, board.id);
      await expect(tileChips(page, 'Commande')).toHaveText([
        /^\s*Montant\s+12,5\s*$/,
        /^\s*Échéance client\s+1 déc\.\s*$/,
        /^\s*Bloquant\s+✓ Bloquant\s*$/,
        /^\s*Client\s+Globex\s*$/,
        /^\s*Maquette\s+exemple\.fr\s*$/,
        /^\s*Note\s+Livraison à Montréal 🚚\s*$/,
      ]);
      await expect(cardTile(page, 'Commande')).not.toContainText('Confidentiel');

      // Même valeur renvoyée à l'API : E26 corrigé (ordre de travail T3 §1.4 point 6, §1.6) —
      // board-service n'écrit ni ne journalise rien ; Symfony ajoute une entrée field_set.
      const before = await activitiesOfType(request, alice, card.id, 'field_set');
      expect((await setValue(request, alice, card.id, amount.id, '12.5')).customValues).toEqual(
        expect.objectContaining({ [String(amount.id)]: 12.5 }),
      );
      const after = await activitiesOfType(request, alice, card.id, 'field_set');
      expect(after.length - before.length).toBe(byT3({ board: 0, symfony: 1 }));

      // Décocher efface la valeur (field_cleared) ; la puce disparaît de l'aperçu.
      await openCardFromBoard(page, card.id, 'Commande');
      const cleared = await t3Action(page, 'PUT', valueUrl(blocking), 200, () =>
        fieldInput(page, blocking.id).uncheck(),
      );
      expect(sentBody(cleared)).toEqual({ value: null });
      expect(
        ((await cleared.json()) as CardDetailDto).customValues[String(blocking.id)],
      ).toBeUndefined();
      await gotoCard(page, board.id, card.id);
      await expect(fieldInput(page, blocking.id)).not.toBeChecked();
      // E26 (même renvoi que ci-dessus) : la valeur renvoyée à l'identique n'est journalisée que
      // par Symfony.
      await expectHistory(page, 'a défini Montant sur 12.5', byT3({ board: 1, symfony: 2 }));
      for (const sentence of [
        'a défini Bloquant sur Oui',
        'a défini Client sur Globex',
        'a défini Maquette sur https://exemple.fr/maquette',
        'a défini Note sur Livraison à Montréal 🚚',
        'a défini Note interne sur Confidentiel',
        'a vidé le champ Bloquant',
      ]) {
        await expectHistory(page, sentence);
      }
      const set = await activitiesOfType(request, alice, card.id, 'field_set');
      for (const data of [
        { field: 'Montant', value: '12.5' },
        { field: 'Échéance client', value: '01/12/2026' },
        { field: 'Bloquant', value: 'Oui' },
        { field: 'Client', value: 'Globex' },
        { field: 'Maquette', value: 'https://exemple.fr/maquette' },
        { field: 'Note', value: 'Livraison à Montréal 🚚' },
        { field: 'Note interne', value: 'Confidentiel' },
      ]) {
        expect(set).toContainEqual(data);
      }
      expect(await activitiesOfType(request, alice, card.id, 'field_cleared')).toEqual([
        { field: 'Bloquant', value: null },
      ]);
      await gotoBoard(page, board.id);
      await expect(tileChips(page, 'Commande')).toHaveCount(5);
      await expect(cardTile(page, 'Commande')).not.toContainText('✓ Bloquant');
    },
  );

  test(
    'SC-CARD-022 — option retirée d’un champ utilisé par 10 cartes : valeurs orphelines conservées (id) ; champ supprimé après confirmation : valeurs disparues, aucune activité',
    { tag: '@board' },
    async ({ page, request }) => {
      const alice = await createBoardAccount(request, 'SC-CARD-022', 'Alice');
      const { board, lists } = await boardWithLists(request, alice, ['Dossiers']);
      const list = lists[0];
      const s = suffix();
      const acme = { color: '#ef4444', id: `acme${s}`, label: 'ACME' };
      const globex = { color: '#22c55e', id: `glob${s}`, label: 'Globex' };
      const client = await createField(request, alice, board.id, {
        name: 'Client',
        options: [acme, globex],
        type: 'select',
      });
      const note = await createField(request, alice, board.id, { name: 'Note', type: 'text' });
      const titles = [
        'Alpha',
        'Bravo',
        'Charlie',
        'Delta',
        'Echo',
        'Foxtrot',
        'Golf',
        'Hotel',
        'India',
        'Juliett',
      ];
      const cards = await createCards(request, alice, list.id, titles);
      const chosen = (index: number) => (index % 2 === 0 ? acme : globex);
      for (const [index, card] of cards.entries()) {
        await setValue(request, alice, card.id, client.id, chosen(index).id);
      }
      await setValue(request, alice, cards[0].id, note.id, 'conservée');
      const historyBefore = await Promise.all(
        cards.map(async (c) => (await activities(request, alice, c.id)).length),
      );

      await openBoard(page, alice, board.id);
      await expect(tileChips(page, 'Bravo')).toHaveText([/^\s*Client\s+Globex\s*$/]);

      // Retirer « Globex » : les valeurs existantes ne bougent pas (orphelines, gardées par id).
      const drawer = await openSettingsTab(page, 'Champs');
      const block = fieldBlock(drawer, 'Liste déroulante');
      const patched = await t3Action(page, 'PATCH', `/api/custom-fields/${client.id}`, 200, () =>
        optionChips(block)
          .filter({ hasText: 'Globex' })
          .getByRole('button', { name: 'Retirer' })
          .click(),
      );
      expect(sentBody(patched)).toEqual({ options: [acme] });
      expect(await patched.json()).toEqual({ ...client, options: [acme] });
      await expect(optionChips(block)).toHaveText(['ACME']);

      const values = async () =>
        (await listCards(request, alice, list.id, '?limit=50')).items.map((c) => [
          c.title,
          c.customValues[String(client.id)] ?? null,
          c.customValues[String(note.id)] ?? null,
        ]);
      expect(await values()).toEqual(
        titles.map((title, i) => [title, chosen(i).id, i === 0 ? 'conservée' : null]),
      );
      const orphans = await api<Record<string, { items: { title: string }[] }>>(
        request,
        alice,
        'GET',
        `/api/boards/${board.id}/cards?${new URLSearchParams({
          [`cf[${client.id}]`]: globex.id,
          lists: String(list.id),
        })}`,
        200,
      );
      expect(
        Object.values(orphans)
          .flatMap((p) => p.items.map((c) => c.title))
          .sort(),
        'valeurs orphelines toujours filtrables par leur id',
      ).toEqual(titles.filter((_, i) => i % 2 === 1));
      await closeSettings(page);
      await openCardFromBoard(page, cards[1].id, 'Bravo');
      await expect(fieldInput(page, client.id).locator('option')).toHaveText(['—', 'ACME']);
      expect((await getCard(request, alice, cards[1].id)).customValues[String(client.id)]).toBe(
        globex.id,
      );
      await cardModal(page).getByRole('button', { exact: true, name: 'Fermer' }).click();

      // Supprimer le champ : confirmation, 204 ; ses dix valeurs disparaissent, pas celles de Note.
      const again = await openSettingsTab(page, 'Champs');
      await fieldBlock(again, 'Liste déroulante')
        .getByRole('button', { name: 'Supprimer le champ' })
        .click();
      const dialog = confirmDialog(page, 'Supprimer le champ ?');
      await expect(dialog).toContainText(
        '« Client » et ses valeurs sur toutes les cartes seront supprimés.',
      );
      await t3Action(page, 'DELETE', `/api/custom-fields/${client.id}`, 204, () =>
        dialog.getByRole('button', { exact: true, name: 'Supprimer' }).click(),
      );
      await expect(fieldBlock(again, 'Liste déroulante')).toHaveCount(0);
      await expect(fieldBlock(again, 'Texte')).toHaveCount(1);

      expect(await values()).toEqual(
        titles.map((title, i) => [title, null, i === 0 ? 'conservée' : null]),
      );
      await reloadBoard(page, board.id);
      await expect(tileChips(page, 'Alpha')).toHaveText([/^\s*Note\s+conservée\s*$/]);
      await expect(tileChips(page, 'Bravo')).toHaveCount(0);
      await openCardFromBoard(page, cards[0].id, 'Alpha');
      await expect(fieldInput(page, client.id)).toHaveCount(0);
      await expect(fieldInput(page, note.id)).toHaveValue('conservée');
      await expectError(
        await call(request, alice, 'PUT', `/api/cards/${cards[0].id}/custom-fields/${client.id}`, {
          value: acme.id,
        }),
        404,
        NOT_FOUND,
      );
      // Ni le retrait d'option ni la suppression du champ ne créent d'activité.
      const historyAfter = await Promise.all(
        cards.map(async (c) => (await activities(request, alice, c.id)).length),
      );
      expect(historyAfter).toEqual(historyBefore);
    },
  );

  test(
    'SC-CARD-012 / SC-CARD-020 / SC-CARD-022 — valeurs limites relues après rechargement : -1.5e-7, texte de 2 000 points de code finissant par un emoji, option orpheline, checklist « supprimer le 2e puis ajouter », étiquette non ASCII renommée, filtres',
    { tag: '@board' },
    async ({ page, request }) => {
      const bea = await createBoardAccount(request, 'SC-CARD-020-L', 'Bea');
      const { board, lists } = await boardWithLists(request, bea, ['Jalons']);
      const [charlie, delta] = await createCards(request, bea, lists[0].id, ['Charlie', 'Delta']);
      const token = `lim${suffix()}`;
      const chars = Array.from(`${token} Données synthétiques — `);
      const pattern = Array.from('àéîõü東京ß ');
      while (chars.length < 1999) chars.push(pattern[chars.length % pattern.length]);
      const text = `${chars.join('')}🚀`;
      expect(codePoints(text)).toBe(2000);
      const team = await createLabel(request, bea, board.id, {
        color: '#22c55e',
        name: 'Équipe 東京',
      });
      const status = await createField(request, bea, board.id, {
        name: 'Statut',
        options: [
          { color: '#22c55e', id: 'pret0001', label: 'Prêt ✅' },
          { color: '#ef4444', id: 'bloq0002', label: 'Bloqué' },
        ],
        type: 'select',
      });
      const measure = await createField(request, bea, board.id, { name: 'Mesure', type: 'number' });
      const note = await createField(request, bea, board.id, { name: 'Commentaire', type: 'text' });
      await patchCard(request, bea, charlie.id, { labelIds: [team.id] });
      await setValue(request, bea, delta.id, status.id, 'pret0001');

      await openCardByUrl(page, bea, board.id, charlie.id);
      const valueUrl = (fieldId: number) => `/api/cards/${charlie.id}/custom-fields/${fieldId}`;
      const steps: [number, string, unknown, () => Promise<unknown>][] = [
        [measure.id, '-1.5e-7', -1.5e-7, () => typeValue(page, measure.id, '-1.5e-7')],
        [note.id, text, text, () => typeValue(page, note.id, text)],
        [
          status.id,
          'bloq0002',
          'bloq0002',
          () => fieldInput(page, status.id).selectOption({ label: 'Bloqué' }),
        ],
      ];
      for (const [fieldId, sent, stored, action] of steps) {
        const response = await t3Action(page, 'PUT', valueUrl(fieldId), 200, action);
        expect(sentBody(response)).toEqual({ value: sent });
        const detail = (await response.json()) as CardDetailDto;
        expect(detail.customValues[String(fieldId)]).toEqual(stored);
      }

      // Checklist : trois éléments, suppression du 2e, ajout en position 3 (E25), coche.
      const input = cardModal(page).getByPlaceholder('Ajouter un élément…');
      const add = async (content: string) => {
        await input.fill(content);
        const response = await t3Action(
          page,
          'POST',
          `/api/cards/${charlie.id}/checklist`,
          201,
          () => input.press('Enter'),
        );
        return (await response.json()) as ChecklistItemDto;
      };
      await add('Un');
      const two = await add('Deux');
      await add('Trois');
      await t3Action(page, 'DELETE', `/api/checklist/${two.id}`, 204, () =>
        checklistRows(page)
          .filter({ hasText: 'Deux' })
          .getByRole('button', { name: 'Supprimer' })
          .click(),
      );
      await add('Quatre');
      await t3Action(page, 'PATCH', /^\/api\/checklist\/\d+$/, 200, () =>
        checklistBox(page, 'Un').check(),
      );

      // Option « Bloqué » retirée et étiquette renommée depuis les paramètres du tableau.
      await openBoard(page, bea, board.id);
      let drawer = await openSettingsTab(page, 'Champs');
      await t3Action(page, 'PATCH', `/api/custom-fields/${status.id}`, 200, () =>
        optionChips(fieldBlock(drawer, 'Liste déroulante'))
          .filter({ hasText: 'Bloqué' })
          .getByRole('button', { name: 'Retirer' })
          .click(),
      );
      await closeSettings(page);
      drawer = await openSettingsTab(page, 'Étiquettes');
      await drawer
        .getByRole('listitem')
        .filter({ has: page.getByText('Équipe 東京', { exact: true }) })
        .getByRole('button', { name: 'Modifier' })
        .click();
      const edit = drawer.locator('.label-edit');
      await edit.getByRole('textbox').fill('Équipe Ōsaka');
      await t3Action(page, 'PATCH', `/api/labels/${team.id}`, 200, () =>
        edit.getByRole('button', { name: 'Enregistrer' }).click(),
      );

      // Relecture après rechargement : tuile, fiche et API.
      await gotoBoard(page, board.id);
      await expect(tileLabels(page, 'Charlie')).toHaveText(['Équipe Ōsaka']);
      await expect(tileChecklist(page, 'Charlie')).toHaveText('1/3');
      const detail = await gotoCard(page, board.id, charlie.id);
      expect(detail.customValues[String(measure.id)]).toBe(-1.5e-7);
      expect(detail.customValues[String(note.id)]).toBe(text);
      expect(detail.customValues[String(status.id)]).toBe('bloq0002');
      expect(detail.checklist.map((i) => [i.content, i.done, i.position])).toEqual([
        ['Un', true, 0],
        ['Trois', false, 2],
        ['Quatre', false, 3],
      ]);
      await expect(fieldInput(page, measure.id)).toHaveValue('-1.5e-7');
      await expect(fieldInput(page, note.id)).toHaveValue(text);
      await expect(fieldInput(page, status.id).locator('option')).toHaveText(['—', 'Prêt ✅']);
      await expect(checklistRows(page)).toHaveText(['Un', 'Trois', 'Quatre']);
      await expect(checklistBox(page, 'Un')).toBeChecked();
      await expect(checklistProgress(page)).toHaveText('33%');
      await expect(cardModal(page).locator('span.label')).toHaveText(['Équipe Ōsaka']);

      // Filtres : texte non ASCII, option encore définie, option orpheline.
      const filtered = async (query: Record<string, string>) => {
        const pages = await api<Record<string, { items: { title: string }[] }>>(
          request,
          bea,
          'GET',
          `/api/boards/${board.id}/cards?${new URLSearchParams({ lists: String(lists[0].id), ...query })}`,
          200,
        );
        return Object.values(pages).flatMap((p) => p.items.map((c) => c.title));
      };
      expect(await filtered({ q: token })).toEqual(['Charlie']);
      expect(await filtered({ [`cf[${status.id}]`]: 'pret0001' })).toEqual(['Delta']);
      expect(await filtered({ [`cf[${status.id}]`]: 'bloq0002' })).toEqual(['Charlie']);

      // Valeur modifiée après tout cela, puis relue.
      await t3Action(page, 'PUT', valueUrl(measure.id), 200, () =>
        typeValue(page, measure.id, '42'),
      );
      expect((await gotoCard(page, board.id, charlie.id)).customValues[String(measure.id)]).toBe(
        42,
      );
      await expect(fieldInput(page, measure.id)).toHaveValue('42');
    },
  );
});
