import { Board, BoardSummary, Card, CardDetail } from '@taskora/core/models';

/** Résultat des contrôles de chiffrement ; `null` : non prouvé. */
export interface EncryptionProof {
  /** Le fichier de base commence par l'en-tête SQLite en clair. */
  headerIsPlain: boolean | null;
  /** La base refuse de s'ouvrir sans la clé. */
  opensOnlyWithKey: boolean | null;
}

/** Copie d'un tableau, telle que la rend `GET /api/boards/{id}/snapshot`. */
export interface Snapshot {
  board: Board;
  cards: CardDetail[];
}

export interface BoardCopy {
  board: Board;
  etag: null | string;
  /** Dernière fois où le serveur a confirmé cette copie (ms). */
  syncedAt: number;
}

export interface BoardRow {
  board: BoardSummary;
  /** `null` : tableau connu, pas encore copié. */
  syncedAt: null | number;
}

/** Ce qu'une liste montre d'une carte ; le reste n'est lu qu'à l'ouverture de la carte. */
export type CardFace = Omit<Card, 'description'> & { hasDescription: boolean };

export interface CardPageRequest {
  limit: number;
  offset: number;
  search: string;
}

/** Image à garder pour l'affichage hors ligne d'une carte. */
export interface CardImage {
  cardId: number;
  /** `/uploads/…` */
  source: string;
}

/** Fiche d'un fichier gardé sur le téléphone. */
export interface StoredFile {
  boardId: number;
  cardId: number;
  /** `kept` : gardé volontairement, jamais effacé en silence. */
  kind: 'kept' | 'thumb';
  mime: string;
  name: string;
  /** Chemin dans FileStore. */
  path: string;
  size: number;
  /** Adresse sur le serveur (`/uploads/…`). */
  source: string;
  /** Dernier usage (ms) : les miniatures les plus anciennes partent d'abord. */
  usedAt: number;
}

/** La base existe mais ne s'ouvre pas : clé perdue ou fichier abîmé. */
export class LocalStoreUnreadableError extends Error {}

/** Écriture commencée avant un effacement : abandonnée, ses données sont celles d'avant. */
export class StaleWriteError extends Error {}

/**
 * Base locale chiffrée de l'application : les écrans ne lisent qu'elle.
 *
 * Chaque écriture porte la `generation` lue au début du travail. `destroy()` en change aussitôt : une
 * réponse du serveur arrivée après une déconnexion ou un changement de compte n'écrit donc jamais rien.
 */
export abstract class LocalStore {
  get generation(): number {
    return this.generationCount;
  }

  private generationCount = 0;

  /** `null` : tableau inconnu ou pas encore copié. */
  abstract boardCopy(id: number): Promise<BoardCopy | null>;
  /** Tableaux du compte, dans l'ordre du serveur. */
  abstract boards(): Promise<BoardRow[]>;
  abstract card(id: number): Promise<null | { boardId: number; card: CardDetail }>;
  /** Nombre de cartes trouvées par liste ; les listes sans résultat sont absentes. */
  abstract cardCounts(boardId: number, search: string): Promise<Record<number, number>>;
  abstract cards(boardId: number, listId: number, page: CardPageRequest): Promise<CardFace[]>;
  /** Efface la base et sa clé, même si elle est illisible. */
  abstract destroy(): Promise<void>;
  /** `null` : cette plateforme n'a pas de chiffrement à contrôler. */
  abstract encryptionProof(): Promise<EncryptionProof | null>;
  abstract files(): Promise<StoredFile[]>;
  /** Couvertures et miniatures des cartes du tableau. */
  abstract images(boardId: number): Promise<CardImage[]>;
  abstract markSynced(generation: number, boardId: number, at: number): Promise<void>;
  abstract read(key: string): Promise<null | string>;
  /** Efface le tableau, ses cartes et les fiches de ses fichiers. */
  abstract removeBoard(generation: number, id: number): Promise<void>;
  abstract removeFiles(generation: number, paths: string[]): Promise<void>;
  /** Remplace la copie du tableau, en entier ou pas du tout. */
  abstract replaceBoard(
    generation: number,
    snapshot: Snapshot,
    etag: null | string,
    at: number,
  ): Promise<void>;
  /** Remplace la liste des tableaux ; ceux qui n'y sont plus sont effacés comme par `removeBoard`. */
  abstract saveBoards(generation: number, boards: BoardSummary[]): Promise<void>;
  abstract saveFile(generation: number, file: StoredFile): Promise<void>;
  abstract touchFiles(generation: number, paths: string[], at: number): Promise<void>;
  abstract write(key: string, value: string): Promise<void>;

  protected assertCurrent(generation: number): void {
    if (generation !== this.generationCount) {
      throw new StaleWriteError();
    }
  }

  /** À appeler de façon synchrone au début de `destroy()`. */
  protected nextGeneration(): void {
    this.generationCount++;
  }
}
