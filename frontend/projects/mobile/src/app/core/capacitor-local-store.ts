import { inject, Injectable, InjectionToken } from '@angular/core';
import { CapacitorSQLite, SQLiteConnection, SQLiteDBConnection } from '@capacitor-community/sqlite';
import { registerPlugin } from '@capacitor/core';
import { Board, BoardSummary, CardDetail } from '@taskora/core/models';

import { cardFace, cardImages, searchKeyword, searchText } from './card-copy';
import {
  BoardCopy,
  BoardRow,
  CardFace,
  CardImage,
  CardPageRequest,
  EncryptionProof,
  LocalStore,
  LocalStoreUnreadableError,
  Snapshot,
  StaleWriteError,
  StoredFile,
} from './local-store';
import { SecureStore } from './secure-store';

const DATABASE = 'taskora';
const DB_KEY = 'taskora.db-key';
/** 16 premiers octets d'une base SQLite non chiffrée. */
const PLAIN_HEADER = 'SQLite format 3\u0000';

export const SQLITE_CONNECTION = new InjectionToken<SQLiteConnection>('SQLITE_CONNECTION', {
  factory: () => new SQLiteConnection(CapacitorSQLite),
  providedIn: 'root',
});

// Plugin natif de l'application (DatabaseHeaderPlugin.java). La webview ne peut pas lire le fichier
// elle-même : le serveur local de Capacitor ne sert pas le dossier `databases/`.
const DatabaseHeader = registerPlugin<{
  read(options: { url: string }): Promise<{ data: string }>;
  remove(options: { name: string }): Promise<void>;
}>('DatabaseHeader');

/** Premiers octets du fichier désigné par l'URL `file://` de la base, ou `null` si illisible. */
export const FILE_HEAD_READER = new InjectionToken<(url: string) => Promise<null | Uint8Array>>(
  'FILE_HEAD_READER',
  {
    factory: () => async (url) => {
      const { data } = await DatabaseHeader.read({ url });
      return Uint8Array.from(atob(data), (char) => char.charCodeAt(0));
    },
    providedIn: 'root',
  },
);

/**
 * Supprime une base et ses journaux sans l'ouvrir. Le plugin SQLite l'ouvre d'abord : il ne sait pas
 * supprimer une base dont la clé est perdue ou le fichier abîmé.
 */
export const DATABASE_REMOVER = new InjectionToken<(name: string) => Promise<void>>(
  'DATABASE_REMOVER',
  {
    factory: () => (name) => DatabaseHeader.remove({ name: `${name}SQLite.db` }),
    providedIn: 'root',
  },
);

interface Statement {
  statement: string;
  /** Jamais de tableaux imbriqués : le plugin recopierait leurs valeurs dans le SQL. */
  values: (null | number | string)[];
}

const SCHEMA_KEY = 'schema.version';

/**
 * Une entrée par version du schéma, jouée une seule fois et en une transaction. Ne jamais modifier une
 * entrée livrée : en ajouter une. Le plugin exige « ;\n » entre deux instructions. Noms à éviter,
 * réservés par sa synchronisation : `last_modified` et `sql_deleted`.
 */
const MIGRATIONS: string[][] = [
  [
    `CREATE TABLE boards (
      id INTEGER PRIMARY KEY NOT NULL,
      rank INTEGER NOT NULL,
      summary TEXT NOT NULL,
      board TEXT,
      etag TEXT,
      synced_at INTEGER
    )`,
    `CREATE TABLE cards (
      id INTEGER PRIMARY KEY NOT NULL,
      board_id INTEGER NOT NULL,
      list_id INTEGER NOT NULL,
      rank INTEGER NOT NULL,
      search TEXT NOT NULL,
      face TEXT NOT NULL,
      images TEXT NOT NULL,
      detail TEXT NOT NULL
    )`,
    'CREATE INDEX cards_by_list ON cards (board_id, list_id, rank)',
    `CREATE TABLE files (
      path TEXT PRIMARY KEY NOT NULL,
      board_id INTEGER NOT NULL,
      card_id INTEGER NOT NULL,
      kind TEXT NOT NULL,
      mime TEXT NOT NULL,
      name TEXT NOT NULL,
      size INTEGER NOT NULL,
      source TEXT NOT NULL,
      used_at INTEGER NOT NULL
    )`,
    'CREATE INDEX files_by_board ON files (board_id)',
  ],
];

/** Erreurs de SQLite et de SQLCipher qui désignent le fichier, pas l'opération. */
const DAMAGED = /malformed|not a database|SQLITE_(CORRUPT|NOTADB)/i;

/**
 * Base SQLCipher « taskora ». La clé (32 octets aléatoires) est gardée dans le stockage sécurisé ;
 * le plugin SQLite en conserve une copie chiffrée, son « secret ».
 *
 * Les opérations sont exécutées une à une. Toute erreur est remplacée par un message sans détail :
 * celles du plugin peuvent contenir la clé.
 */
@Injectable({ providedIn: 'root' })
export class CapacitorLocalStore extends LocalStore {
  private db: null | SQLiteDBConnection = null;
  private queue: Promise<unknown> = Promise.resolve();
  private readonly readHead = inject(FILE_HEAD_READER);
  private readonly removeDatabase = inject(DATABASE_REMOVER);
  private readonly secure = inject(SecureStore);
  private readonly sqlite = inject(SQLITE_CONNECTION);

  boardCopy(id: number): Promise<BoardCopy | null> {
    return this.enqueue(async () => {
      const [row] = await this.select<{ board: string; etag: null | string; synced_at: number }>(
        'SELECT board, etag, synced_at FROM boards WHERE id = ? AND board IS NOT NULL',
        [id],
      );
      return row
        ? { board: JSON.parse(row.board) as Board, etag: row.etag, syncedAt: row.synced_at }
        : null;
    });
  }

  boards(): Promise<BoardRow[]> {
    return this.enqueue(async () => {
      const rows = await this.select<{ summary: string; synced_at: null | number }>(
        'SELECT summary, synced_at FROM boards ORDER BY rank',
      );
      return rows.map((row) => ({
        board: JSON.parse(row.summary) as BoardSummary,
        syncedAt: row.synced_at,
      }));
    });
  }

  card(id: number): Promise<null | { boardId: number; card: CardDetail }> {
    return this.enqueue(async () => {
      const [row] = await this.select<{ board_id: number; detail: string }>(
        'SELECT board_id, detail FROM cards WHERE id = ?',
        [id],
      );
      return row ? { boardId: row.board_id, card: JSON.parse(row.detail) as CardDetail } : null;
    });
  }

  cardCounts(boardId: number, search: string): Promise<Record<number, number>> {
    return this.enqueue(async () => {
      const rows = await this.select<{ list_id: number; total: number }>(
        `SELECT list_id, COUNT(*) AS total FROM cards
         WHERE board_id = ? AND search LIKE ? ESCAPE '\\' GROUP BY list_id`,
        [boardId, likePattern(search)],
      );
      return Object.fromEntries(rows.map((row) => [row.list_id, row.total]));
    });
  }

  cards(boardId: number, listId: number, page: CardPageRequest): Promise<CardFace[]> {
    return this.enqueue(async () => {
      const rows = await this.select<{ face: string }>(
        `SELECT face FROM cards
         WHERE board_id = ? AND list_id = ? AND search LIKE ? ESCAPE '\\'
         ORDER BY rank LIMIT ? OFFSET ?`,
        [boardId, listId, likePattern(page.search), page.limit, page.offset],
      );
      return rows.map((row) => JSON.parse(row.face) as CardFace);
    });
  }

  destroy(): Promise<void> {
    this.nextGeneration();
    return this.enqueue(async () => {
      await this.deleteDatabase();
      await this.sqlite.clearEncryptionSecret();
      // En dernier : tant que le secret du plugin n'est pas effacé, on doit pouvoir recommencer.
      await this.secure.remove(DB_KEY);
    });
  }

  encryptionProof(): Promise<EncryptionProof> {
    return this.enqueue(async () => {
      const db = await this.connect();
      return {
        headerIsPlain: await this.headerIsPlain(db),
        opensOnlyWithKey: await this.sqlite.isDatabaseEncrypted(DATABASE).then(
          ({ result }) => result ?? null,
          () => null,
        ),
      };
    });
  }

  files(): Promise<StoredFile[]> {
    return this.enqueue(() =>
      this.select<StoredFile>(
        `SELECT path, board_id AS boardId, card_id AS cardId, kind, mime, name, size, source,
           used_at AS usedAt FROM files ORDER BY path`,
      ).then((rows) => rows.map((row) => ({ ...row }))),
    );
  }

  images(boardId: number): Promise<CardImage[]> {
    return this.enqueue(async () => {
      const rows = await this.select<{ id: number; images: string }>(
        `SELECT id, images FROM cards WHERE board_id = ? AND images <> '[]' ORDER BY rank`,
        [boardId],
      );
      return rows.flatMap((row) =>
        (JSON.parse(row.images) as string[]).map((source) => ({ cardId: row.id, source })),
      );
    });
  }

  markSynced(generation: number, boardId: number, at: number): Promise<void> {
    return this.change(generation, () => [
      { statement: 'UPDATE boards SET synced_at = ? WHERE id = ?', values: [at, boardId] },
    ]);
  }

  read(key: string): Promise<null | string> {
    return this.enqueue(async () => {
      const [row] = await this.select<{ value: string }>(
        'SELECT value FROM entries WHERE key = ?',
        [key],
      );
      return row?.value ?? null;
    });
  }

  removeBoard(generation: number, id: number): Promise<void> {
    return this.change(generation, () => boardRemoval(id));
  }

  removeFiles(generation: number, paths: string[]): Promise<void> {
    return this.change(generation, () =>
      paths.map((path) => ({ statement: 'DELETE FROM files WHERE path = ?', values: [path] })),
    );
  }

  replaceBoard(
    generation: number,
    { board, cards }: Snapshot,
    etag: null | string,
    at: number,
  ): Promise<void> {
    return this.change(generation, async () => {
      // Tableau quitté entre-temps : ne pas laisser de cartes orphelines.
      if ((await this.select('SELECT id FROM boards WHERE id = ?', [board.id])).length === 0) {
        return [];
      }
      return [
        { statement: 'DELETE FROM cards WHERE board_id = ?', values: [board.id] },
        {
          statement: 'UPDATE boards SET board = ?, etag = ?, synced_at = ? WHERE id = ?',
          values: [JSON.stringify(board), etag, at, board.id],
        },
        ...cards.map((card, rank) => ({
          statement: `INSERT OR REPLACE INTO cards
          (id, board_id, list_id, rank, search, face, images, detail)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
          values: [
            card.id,
            board.id,
            card.listId,
            rank,
            searchText(card, board),
            JSON.stringify(cardFace(card)),
            JSON.stringify(cardImages(card)),
            JSON.stringify(card),
          ],
        })),
      ];
    });
  }

  saveBoards(generation: number, boards: BoardSummary[]): Promise<void> {
    return this.change(generation, async () => {
      const kept = new Set(boards.map((board) => board.id));
      const known = await this.select<{ id: number }>('SELECT id FROM boards');
      return [
        ...known.filter(({ id }) => !kept.has(id)).flatMap(({ id }) => boardRemoval(id)),
        ...boards.map((board, rank) => ({
          statement: `INSERT INTO boards (id, rank, summary) VALUES (?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET rank = excluded.rank, summary = excluded.summary`,
          values: [board.id, rank, JSON.stringify(board)],
        })),
      ];
    });
  }

  saveFile(generation: number, file: StoredFile): Promise<void> {
    return this.change(generation, () => [
      {
        statement: `INSERT OR REPLACE INTO files
          (path, board_id, card_id, kind, mime, name, size, source, used_at)
          VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        values: [
          file.path,
          file.boardId,
          file.cardId,
          file.kind,
          file.mime,
          file.name,
          file.size,
          file.source,
          file.usedAt,
        ],
      },
    ]);
  }

  touchFiles(generation: number, paths: string[], at: number): Promise<void> {
    return this.change(generation, () =>
      paths.map((path) => ({
        statement: 'UPDATE files SET used_at = ? WHERE path = ?',
        values: [at, path],
      })),
    );
  }

  write(key: string, value: string): Promise<void> {
    return this.enqueue(async () => {
      const db = await this.connect();
      await db.run('INSERT OR REPLACE INTO entries (key, value) VALUES (?, ?)', [key, value]);
    });
  }

  /** Écriture en une seule transaction, abandonnée si la base a été effacée entre-temps. */
  private change(
    generation: number,
    statements: () => Promise<Statement[]> | Statement[],
  ): Promise<void> {
    return this.enqueue(async () => {
      this.assertCurrent(generation);
      const db = await this.connect();
      const set = await statements();
      this.assertCurrent(generation);
      if (set.length > 0) {
        await db.executeSet(set, true);
      }
    });
  }

  /** Oublie une connexion restée ouverte côté natif (rechargement de la webview, échec). */
  private async closeConnection(): Promise<void> {
    await this.sqlite.closeConnection(DATABASE, false).catch(() => undefined);
  }

  private async connect(): Promise<SQLiteDBConnection> {
    if (this.db) {
      return this.db;
    }
    await this.prepareSecret();
    await this.closeConnection();
    const existed = (await this.sqlite.isDatabase(DATABASE)).result;
    const db = await this.sqlite.createConnection(DATABASE, true, 'secret', 1, false);
    try {
      await db.open();
      await this.migrate(db);
    } catch (error) {
      await this.closeConnection();
      throw existed ? new LocalStoreUnreadableError() : error;
    }
    this.db = db;
    return db;
  }

  private async deleteDatabase(): Promise<void> {
    await this.closeConnection();
    this.db = null;
    await this.removeDatabase(DATABASE);
  }

  private enqueue<T>(task: () => Promise<T>): Promise<T> {
    const result = this.queue.then(task).catch((error: unknown) => {
      if (error instanceof LocalStoreUnreadableError || error instanceof StaleWriteError) {
        throw error;
      }
      if (error instanceof Error && DAMAGED.test(error.message)) {
        throw new LocalStoreUnreadableError();
      }
      throw new Error('La base locale est indisponible.');
    });
    this.queue = result.catch(() => undefined);
    return result;
  }

  private async headerIsPlain(db: SQLiteDBConnection): Promise<boolean | null> {
    try {
      // En mode WAL, les pages récentes ne sont pas encore dans le fichier principal.
      await db.query('PRAGMA wal_checkpoint(FULL)').catch(() => undefined);
      const { url } = await db.getUrl();
      const head = url ? await this.readHead(url) : null;
      if (!head || head.length < PLAIN_HEADER.length) {
        return null;
      }
      return [...PLAIN_HEADER].every((char, i) => head[i] === char.charCodeAt(0));
    } catch {
      return null;
    }
  }

  /** Amène le schéma à la dernière version, chaque étape en une transaction. */
  private async migrate(db: SQLiteDBConnection): Promise<void> {
    await db.execute(
      'CREATE TABLE IF NOT EXISTS entries (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);',
    );
    const { values } = await db.query('SELECT value FROM entries WHERE key = ?', [SCHEMA_KEY]);
    const version = Number((values?.[0] as undefined | { value: string })?.value ?? 0);
    if (!(version <= MIGRATIONS.length)) {
      throw new LocalStoreUnreadableError();
    }
    for (let next = version; next < MIGRATIONS.length; next++) {
      const recorded = `INSERT OR REPLACE INTO entries (key, value) VALUES ('${SCHEMA_KEY}', '${next + 1}')`;
      await db.execute(`${[...MIGRATIONS[next], recorded].join(';\n')};`, true);
    }
  }

  /** Donne au plugin la clé de la base, créée au premier usage. */
  private async prepareSecret(): Promise<void> {
    // Lecture en erreur : rejet, rien n'est purgé ni recréé.
    let key = await this.secure.get(DB_KEY);
    let stored = (await this.sqlite.isSecretStored()).result === true;
    if (key === null && stored) {
      // Secret sans clé (réinstallation, effacement interrompu) : la base va avec l'ancien secret.
      if ((await this.sqlite.isDatabase(DATABASE)).result) {
        await this.deleteDatabase();
      }
      await this.sqlite.clearEncryptionSecret();
      stored = false;
    }
    if (key === null) {
      key = Array.from(crypto.getRandomValues(new Uint8Array(32)), (byte) =>
        byte.toString(16).padStart(2, '0'),
      ).join('');
      await this.secure.set(DB_KEY, key);
    }
    if (!stored) {
      await this.sqlite.setEncryptionSecret(key);
    }
  }

  private async select<T>(statement: string, values: (number | string)[] = []): Promise<T[]> {
    const db = await this.connect();
    return ((await db.query(statement, values)).values ?? []) as T[];
  }
}

function boardRemoval(id: number): Statement[] {
  return [
    { statement: 'DELETE FROM files WHERE board_id = ?', values: [id] },
    { statement: 'DELETE FROM cards WHERE board_id = ?', values: [id] },
    { statement: 'DELETE FROM boards WHERE id = ?', values: [id] },
  ];
}

function likePattern(search: string): string {
  return `%${searchKeyword(search).replace(/[\\%_]/g, '\\$&')}%`;
}
