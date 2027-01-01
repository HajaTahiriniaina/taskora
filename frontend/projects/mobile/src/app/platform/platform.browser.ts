// MODE ESSAI NAVIGATEUR (`npm run mobile:serve`) : remplace platform.ts dans la seule configuration
// `browser` d'angular.json. Ne jamais importer ce fichier ailleurs : il ne doit entrer dans aucun APK.
import { Injectable, Provider, signal } from '@angular/core';
import { BoardSummary, CardDetail } from '@taskora/core/models';

import { cardFace, cardImages, searchKeyword, searchText } from '../core/card-copy';
import { DeviceEvents } from '../core/device-events';
import { ExternalLinks } from '../core/external-links';
import { FileStore } from '../core/file-store';
import {
  BoardCopy,
  BoardRow,
  CardFace,
  CardImage,
  CardPageRequest,
  EncryptionProof,
  LocalStore,
  Snapshot,
  StoredFile,
} from '../core/local-store';
import { SecureStore } from '../core/secure-store';
import { PLATFORM_TRIAL } from './platform-trial';

/**
 * Cherchée dans les APK (verifier-apk-release.sh) et avant leur construction (verifier-webdir.mjs).
 * Les deux remplaçants s'en servent : aucun ne peut être embarqué sans elle.
 */
export const BROWSER_TRIAL_MARK = 'taskora-remplacant-navigateur';

/** En mémoire seulement : rien sur le disque, tout disparaît au rechargement de la page. */
class Memory {
  private readonly values = new Map<string, string>();

  clear(): void {
    this.values.clear();
  }

  get(key: string): null | string {
    return this.values.get(`${BROWSER_TRIAL_MARK}:${key}`) ?? null;
  }

  remove(key: string): void {
    this.values.delete(`${BROWSER_TRIAL_MARK}:${key}`);
  }

  set(key: string, value: string): void {
    this.values.set(`${BROWSER_TRIAL_MARK}:${key}`, value);
  }
}

@Injectable()
class MemorySecureStore extends SecureStore {
  private readonly memory = new Memory();

  async get(key: string): Promise<null | string> {
    return this.memory.get(key);
  }

  async remove(key: string): Promise<void> {
    this.memory.remove(key);
  }

  async set(key: string, value: string): Promise<void> {
    this.memory.set(key, value);
  }
}

interface MemoryCard {
  boardId: number;
  card: CardDetail;
  search: string;
}

/** Copie indépendante, comme en rend une base. */
const copy = <T>(value: T): T => structuredClone(value);

@Injectable()
export class MemoryLocalStore extends LocalStore {
  private cardList: MemoryCard[] = [];
  private readonly copies = new Map<number, BoardCopy>();
  private readonly fileMap = new Map<string, StoredFile>();
  private readonly memory = new Memory();
  private summaries: BoardSummary[] = [];

  async boardCopy(id: number): Promise<BoardCopy | null> {
    return copy(this.copies.get(id) ?? null);
  }

  async boards(): Promise<BoardRow[]> {
    return this.summaries.map((board) => ({
      board: copy(board),
      syncedAt: this.copies.get(board.id)?.syncedAt ?? null,
    }));
  }

  async card(id: number): Promise<null | { boardId: number; card: CardDetail }> {
    const found = this.cardList.find(({ card }) => card.id === id);
    return found ? copy({ boardId: found.boardId, card: found.card }) : null;
  }

  async cardCounts(boardId: number, search: string): Promise<Record<number, number>> {
    const counts: Record<number, number> = {};
    for (const { card } of this.matching(boardId, search)) {
      counts[card.listId] = (counts[card.listId] ?? 0) + 1;
    }
    return counts;
  }

  async cards(boardId: number, listId: number, page: CardPageRequest): Promise<CardFace[]> {
    return this.matching(boardId, page.search)
      .filter(({ card }) => card.listId === listId)
      .slice(page.offset, page.offset + page.limit)
      .map(({ card }) => copy(cardFace(card)));
  }

  async destroy(): Promise<void> {
    this.nextGeneration();
    this.memory.clear();
    this.copies.clear();
    this.fileMap.clear();
    this.cardList = [];
    this.summaries = [];
  }

  /** Ni base ni chiffrement ici : rien à prouver. */
  async encryptionProof(): Promise<EncryptionProof | null> {
    return null;
  }

  async files(): Promise<StoredFile[]> {
    return [...this.fileMap.values()].map(copy).sort((a, b) => (a.path < b.path ? -1 : 1));
  }

  async images(boardId: number): Promise<CardImage[]> {
    return this.matching(boardId, '').flatMap(({ card }) =>
      cardImages(card).map((source) => ({ cardId: card.id, source })),
    );
  }

  async markSynced(generation: number, boardId: number, at: number): Promise<void> {
    this.assertCurrent(generation);
    const known = this.copies.get(boardId);
    if (known) this.copies.set(boardId, { ...known, syncedAt: at });
  }

  async read(key: string): Promise<null | string> {
    return this.memory.get(key);
  }

  async removeBoard(generation: number, id: number): Promise<void> {
    this.assertCurrent(generation);
    this.forget(id);
  }

  async removeFiles(generation: number, paths: string[]): Promise<void> {
    this.assertCurrent(generation);
    paths.forEach((path) => this.fileMap.delete(path));
  }

  async replaceBoard(
    generation: number,
    snapshot: Snapshot,
    etag: null | string,
    at: number,
  ): Promise<void> {
    this.assertCurrent(generation);
    const { board, cards } = copy(snapshot);
    if (!this.summaries.some(({ id }) => id === board.id)) return;
    const replaced = new Set(cards.map((card) => card.id));
    this.cardList = [
      ...this.cardList.filter(
        ({ boardId, card }) => boardId !== board.id && !replaced.has(card.id),
      ),
      ...cards.map((card) => ({ boardId: board.id, card, search: searchText(card, board) })),
    ];
    this.copies.set(board.id, { board, etag, syncedAt: at });
  }

  async saveBoards(generation: number, boards: BoardSummary[]): Promise<void> {
    this.assertCurrent(generation);
    const kept = new Set(boards.map((board) => board.id));
    this.summaries.filter(({ id }) => !kept.has(id)).forEach(({ id }) => this.forget(id));
    this.summaries = copy(boards);
  }

  async saveFile(generation: number, file: StoredFile): Promise<void> {
    this.assertCurrent(generation);
    this.fileMap.set(file.path, copy(file));
  }

  async touchFiles(generation: number, paths: string[], at: number): Promise<void> {
    this.assertCurrent(generation);
    for (const path of paths) {
      const file = this.fileMap.get(path);
      if (file) this.fileMap.set(path, { ...file, usedAt: at });
    }
  }

  async write(key: string, value: string): Promise<void> {
    this.memory.set(key, value);
  }

  private forget(boardId: number): void {
    this.summaries = this.summaries.filter(({ id }) => id !== boardId);
    this.copies.delete(boardId);
    this.cardList = this.cardList.filter((entry) => entry.boardId !== boardId);
    for (const file of [...this.fileMap.values()]) {
      if (file.boardId === boardId) this.fileMap.delete(file.path);
    }
  }

  private matching(boardId: number, search: string): MemoryCard[] {
    const keyword = searchKeyword(search);
    return this.cardList.filter(
      (entry) => entry.boardId === boardId && entry.search.includes(keyword),
    );
  }
}

/** Aucun fichier n'est gardé ici : les images viennent du serveur, à travers le proxy. */
@Injectable()
class NoFileStore extends FileStore {
  readonly available = false;

  append(): Promise<void> {
    return this.unavailable();
  }

  async clear(): Promise<void> {}

  async list(): Promise<never[]> {
    return [];
  }

  open(): Promise<void> {
    return this.unavailable();
  }

  async remove(): Promise<void> {}

  rename(): Promise<void> {
    return this.unavailable();
  }

  url(): Promise<string> {
    return this.unavailable();
  }

  private async unavailable(): Promise<never> {
    throw new Error(`${BROWSER_TRIAL_MARK} : pas de fichiers`);
  }
}

@Injectable()
class BrowserDeviceEvents extends DeviceEvents {
  readonly foreground = signal(document.visibilityState === 'visible');
  readonly online = signal(navigator.onLine);

  constructor() {
    super();
    document.addEventListener('visibilitychange', () =>
      this.foreground.set(document.visibilityState === 'visible'),
    );
    for (const type of ['online', 'offline']) {
      window.addEventListener(type, () => this.online.set(navigator.onLine));
    }
  }

  async minimize(): Promise<void> {
    // Un navigateur n'a pas de bouton retour à détourner.
  }
}

@Injectable()
class BrowserExternalLinks extends ExternalLinks {
  protected async launch(url: string): Promise<void> {
    window.open(url, '_blank', 'noopener,noreferrer');
  }
}

export const platformProviders: Provider[] = [
  { provide: FileStore, useClass: NoFileStore },
  { provide: DeviceEvents, useClass: BrowserDeviceEvents },
  { provide: ExternalLinks, useClass: BrowserExternalLinks },
  { provide: SecureStore, useClass: MemorySecureStore },
  { provide: LocalStore, useClass: MemoryLocalStore },
  {
    provide: PLATFORM_TRIAL,
    useValue: {
      notice: 'Mode essai navigateur : données non chiffrées, non conservées',
      token: 'Jeton en mémoire seulement, sans stockage sécurisé',
    },
  },
];
