import { inject, Injectable, InjectionToken } from '@angular/core';
import { CapacitorSQLite, SQLiteConnection, SQLiteDBConnection } from '@capacitor-community/sqlite';
import { registerPlugin } from '@capacitor/core';

import { EncryptionProof, LocalStore } from './local-store';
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
  private readonly secure = inject(SecureStore);
  private readonly sqlite = inject(SQLITE_CONNECTION);

  destroy(): Promise<void> {
    return this.enqueue(async () => {
      const key = await this.secure.get(DB_KEY);
      if ((await this.sqlite.isDatabase(DATABASE)).result) {
        // La suppression ouvre la base : le plugin doit détenir le secret.
        if (key !== null && !(await this.sqlite.isSecretStored()).result) {
          await this.sqlite.setEncryptionSecret(key);
        }
        await this.deleteDatabase();
      }
      this.db = null;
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

  read(key: string): Promise<null | string> {
    return this.enqueue(async () => {
      const db = await this.connect();
      const { values } = await db.query('SELECT value FROM entries WHERE key = ?', [key]);
      return (values?.[0] as undefined | { value: string })?.value ?? null;
    });
  }

  write(key: string, value: string): Promise<void> {
    return this.enqueue(async () => {
      const db = await this.connect();
      await db.run('INSERT OR REPLACE INTO entries (key, value) VALUES (?, ?)', [key, value]);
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
    const db = await this.sqlite.createConnection(DATABASE, true, 'secret', 1, false);
    try {
      await db.open();
      await db.execute(
        'CREATE TABLE IF NOT EXISTS entries (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);',
      );
    } catch (error) {
      await this.closeConnection();
      throw error;
    }
    this.db = db;
    return db;
  }

  private async deleteDatabase(): Promise<void> {
    await this.closeConnection();
    this.db = null;
    const db = await this.sqlite.createConnection(DATABASE, true, 'secret', 1, false);
    try {
      await db.delete();
    } finally {
      await this.closeConnection();
    }
  }

  private enqueue<T>(task: () => Promise<T>): Promise<T> {
    const result = this.queue.then(task).catch(() => {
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
}
