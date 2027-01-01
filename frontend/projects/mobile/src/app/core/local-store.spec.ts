// Contrat de la base locale, joué à l'identique sur la base SQLite et sur le remplaçant en mémoire du
// navigateur : ce qui se lit en mode essai se lit de la même façon sur le téléphone.
import { Type } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { FakeSecureStore, USER } from '../../../testing/fakes';
import { attachment, board, card, snapshot, summary } from '../../../testing/fixtures';
import { FakeDevice, FakeSqliteConnection } from '../../../testing/sqlite-fake';
import { MemoryLocalStore } from '../platform/platform.browser';
import {
  CapacitorLocalStore,
  DATABASE_REMOVER,
  FILE_HEAD_READER,
  SQLITE_CONNECTION,
} from './capacitor-local-store';
import { LocalStore, StaleWriteError, StoredFile } from './local-store';
import { SecureStore } from './secure-store';

const file = (path: string, changes: Partial<StoredFile> = {}): StoredFile => ({
  boardId: 1,
  cardId: 101,
  kind: 'thumb',
  mime: 'image/webp',
  name: 'plan.webp',
  path,
  size: 100,
  source: `/uploads/${path}`,
  usedAt: 1000,
  ...changes,
});

describe.each<[string, Type<LocalStore>]>([
  ['SQLite', CapacitorLocalStore],
  ['mémoire', MemoryLocalStore],
])('Base locale (%s)', (_, type) => {
  let store: LocalStore;

  const ids = (rows: { id: number }[]) => rows.map((row) => row.id);
  const all = { limit: 50, offset: 0, search: '' };

  beforeEach(() => {
    const device = new FakeDevice();
    TestBed.configureTestingModule({
      providers: [
        type,
        { provide: SQLITE_CONNECTION, useValue: new FakeSqliteConnection(device) },
        { provide: FILE_HEAD_READER, useValue: device.readHead },
        { provide: DATABASE_REMOVER, useValue: device.remove },
        { provide: SecureStore, useValue: new FakeSecureStore() },
      ],
    });
    store = TestBed.inject(type);
  });

  it('SC-MOB-040 les tableaux sont relus dans l’ordre du serveur, sans heure tant que rien n’est copié', async () => {
    await expect(store.boards()).resolves.toEqual([]);

    await store.saveBoards(store.generation, [summary(2), summary(1, { favorite: true })]);

    await expect(store.boards()).resolves.toEqual([
      { board: summary(2), syncedAt: null },
      { board: summary(1, { favorite: true }), syncedAt: null },
    ]);
    await expect(store.boardCopy(1)).resolves.toBeNull();
  });

  it('SC-MOB-040 tableau, cartes et carte complète relus, avec l’ETag et l’heure', async () => {
    const full = card(102, 11, {
      checklist: [{ content: 'Câble', done: true, id: 1, position: 0 }],
      comments: [{ author: USER, content: '<p>Vu</p>', createdAt: '2026-12-21T08:00:00Z', id: 3 }],
      description: '<p>Poser le tableau</p>',
    });
    await store.saveBoards(store.generation, [summary(1)]);

    await store.replaceBoard(
      store.generation,
      snapshot(1, [card(101, 11), full, card(103, 12)]),
      'W/"a"',
      5000,
    );

    await expect(store.boardCopy(1)).resolves.toEqual({
      board: board(1),
      etag: 'W/"a"',
      syncedAt: 5000,
    });
    expect((await store.boards())[0].syncedAt).toBe(5000);
    expect(ids(await store.cards(1, 11, all))).toEqual([101, 102]);
    expect(ids(await store.cards(1, 12, all))).toEqual([103]);
    await expect(store.card(102)).resolves.toEqual({ boardId: 1, card: full });
    await expect(store.card(999)).resolves.toBeNull();
  });

  it('SC-MOB-051 une page de cartes ne porte ni description, ni commentaires, ni pièces jointes', async () => {
    await store.saveBoards(store.generation, [summary(1)]);
    await store.replaceBoard(
      store.generation,
      snapshot(1, [card(101, 11, { description: '<p>Long texte</p>' })]),
      null,
      1,
    );

    const [face] = await store.cards(1, 11, all);

    expect(face.hasDescription).toBe(true);
    for (const heavy of ['attachments', 'checklist', 'comments', 'description']) {
      expect(face).not.toHaveProperty(heavy);
    }
  });

  it('SC-MOB-051 lecture par pages, dans l’ordre de la copie, avec le nombre de cartes par liste', async () => {
    await store.saveBoards(store.generation, [summary(1)]);
    const cards = Array.from({ length: 30 }, (__, i) => card(200 - i, 11));
    await store.replaceBoard(store.generation, snapshot(1, [...cards, card(300, 12)]), null, 1);

    expect(ids(await store.cards(1, 11, { limit: 10, offset: 20, search: '' }))).toEqual(
      ids(cards.slice(20)),
    );
    await expect(store.cardCounts(1, '')).resolves.toEqual({ 11: 30, 12: 1 });
  });

  it.each([
    ['titre, sans casse ni accent', 'ECLAIRAGE', [101]],
    ['description, balises exclues', 'gaine', [102]],
    ['balise : jamais', 'strong', []],
    ['étiquette', 'electricite', [103]],
    ['membre', 'camille', [104]],
    ['e-mail du membre', 'camille@exemple', [104]],
    ['champ texte', 'lot 42', [105]],
    ['libellé d’un choix', 'etude', [106]],
    ['caractères spéciaux de LIKE', '100%_', [107]],
    ['espaces autour', '  éclairage ', [101]],
    ['apostrophe', `l'été`, [108]],
    ['rien', 'introuvable', []],
  ])('SC-MOB-048 recherche locale : %s', async (__, search, found) => {
    await store.saveBoards(store.generation, [summary(1)]);
    await store.replaceBoard(
      store.generation,
      snapshot(1, [
        card(101, 11, { title: 'Éclairage du hall' }),
        card(102, 11, { description: '<p><strong>Gaine</strong> technique</p>' }),
        card(103, 11, { labelIds: [5] }),
        card(104, 11, { assignees: [USER] }),
        card(105, 11, { customValues: { 7: 'Lot 42' } }),
        card(106, 11, { customValues: { 8: 'p1' } }),
        card(107, 11, { title: 'Remise 100%_net' }),
        card(108, 11, { title: "Avant l’été, dans l'été" }),
      ]),
      null,
      1,
    );

    expect(ids(await store.cards(1, 11, { ...all, search }))).toEqual(found);
    await expect(store.cardCounts(1, search)).resolves.toEqual(
      found.length ? { 11: found.length } : {},
    );
  });

  it('SC-MOB-041 une copie remplace tout le tableau, sans toucher aux autres', async () => {
    await store.saveBoards(store.generation, [summary(1), summary(2)]);
    await store.replaceBoard(store.generation, snapshot(1), 'a', 1);
    await store.replaceBoard(store.generation, snapshot(2), 'b', 1);

    await store.replaceBoard(store.generation, snapshot(1, [card(150, 12)]), 'c', 2);

    await expect(store.card(101)).resolves.toBeNull();
    expect(ids(await store.cards(1, 12, all))).toEqual([150]);
    expect((await store.boardCopy(1))!.etag).toBe('c');
    expect(ids(await store.cards(2, 21, all))).toEqual([201]);
    expect((await store.boardCopy(2))!.etag).toBe('b');
  });

  it('SC-MOB-041 copie d’un tableau qui n’est plus dans la liste : rien d’enregistré', async () => {
    await store.saveBoards(store.generation, [summary(2)]);

    await store.replaceBoard(store.generation, snapshot(1), 'a', 1);

    await expect(store.boardCopy(1)).resolves.toBeNull();
    await expect(store.card(101)).resolves.toBeNull();
  });

  it('SC-MOB-041 une carte passée d’un tableau à l’autre suit la dernière copie', async () => {
    await store.saveBoards(store.generation, [summary(1), summary(2)]);
    await store.replaceBoard(store.generation, snapshot(1, [card(101, 11)]), 'a', 1);

    await store.replaceBoard(store.generation, snapshot(2, [card(101, 21)]), 'b', 2);

    expect((await store.card(101))!.boardId).toBe(2);
    expect(await store.cards(1, 11, all)).toEqual([]);
  });

  it('SC-MOB-041 « rien de changé » : seule l’heure avance', async () => {
    await store.saveBoards(store.generation, [summary(1)]);
    await store.replaceBoard(store.generation, snapshot(1), 'a', 1);

    await store.markSynced(store.generation, 1, 9);

    await expect(store.boardCopy(1)).resolves.toEqual({ board: board(1), etag: 'a', syncedAt: 9 });
    expect(ids(await store.cards(1, 11, all))).toEqual([101]);
  });

  it('SC-MOB-041 effacement d’un tableau : copie, cartes et fiches de fichiers, lui seul', async () => {
    await store.saveBoards(store.generation, [summary(1), summary(2)]);
    await store.replaceBoard(store.generation, snapshot(1), 'a', 1);
    await store.replaceBoard(store.generation, snapshot(2), 'b', 1);
    await store.saveFile(store.generation, file('un'));
    await store.saveFile(store.generation, file('deux', { boardId: 2 }));

    await store.removeBoard(store.generation, 1);

    expect(ids((await store.boards()).map((row) => row.board))).toEqual([2]);
    await expect(store.boardCopy(1)).resolves.toBeNull();
    await expect(store.card(101)).resolves.toBeNull();
    expect((await store.files()).map((f) => f.path)).toEqual(['deux']);
  });

  it('SC-MOB-041 tableau absent de la liste : effacé ; les autres gardent leur copie', async () => {
    await store.saveBoards(store.generation, [summary(1), summary(2)]);
    await store.replaceBoard(store.generation, snapshot(1), 'a', 1);
    await store.replaceBoard(store.generation, snapshot(2), 'b', 1);
    await store.saveFile(store.generation, file('un'));

    await store.saveBoards(store.generation, [summary(2, { title: 'Renommé' }), summary(3)]);

    expect((await store.boards()).map((row) => row.board.title)).toEqual(['Renommé', 'Tableau 3']);
    await expect(store.card(101)).resolves.toBeNull();
    await expect(store.files()).resolves.toEqual([]);
    expect((await store.boardCopy(2))!.etag).toBe('b');
  });

  it('SC-MOB-045 fiches de fichiers : écrites, remplacées, datées, retirées', async () => {
    await store.saveFile(store.generation, file('a'));
    await store.saveFile(store.generation, file('b', { kind: 'kept' }));
    await store.saveFile(store.generation, file('a', { size: 300 }));
    await store.touchFiles(store.generation, ['a'], 2000);

    await expect(store.files()).resolves.toEqual([
      file('a', { size: 300, usedAt: 2000 }),
      file('b', { kind: 'kept' }),
    ]);

    await store.removeFiles(store.generation, ['a', 'absent']);
    expect((await store.files()).map((f) => f.path)).toEqual(['b']);
  });

  it('SC-MOB-045 images d’un tableau : couvertures et miniatures, sans doublon', async () => {
    const image = { image: true, mime: 'image/png' };
    await store.saveBoards(store.generation, [summary(1)]);
    await store.replaceBoard(
      store.generation,
      snapshot(1, [
        card(101, 11, {
          attachments: [
            attachment(1, { ...image, thumbUrl: '/uploads/mini-1.webp' }),
            attachment(2, { ...image, url: '/uploads/sans-mini.png' }),
            attachment(3),
            // Sans miniature et trop lourde pour être téléchargée d'elle-même.
            attachment(4, { ...image, size: 6_000_000, url: '/uploads/lourde.png' }),
          ],
          coverImage: '/uploads/mini-1.webp',
        }),
        card(102, 11, {
          attachments: [attachment(5, { ...image, size: 6_000_000, url: '/uploads/lourde-2.png' })],
          coverAttachmentId: 5,
          coverImage: '/uploads/lourde-2.png',
        }),
      ]),
      null,
      1,
    );

    await expect(store.images(1)).resolves.toEqual([
      { cardId: 101, source: '/uploads/mini-1.webp' },
      { cardId: 101, source: '/uploads/sans-mini.png' },
    ]);
  });

  it('SC-MOB-043 après un effacement, aucune écriture commencée avant n’aboutit', async () => {
    const before = store.generation;
    await store.saveBoards(before, [summary(1)]);
    const erased = store.destroy();

    for (const late of [
      () => store.saveBoards(before, [summary(1)]),
      () => store.replaceBoard(before, snapshot(1), 'a', 1),
      () => store.markSynced(before, 1, 1),
      () => store.removeBoard(before, 1),
      () => store.saveFile(before, file('a')),
      () => store.touchFiles(before, ['a'], 1),
      () => store.removeFiles(before, ['a']),
    ]) {
      await expect(late()).rejects.toBeInstanceOf(StaleWriteError);
    }
    await erased;

    await expect(store.boards()).resolves.toEqual([]);
    await expect(store.files()).resolves.toEqual([]);
    await expect(store.saveBoards(store.generation, [summary(3)])).resolves.toBeUndefined();
  });

  it('SC-MOB-043 une écriture déjà demandée quand l’effacement commence est abandonnée', async () => {
    const late = store.saveBoards(store.generation, [summary(1)]).catch((e: unknown) => e);
    const erased = store.destroy();

    await erased;
    await late;

    await expect(store.boards()).resolves.toEqual([]);
  });

  it('SC-MOB-044 les données lues sont celles du serveur, sans interprétation', async () => {
    const hostile = `<img src=x onerror=alert(1)>'); DROP TABLE cards; --`;
    await store.saveBoards(store.generation, [summary(1)]);

    await store.replaceBoard(
      store.generation,
      snapshot(1, [card(101, 11, { title: hostile })]),
      null,
      1,
    );

    expect((await store.card(101))!.card.title).toBe(hostile);
    expect((await store.cards(1, 11, all))[0].title).toBe(hostile);
  });
});
