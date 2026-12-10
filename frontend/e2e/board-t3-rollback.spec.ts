import { APIRequestContext, expect, Page } from '@playwright/test';

import { TestAccount } from './support/accounts';
import { createBoardAccount, suffix } from './support/boards';
import {
  api,
  boardConfig,
  BoardConfig,
  boardWithLists,
  CardDetailDto,
  cardModal,
  createCards,
  getCard,
  openBoard,
  openCardByUrl,
  patchCard,
  test,
} from './support/cards';
import {
  addItem,
  checklistBox,
  ChecklistItemDto,
  checklistRows,
  codePoints,
  createField,
  createLabel,
  fieldBlock,
  fieldInput,
  openSettingsTab,
  optionChips,
  patchItem,
  sentBody,
  setValue,
  t3Action,
  tileLabels,
} from './support/t3';
import {
  Dataset,
  filteredTitles,
  readState,
  relogin,
  requireDataset,
  requirePasses,
  RollbackState,
  snapshot,
  writeState,
} from './support/t3-rollback';

// SC-CARD-051 — retour arrière de T3 : relecture par Symfony, volet front (ordre de travail T3 §7,
// phase-3-board-service.md §7.4, frontend.md §10.4 et §11.1 ; D-F-T3-3 et D-F-T3-5). Un seul test,
// dont le corps dépend de la configuration, jouée dans l'ordre C1 → C5 → C4 → C3 → C2 → C0 sur la
// même pile (C5 relit « a » sans le modifier et enregistre sa passe) :
// - C1 (T3 sur Symfony) écrit le jeu « a » ;
// - C4 (T3 et T4 sur board-service) relit « a » à l'identique, sans le modifier ;
// - C3 (T3 sur board-service) relit « a » à l'identique, le modifie, puis écrit le jeu « b »
//   (-1.5e-7, texte de 2 000 points de code finissant par un emoji, option orpheline, checklist
//   « supprimer le 2e puis ajouter ») ;
// - C2 (retour de T3 seule sur Symfony) relit « a » et « b », puis Symfony modifie « b » et relit ;
// - C0 (tout sur Symfony) relit « a » et « b ».
// Les comparaisons portent sur le rendu et les champs T3 des réponses (empreinte), pas sur les
// corps complets.

// Le titre est lu à la collecte, sans échouer : les autres suites tournent sans cette variable.
const label = process.env['E2E_BOARD_CONFIG'] ?? 'configuration non définie';

/** Texte de 2 000 points de code : jeton ASCII (recherche q), non-ASCII, emoji en dernier. */
function longText(token: string): string {
  const chars = Array.from(`${token} Données synthétiques — `);
  const pattern = Array.from('àéîõü東京ß ');
  while (chars.length < 1999) chars.push(pattern[chars.length % pattern.length]);
  chars.push('🚀');
  return chars.join('');
}

/** Relecture à l'identique d'un jeu, puis empreinte inchangée. */
async function expectReread(
  page: Page,
  request: APIRequestContext,
  dataset: Dataset,
  current: BoardConfig,
): Promise<TestAccount> {
  const account = await relogin(request, dataset, current);
  expect(
    await snapshot(page, request, account, dataset),
    `jeu écrit en ${dataset.writtenIn}, modifié en dernier en ${dataset.updatedIn}, relu en ${current}`,
  ).toEqual(dataset.snapshot);
  return account;
}

/** C1 : jeu « a » écrit par Symfony (T3 sur api:80), par l'API. */
async function writeA(page: Page, request: APIRequestContext): Promise<Dataset> {
  const alice = await createBoardAccount(request, 'SC-CARD-051-C1', 'Alice');
  const { board, lists } = await boardWithLists(request, alice, ['Suivi']);
  const [alpha, bravo] = await createCards(request, alice, lists[0].id, ['Alpha', 'Bravo']);
  const token = `rb51a${suffix()}`;
  const priority = await createLabel(request, alice, board.id, {
    color: '#0ea5e9',
    name: 'Priorité client',
  });
  const retro = await createLabel(request, alice, board.id, { name: 'Rétro' });
  const field = (data: Record<string, unknown>) => createField(request, alice, board.id, data);
  const region = await field({
    name: 'Région',
    options: [
      { color: '#ef4444', id: 'idf00001', label: 'Île-de-France' },
      { label: 'Côte d’Azur' },
    ],
    type: 'select',
  });
  const amount = await field({ name: 'Montant', type: 'number' });
  const due = await field({ name: 'Échéance', type: 'date' });
  const valid = await field({ name: 'Validé', type: 'checkbox' });
  const link = await field({ name: 'Lien', type: 'url' });
  const note = await field({ name: 'Note', type: 'text' });
  const internal = await field({ name: 'Interne', showOnCard: false, type: 'text' });

  const put = (cardId: number, fieldId: number, value: unknown) =>
    setValue(request, alice, cardId, fieldId, value);
  await put(alpha.id, region.id, 'idf00001');
  await put(alpha.id, amount.id, '1e3');
  await put(alpha.id, due.id, '2026-12-01');
  await put(alpha.id, valid.id, true);
  await put(alpha.id, link.id, 'https://exemple.fr/a/b');
  await put(alpha.id, note.id, `Réunion ${token} à Montréal 🚚`);
  await put(alpha.id, internal.id, 'Réservé');
  await put(bravo.id, region.id, region.options[1].id);
  await put(bravo.id, amount.id, '12.50');
  await put(bravo.id, valid.id, true);
  await patchCard(request, alice, alpha.id, { labelIds: [priority.id, retro.id] });
  await patchCard(request, alice, bravo.id, { labelIds: [priority.id] });
  const items: ChecklistItemDto[] = [];
  for (const content of ['Préparer', 'Relire', 'Livrer']) {
    items.push(await addItem(request, alice, alpha.id, content));
  }
  expect(items.map((i) => i.position)).toEqual([0, 1, 2]);
  await patchItem(request, alice, items[1].id, { done: true });

  const dataset = {
    boardId: board.id,
    cards: [
      { id: alpha.id, title: 'Alpha' },
      { id: bravo.id, title: 'Bravo' },
    ],
    detailCardId: alpha.id,
    email: alice.email,
    filters: {
      label: { q: 'Priorité client' },
      region: { [`cf[${region.id}]`]: 'idf00001' },
      token: { q: token },
      valid: { [`cf[${valid.id}]`]: 'true' },
    },
    ids: {
      amount: amount.id,
      relire: items[1].id,
      retro: retro.id,
    },
    listId: lists[0].id,
    password: alice.password,
  };
  for (const [name, titles] of [
    ['label', ['Alpha', 'Bravo']],
    ['region', ['Alpha']],
    ['token', ['Alpha']],
    ['valid', ['Alpha', 'Bravo']],
  ] as const) {
    expect(await filteredTitles(request, alice, dataset, dataset.filters[name]), name).toEqual([
      ...titles,
    ]);
  }
  return {
    ...dataset,
    snapshot: await snapshot(page, request, alice, dataset),
    updatedIn: 'C1',
    writtenIn: 'C1',
  };
}

/** C3 : board-service modifie le jeu « a » (étiquette, coche, valeur), par l'API. */
async function modifyA(
  page: Page,
  request: APIRequestContext,
  alice: TestAccount,
  a: Dataset,
): Promise<Dataset> {
  expect(
    await api(request, alice, 'PATCH', `/api/labels/${a.ids['retro']}`, 200, {
      name: 'Rétrospective',
    }),
  ).toEqual({ color: '#6366f1', id: a.ids['retro'], name: 'Rétrospective' });
  expect(await patchItem(request, alice, Number(a.ids['relire']), { done: false })).toMatchObject({
    content: 'Relire',
    done: false,
  });
  const detail = await setValue(request, alice, a.detailCardId, Number(a.ids['amount']), '7');
  expect(detail.customValues[String(a.ids['amount'])]).toBe(7);
  const updated = await snapshot(page, request, alice, a);
  expect(updated.api.labels).toContainEqual(['Rétrospective', '#6366f1']);
  expect(updated.screen.detail.checklist).toEqual([
    ['Préparer', false],
    ['Relire', false],
    ['Livrer', false],
  ]);
  expect(updated.screen.detail.fields).toContainEqual(['Montant', '7']);
  return { ...a, snapshot: updated, updatedIn: 'C3' };
}

/** C3 : jeu « b » écrit par board-service, à l'écran pour les valeurs limites. */
async function writeB(page: Page, request: APIRequestContext): Promise<Dataset> {
  const bea = await createBoardAccount(request, 'SC-CARD-051-C3', 'Bea');
  const { board, lists } = await boardWithLists(request, bea, ['Jalons']);
  const [charlie, delta] = await createCards(request, bea, lists[0].id, ['Charlie', 'Delta']);
  const token = `rb51b${suffix()}`;
  const text = longText(token);
  expect(codePoints(text)).toBe(2000);
  const team = await createLabel(request, bea, board.id, { color: '#22c55e', name: 'Équipe 東京' });
  const field = (data: Record<string, unknown>) => createField(request, bea, board.id, data);
  const status = await field({
    name: 'Statut',
    options: [
      { color: '#22c55e', id: 'pret0001', label: 'Prêt ✅' },
      { color: '#ef4444', id: 'bloq0002', label: 'Bloqué' },
    ],
    type: 'select',
  });
  const measure = await field({ name: 'Mesure', type: 'number' });
  const comment = await field({ name: 'Commentaire', type: 'text' });
  const milestone = await field({ name: 'Jalon', type: 'date' });
  const done = await field({ name: 'Fait', type: 'checkbox' });
  const site = await field({ name: 'Site', type: 'url' });
  await patchCard(request, bea, charlie.id, { labelIds: [team.id] });
  await setValue(request, bea, delta.id, status.id, 'pret0001');

  // Valeurs saisies dans la fiche de Charlie (board-service).
  await openCardByUrl(page, bea, board.id, charlie.id);
  const valueUrl = (fieldId: number) => `/api/cards/${charlie.id}/custom-fields/${fieldId}`;
  const typed = async (fieldId: number, value: string) => {
    await fieldInput(page, fieldId).fill(value);
    await fieldInput(page, fieldId).press('Tab');
  };
  const steps: [number, unknown, unknown, () => Promise<void>][] = [
    [measure.id, '-1.5e-7', -1.5e-7, () => typed(measure.id, '-1.5e-7')],
    [comment.id, text, text, () => typed(comment.id, text)],
    [
      status.id,
      'bloq0002',
      'bloq0002',
      async () => {
        await fieldInput(page, status.id).selectOption({ label: 'Bloqué' });
      },
    ],
    [
      milestone.id,
      '2027-07-15',
      '2027-07-15',
      () => fieldInput(page, milestone.id).fill('2027-07-15'),
    ],
    [done.id, true, true, () => fieldInput(page, done.id).check()],
    [
      site.id,
      'https://exemple.fr/site',
      'https://exemple.fr/site',
      () => typed(site.id, 'https://exemple.fr/site'),
    ],
  ];
  for (const [fieldId, sent, stored, action] of steps) {
    const response = await t3Action(page, 'PUT', valueUrl(fieldId), 200, action);
    expect(sentBody(response)).toEqual({ value: sent });
    const detail = (await response.json()) as CardDetailDto;
    expect(detail.customValues[String(fieldId)]).toEqual(stored);
  }

  // Checklist : trois éléments, suppression du 2e, ajout (E25 corrigé : position 3).
  const input = cardModal(page).getByPlaceholder('Ajouter un élément…');
  const created: ChecklistItemDto[] = [];
  for (const content of ['Un', 'Deux', 'Trois']) {
    await input.fill(content);
    const response = await t3Action(page, 'POST', `/api/cards/${charlie.id}/checklist`, 201, () =>
      input.press('Enter'),
    );
    created.push((await response.json()) as ChecklistItemDto);
  }
  await t3Action(page, 'DELETE', `/api/checklist/${created[1].id}`, 204, () =>
    checklistRows(page)
      .filter({ hasText: 'Deux' })
      .getByRole('button', { name: 'Supprimer' })
      .click(),
  );
  await input.fill('Quatre');
  await t3Action(page, 'POST', `/api/cards/${charlie.id}/checklist`, 201, () =>
    input.press('Enter'),
  );
  expect(
    (await getCard(request, bea, charlie.id)).checklist.map((i) => [i.content, i.position]),
  ).toEqual([
    ['Un', 0],
    ['Trois', 2],
    ['Quatre', 3],
  ]);

  // Option orpheline : « Bloqué » retirée dans l'onglet Champs ; la valeur de Charlie reste.
  await openBoard(page, bea, board.id);
  const drawer = await openSettingsTab(page, 'Champs');
  await t3Action(page, 'PATCH', `/api/custom-fields/${status.id}`, 200, () =>
    optionChips(fieldBlock(drawer, 'Liste déroulante'))
      .filter({ hasText: 'Bloqué' })
      .getByRole('button', { name: 'Retirer' })
      .click(),
  );
  expect((await getCard(request, bea, charlie.id)).customValues[String(status.id)]).toBe(
    'bloq0002',
  );

  const dataset = {
    boardId: board.id,
    cards: [
      { id: charlie.id, title: 'Charlie' },
      { id: delta.id, title: 'Delta' },
    ],
    detailCardId: charlie.id,
    email: bea.email,
    filters: {
      done: { [`cf[${done.id}]`]: 'true' },
      orphan: { [`cf[${status.id}]`]: 'bloq0002' },
      ready: { [`cf[${status.id}]`]: 'pret0001' },
      token: { q: token },
    },
    ids: { measure: measure.id, team: team.id },
    listId: lists[0].id,
    password: bea.password,
  };
  for (const [name, titles] of [
    ['done', ['Charlie']],
    ['orphan', ['Charlie']],
    ['ready', ['Delta']],
    ['token', ['Charlie']],
  ] as const) {
    expect(await filteredTitles(request, bea, dataset, dataset.filters[name]), name).toEqual([
      ...titles,
    ]);
  }
  return {
    ...dataset,
    snapshot: await snapshot(page, request, bea, dataset),
    updatedIn: 'C3',
    writtenIn: 'C3',
  };
}

/**
 * C2 : Symfony ajoute un élément à la checklist du jeu « a » (positions 0 à 2 écrites par Symfony :
 * aucune égalité). Sur « b », les positions 0, 2, 3 de board-service (E25 corrigé) donneraient à
 * Symfony la position 3 en doublon, que Symfony ne départage pas (tri par position seule) : ce
 * constat relève de RB5, pas d'une relecture « à l'identique » à l'écran.
 */
async function extendA(
  page: Page,
  request: APIRequestContext,
  alice: TestAccount,
  a: Dataset,
): Promise<Dataset> {
  const added = await addItem(request, alice, a.detailCardId, 'Archiver');
  expect(added).toMatchObject({ content: 'Archiver', done: false, position: 3 });
  const updated = await snapshot(page, request, alice, a);
  expect(updated.screen.detail.checklist).toEqual([
    ['Préparer', false],
    ['Relire', false],
    ['Livrer', false],
    ['Archiver', false],
  ]);
  return { ...a, snapshot: updated, updatedIn: 'C2' };
}

/** C2 : Symfony modifie le jeu « b » à l'écran (étiquette, coche, valeur), puis relit. */
async function modifyB(
  page: Page,
  request: APIRequestContext,
  bea: TestAccount,
  b: Dataset,
): Promise<Dataset> {
  const charlie = b.detailCardId;
  const measure = Number(b.ids['measure']);
  await openBoard(page, bea, b.boardId);
  const drawer = await openSettingsTab(page, 'Étiquettes');
  await drawer
    .getByRole('listitem')
    .filter({ has: page.getByText('Équipe 東京', { exact: true }) })
    .getByRole('button', { name: 'Modifier' })
    .click();
  const edit = drawer.locator('.label-edit');
  await edit.getByRole('textbox').fill('Équipe Ōsaka');
  await t3Action(page, 'PATCH', `/api/labels/${b.ids['team']}`, 200, () =>
    edit.getByRole('button', { name: 'Enregistrer' }).click(),
  );

  await openCardByUrl(page, bea, b.boardId, charlie);
  await t3Action(page, 'PATCH', /^\/api\/checklist\/\d+$/, 200, () =>
    checklistBox(page, 'Un').check(),
  );
  const changed = await t3Action(
    page,
    'PUT',
    `/api/cards/${charlie}/custom-fields/${measure}`,
    200,
    async () => {
      await fieldInput(page, measure).fill('42');
      await fieldInput(page, measure).press('Tab');
    },
  );
  expect(((await changed.json()) as CardDetailDto).customValues[String(measure)]).toBe(42);

  // Relecture après rechargement.
  await openBoard(page, bea, b.boardId);
  await expect(tileLabels(page, 'Charlie')).toHaveText(['Équipe Ōsaka']);
  const detail = await getCard(request, bea, charlie);
  expect(detail.customValues[String(measure)]).toBe(42);
  expect(detail.checklist.map((i) => [i.content, i.done, i.position])).toEqual([
    ['Un', true, 0],
    ['Trois', false, 2],
    ['Quatre', false, 3],
  ]);
  const updated = await snapshot(page, request, bea, b);
  expect(updated.screen.detail.fields).toContainEqual(['Mesure', '42']);
  expect(updated.api.labels).toContainEqual(['Équipe Ōsaka', '#22c55e']);
  return { ...b, snapshot: updated, updatedIn: 'C2' };
}

test.describe('Retour arrière de T3', () => {
  test.use({ timezoneId: 'Europe/Paris' });

  test(
    `SC-CARD-051 — retour arrière de T3 : écritures de Symfony relues par board-service, écritures de board-service relues et modifiées par Symfony, relecture complète par Symfony [${label}]`,
    { tag: '@board' },
    async ({ page, request }) => {
      const config = boardConfig();
      if (config === 'C1') {
        // Ouverture du cycle : l'état d'une exécution antérieure est effacé.
        writeState({ passes: ['C1'] });
        const a = await writeA(page, request);
        writeState({ a, passes: ['C1'] });
        return;
      }

      const state: RollbackState = readState();
      if (config === 'C5') {
        // Saut C1 → C5 (CI seulement, T2 à T5 sur board-service) : « a » relu sans modification,
        // puis la passe est enregistrée (frontend.md §12.1).
        requirePasses(state, ['C1'], config);
        const a = requireDataset(state, 'a', config);
        writeState({ a, passes: [...state.passes, 'C5'] });
        await expectReread(page, request, a, config);
        return;
      }

      if (config === 'C4') {
        // Saut C1 → C4 (CI seulement) : « a » relu par board-service, sans écriture T3.
        requirePasses(state, ['C1'], config);
        const a = requireDataset(state, 'a', config);
        writeState({ a, passes: [...state.passes, 'C4'] });
        await expectReread(page, request, a, config);
        return;
      }

      if (config === 'C3') {
        requirePasses(state, ['C1', 'C4'], config);
        const a = requireDataset(state, 'a', config);
        // « b » sera réécrit : celui d'une exécution antérieure ne doit jamais être relu.
        const next: RollbackState = { a, passes: [...state.passes, 'C3'] };
        writeState(next);
        const alice = await expectReread(page, request, a, config);
        next.a = await modifyA(page, request, alice, a);
        writeState(next);
        next.b = await writeB(page, request);
        writeState(next);
        return;
      }

      if (config === 'C2') {
        requirePasses(state, ['C1', 'C4', 'C3'], config);
        const a = requireDataset(state, 'a', config);
        const b = requireDataset(state, 'b', config);
        const next: RollbackState = { ...state, passes: [...state.passes, 'C2'] };
        writeState(next);
        const alice = await expectReread(page, request, a, config);
        const bea = await expectReread(page, request, b, config);
        next.b = await modifyB(page, request, bea, b);
        writeState(next);
        next.a = await extendA(page, request, alice, a);
        writeState(next);
        return;
      }

      // C0 : tout sur Symfony ; relecture complète des deux jeux.
      requirePasses(state, ['C1', 'C4', 'C3', 'C2'], config);
      const a = requireDataset(state, 'a', config);
      const b = requireDataset(state, 'b', config);
      writeState({ ...state, passes: [...state.passes, 'C0'] });
      await expectReread(page, request, a, config);
      const bea = await expectReread(page, request, b, config);
      const charlie = await getCard(request, bea, b.detailCardId);
      const measure = String(b.ids['measure']);
      expect(charlie.customValues[measure]).toBe(42);
      const comment = Object.values(charlie.customValues).find(
        (v) => typeof v === 'string' && v.endsWith('🚀'),
      ) as string;
      expect(codePoints(comment)).toBe(2000);
      expect(Object.values(charlie.customValues)).toContain('bloq0002');
    },
  );
});
