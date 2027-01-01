// Doublure de SQLiteConnection (@capacitor-community/sqlite 9.0.0), calquée sur definitions.js et sur
// le code Java : deux registres de connexions (JavaScript et natif), secret conservé par le plugin,
// erreurs aux mêmes endroits. Les requêtes sont exécutées par le SQLite de Node (node:sqlite) : la
// doublure ne suppose aucun schéma.

interface Row {
  [column: string]: unknown;
}

interface Engine {
  close(): void;
  exec(sql: string): void;
  prepare(sql: string): {
    all(...values: unknown[]): Row[];
    run(...values: unknown[]): { changes: bigint | number; lastInsertRowid: bigint | number };
  };
}

const { DatabaseSync } = (
  globalThis as unknown as {
    process: {
      getBuiltinModule(id: string): { DatabaseSync: new (path: string) => Engine };
    };
  }
).process.getBuiltinModule('node:sqlite');

interface DatabaseFile {
  encrypted: boolean;
  engine: Engine;
  secret: string;
}

const PLAIN_HEADER = 'SQLite format 3\u0000';

/** Ce qui survit à un redémarrage de l'application : fichiers et préférences du plugin. */
export class FakeDevice {
  /** Rang de l'instruction qui échoue dans un lot (disque plein, application tuée) ; 0 : aucune. */
  failAtStatement = 0;
  readonly files = new Map<string, DatabaseFile>();
  secret = '';

  /** Premiers octets du fichier, tels que les lirait FILE_HEAD_READER. */
  readHead = async (path: string): Promise<null | Uint8Array> => {
    const match = /([^/]+)SQLite\.db$/.exec(path);
    const file = match && this.files.get(match[1]);
    if (!file) {
      return null;
    }
    return file.encrypted
      ? Uint8Array.from({ length: 16 }, (_, i) => (i * 37 + 11) % 256)
      : new TextEncoder().encode(PLAIN_HEADER);
  };

  /** Suppression du fichier sans l'ouvrir, comme le ferait DATABASE_REMOVER. */
  remove = async (name: string): Promise<void> => {
    this.files.get(name)?.engine.close();
    this.files.delete(name);
  };

  /** Base déjà présente, chiffrée avec le secret courant. */
  seed(name: string, statements: string[]): void {
    const engine = new DatabaseSync(':memory:');
    statements.forEach((statement) => engine.exec(statement));
    this.files.set(name, { encrypted: true, engine, secret: this.secret });
  }
}

/** Une instance par démarrage de l'application. */
export class FakeSqliteConnection {
  /** Appels reçus, dans l'ordre. */
  readonly calls: { args: unknown[]; name: string }[] = [];
  readonly native = new Map<string, FakeDbConnection>();
  private readonly js = new Map<string, FakeDbConnection>();

  constructor(readonly device: FakeDevice) {}

  async clearEncryptionSecret() {
    this.record('clearEncryptionSecret');
    this.closeAllNative();
    this.device.secret = '';
  }

  async closeConnection(database: string, readonly: boolean) {
    this.record('closeConnection', database, readonly);
    const connection = this.native.get(database);
    if (!connection) {
      throw new Error(`CloseConnection: No available connection for database ${database}`);
    }
    connection.isOpen = false;
    this.native.delete(database);
    this.js.delete(database);
  }

  count(name: string): number {
    return this.calls.filter((c) => c.name === name).length;
  }

  async createConnection(
    database: string,
    encrypted: boolean,
    mode: string,
    version: number,
    readonly: boolean,
  ) {
    this.record('createConnection', database, encrypted, mode, version, readonly);
    await Promise.resolve();
    if (this.native.has(database)) {
      throw new Error(`CreateConnection: Connection ${database} already exists`);
    }
    const connection = new FakeDbConnection(this, database, encrypted, mode);
    this.native.set(database, connection);
    this.js.set(database, connection);
    return connection;
  }

  async isConnection(database: string) {
    return { result: this.js.has(database) };
  }

  async isDatabase(database: string) {
    return { result: this.device.files.has(database) };
  }

  async isDatabaseEncrypted(database: string) {
    this.record('isDatabaseEncrypted', database);
    const file = this.device.files.get(database);
    if (!file) {
      throw new Error('isDatabaseEncrypted: Database does not exist');
    }
    if (file.encrypted && this.device.secret !== file.secret) {
      throw new Error('isDatabaseEncrypted: Database unknown');
    }
    return { result: file.encrypted };
  }

  async isSecretStored() {
    return { result: this.device.secret.length > 0 };
  }

  record(name: string, ...args: unknown[]) {
    this.calls.push({ args, name });
  }

  async retrieveConnection(database: string) {
    const connection = this.js.get(database);
    if (!connection) {
      throw new Error(`Connection ${database} does not exist`);
    }
    return connection;
  }

  async setEncryptionSecret(passphrase: string) {
    this.record('setEncryptionSecret', passphrase);
    this.closeAllNative();
    if (!passphrase) {
      throw new Error('passphrase must not be empty');
    }
    if (this.device.secret) {
      throw new Error('a passphrase has already been set ');
    }
    this.device.secret = passphrase;
  }

  private closeAllNative() {
    for (const connection of this.native.values()) {
      connection.isOpen = false;
    }
    this.native.clear();
  }
}

export class FakeDbConnection {
  isOpen = false;

  constructor(
    private readonly owner: FakeSqliteConnection,
    private readonly name: string,
    private readonly encrypted: boolean,
    private readonly mode: string,
  ) {}

  async close() {
    this.assertKnown();
    if (!this.isOpen) {
      throw new Error(`Close: database ${this.name} not opened`);
    }
    this.isOpen = false;
  }

  async delete() {
    this.owner.record('delete', this.name);
    this.assertKnown();
    // Comme Database.deleteDB : un fichier fermé est d'abord ouvert, ce qui exige la clé.
    if (this.owner.device.files.has(this.name) && !this.isOpen) {
      await this.open();
    }
    this.isOpen = false;
    this.owner.device.files.get(this.name)?.engine.close();
    this.owner.device.files.delete(this.name);
  }

  async execute(statements: string) {
    this.owner.record('execute', statements);
    this.transaction(
      statements
        .split(';\n')
        .filter((statement) => statement.trim())
        .map((statement) => ({ statement, values: [] })),
    );
    return { changes: { changes: 0 } };
  }

  /** Un lot, une transaction : annulée en entier à la première erreur. */
  async executeSet(set: { statement: string; values: unknown[] }[], transaction = true) {
    this.owner.record('executeSet', set, transaction);
    this.transaction(set);
    return { changes: { changes: set.length } };
  }

  async getUrl() {
    this.assertKnown();
    return { url: `file:///data/user/0/com.taskora.app/databases/${this.name}SQLite.db` };
  }

  async open() {
    this.owner.record('open', this.name);
    this.assertKnown();
    const device = this.owner.device;
    const needsSecret = this.encrypted && this.mode === 'secret';
    if (needsSecret && !device.secret) {
      throw new Error('Open: No Passphrase stored');
    }
    const secret = needsSecret ? device.secret : '';
    const file = device.files.get(this.name);
    if (!file) {
      device.files.set(this.name, {
        encrypted: needsSecret,
        engine: new DatabaseSync(':memory:'),
        secret,
      });
    } else if (file.secret !== secret) {
      throw new Error('Open: Error in creating the database: file is not a database');
    }
    this.isOpen = true;
  }

  async query(statement: string, values: unknown[] = []) {
    this.owner.record('query', statement, values);
    return {
      values: this.engine()
        .prepare(statement)
        .all(...values),
    };
  }

  async run(statement: string, values: unknown[] = []) {
    this.owner.record('run', statement, values);
    const result = this.engine()
      .prepare(statement)
      .run(...values);
    return {
      changes: { changes: Number(result.changes), lastId: Number(result.lastInsertRowid) },
    };
  }

  private assertKnown() {
    if (this.owner.native.get(this.name) !== this) {
      throw new Error(`No available connection for database ${this.name}`);
    }
  }

  private engine(): Engine {
    this.assertKnown();
    const file = this.owner.device.files.get(this.name);
    if (!this.isOpen || !file) {
      throw new Error('Database not opened');
    }
    return file.engine;
  }

  private transaction(set: { statement: string; values: unknown[] }[]) {
    const engine = this.engine();
    engine.exec('BEGIN');
    try {
      set.forEach(({ statement, values }, i) => {
        if (i + 1 === this.owner.device.failAtStatement) {
          throw new Error('database or disk is full');
        }
        engine.prepare(statement).run(...values);
      });
      engine.exec('COMMIT');
    } catch (error) {
      engine.exec('ROLLBACK');
      throw error;
    }
  }
}
