import { HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { effect, inject, Injectable, signal, untracked } from '@angular/core';
import { ApiService } from '@taskora/core/api.service';
import { BoardSummary } from '@taskora/core/models';
import { firstValueFrom, Observable, Subject, takeUntil, timeout, TimeoutError } from 'rxjs';

import { FilesService } from './files.service';
import { LocalStore, LocalStoreUnreadableError, Snapshot, StaleWriteError } from './local-store';
import { MobileApi } from './mobile-api.service';
import { SERVER_TIMEOUT_MS } from './server-url';
import { SessionChangedError, SessionService } from './session.service';

export type SyncProblem = 'offline' | 'outdated-server' | 'refused' | 'server' | 'storage';

/** Un grand tableau demande plus de temps qu'une requête ordinaire. */
const SNAPSHOT_TIMEOUT_MS = 60_000;

const CANCELLED = Symbol('annulé');

/** Travail annulé, ou compte quitté : rien à signaler. */
class Cancelled extends Error {}
class IncompleteAnswerError extends Error {}
class OutdatedServerError extends Error {}

/**
 * Met à jour la copie du téléphone. Un seul travail à la fois ; les demandes reçues pendant ce temps s'y
 * ajoutent. Seule une réponse 200 complète remplace une copie, seuls 403 et 404 l'effacent ; le reste ne
 * touche à rien.
 */
@Injectable({ providedIn: 'root' })
export class SyncService {
  private readonly problemState = signal<null | SyncProblem>(null);
  /** Ce qui a empêché la dernière synchronisation d'aboutir. */
  readonly problem = this.problemState.asReadonly();
  private readonly revisionState = signal(0);
  /** Change dès que la base a changé : les écrans la relisent. */
  readonly revision = this.revisionState.asReadonly();
  private readonly runningState = signal(false);
  readonly running = this.runningState.asReadonly();
  private readonly unreadableState = signal(false);
  /** La base ne s'ouvre plus : à effacer, avec l'accord de l'utilisateur. */
  readonly unreadable = this.unreadableState.asReadonly();

  private readonly api = inject(ApiService);
  /** Tableaux à copier, dans l'ordre. */
  private boardsWanted: number[] = [];
  private readonly cancelled = new Subject<void>();
  /** Demande en cours : la même n'est pas refaite à sa suite. */
  private current: 'list' | null | number = null;
  private readonly files = inject(FilesService);
  private focus: null | number = null;
  private job: null | Promise<void> = null;
  private listWanted = false;
  private readonly mobileApi = inject(MobileApi);
  private readonly session = inject(SessionService);
  private readonly store = inject(LocalStore);

  constructor() {
    let account: null | number = null;
    effect(() => {
      const current = this.session.account()?.id ?? null;
      if (account !== null && current !== account) {
        untracked(() => this.cancel());
      }
      account = current;
    });
  }

  /** Arrête le travail en cours ; ce qui est déjà enregistré reste. */
  cancel(): void {
    this.listWanted = false;
    this.boardsWanted = [];
    this.cancelled.next();
  }

  /** À appeler quand une lecture de la base échoue ; rend le message à afficher. */
  report(error: unknown): string {
    if (error instanceof LocalStoreUnreadableError) {
      this.unreadableState.set(true);
    }
    return 'Les données de ce téléphone n’ont pas pu être lues.';
  }

  /** Base illisible, et utilisateur d'accord : repart d'une base vide, session gardée. */
  async resetAndSync(): Promise<void> {
    this.cancel();
    await this.job;
    await this.session.resetData();
    await this.files.load();
    this.unreadableState.set(false);
    this.changed();
    await this.syncAll();
  }

  /** Liste des tableaux, puis copie de chacun. */
  syncAll(): Promise<void> {
    this.listWanted = this.current !== 'list';
    return this.start();
  }

  /** Ce tableau d'abord, avant le reste du travail en cours. */
  syncBoard(id: number): Promise<void> {
    this.focus = id;
    const others = this.boardsWanted.filter((other) => other !== id);
    this.boardsWanted = this.current === id ? others : [id, ...others];
    return this.start();
  }

  private changed(): void {
    this.revisionState.update((revision) => revision + 1);
  }

  /** Copie d'un tableau. */
  private async copyBoard(generation: number, id: number): Promise<void> {
    const etag = (await this.store.boardCopy(id))?.etag ?? null;
    let response: HttpResponse<Snapshot>;
    try {
      response = await this.get(this.mobileApi.snapshot(id, etag), SNAPSHOT_TIMEOUT_MS);
    } catch (error) {
      const status = error instanceof HttpErrorResponse ? error.status : null;
      if (status === 304) {
        await this.store.markSynced(generation, id, Date.now());
        this.changed();
        return;
      }
      if (status === 403 || (status === 404 && (await this.isGone(id)))) {
        await this.store.removeBoard(generation, id);
        await this.files.sweep();
        this.changed();
        return;
      }
      throw error;
    }
    const snapshot = response.body;
    if (!isComplete(snapshot, id)) {
      throw new IncompleteAnswerError();
    }
    await this.store.replaceBoard(generation, snapshot, response.headers.get('ETag'), Date.now());
    this.changed();
  }

  private async copyList(generation: number): Promise<void> {
    const boards: unknown = await this.get(this.api.boards(), SERVER_TIMEOUT_MS);
    if (!isBoardList(boards)) {
      throw new IncompleteAnswerError();
    }
    await this.store.saveBoards(generation, boards);
    await this.files.sweep();
    this.changed();
    const order = [...boards.filter((b) => b.favorite), ...boards.filter((b) => !b.favorite)];
    const ids = order.map((board) => board.id);
    // Un tableau demandé entre-temps reste devant.
    const first = this.boardsWanted.filter((id) => ids.includes(id));
    this.boardsWanted = [...first, ...ids.filter((id) => !first.includes(id))];
  }

  private async fetchImages(boards: number[]): Promise<void> {
    for (const id of boards) {
      await this.files.fetchImages(id, id === this.focus).catch(() => undefined);
    }
    this.changed();
  }

  private async get<T>(request: Observable<T>, delay: number): Promise<T> {
    const answer = await firstValueFrom(request.pipe(timeout(delay), takeUntil(this.cancelled)), {
      defaultValue: CANCELLED,
    });
    if (answer === CANCELLED) {
      throw new Cancelled();
    }
    return answer as T;
  }

  /**
   * Un 404 de `/snapshot` vient aussi d'un serveur qui ne connaît pas encore cette route. Le tableau est
   * donc demandé seul : présent, rien n'est effacé.
   */
  private async isGone(id: number): Promise<boolean> {
    try {
      await this.get(this.api.board(id), SERVER_TIMEOUT_MS);
    } catch (error) {
      if (error instanceof HttpErrorResponse && [403, 404].includes(error.status)) {
        return true;
      }
      throw error;
    }
    throw new OutdatedServerError();
  }

  /** Le tableau ouvert passe devant la liste ; les autres attendent qu'elle soit à jour. */
  private nextBoard(): null | number {
    if (!this.listWanted || this.boardsWanted[0] === this.focus) {
      return this.boardsWanted.shift() ?? null;
    }
    return null;
  }

  private start(): Promise<void> {
    if (!this.session.user()) {
      this.listWanted = false;
      this.boardsWanted = [];
      return Promise.resolve();
    }
    this.job ??= this.work().finally(() => {
      this.job = null;
      // Demande reçue alors que le travail se terminait.
      return this.listWanted || this.boardsWanted.length > 0 ? this.start() : undefined;
    });
    return this.job;
  }

  /** Enregistre le problème ; rend vrai s'il empêchera aussi la suite. */
  private stops(error: unknown): boolean {
    if (
      error instanceof Cancelled ||
      error instanceof SessionChangedError ||
      error instanceof StaleWriteError
    ) {
      return true;
    }
    if (error instanceof LocalStoreUnreadableError) {
      this.unreadableState.set(true);
      return true;
    }
    const problem = problemOf(error);
    this.problemState.set(problem);
    return problem !== 'server' || (error instanceof HttpErrorResponse && error.status === 429);
  }

  private async work(): Promise<void> {
    const generation = this.store.generation;
    const images: number[] = [];
    let failed = false;
    this.runningState.set(true);
    try {
      while (this.listWanted || this.boardsWanted.length > 0) {
        const board = this.nextBoard();
        this.current = board ?? 'list';
        try {
          if (board === null) {
            this.listWanted = false;
            await this.copyList(generation);
          } else {
            await this.copyBoard(generation, board);
            images.push(board);
          }
        } catch (error) {
          failed = true;
          if (this.stops(error)) {
            this.listWanted = false;
            this.boardsWanted = [];
          }
        } finally {
          this.current = null;
        }
      }
      if (!failed) {
        this.problemState.set(null);
      }
    } finally {
      this.runningState.set(false);
    }
    // Après les textes, et sans retenir la prochaine synchronisation.
    void this.fetchImages(images);
  }
}

function isBoardList(value: unknown): value is BoardSummary[] {
  return Array.isArray(value) && value.every((board) => Number.isInteger(board?.id) && board.title);
}

function isComplete(snapshot: null | Snapshot, id: number): snapshot is Snapshot {
  return (
    snapshot?.board?.id === id &&
    Array.isArray(snapshot.board.lists) &&
    Array.isArray(snapshot.cards) &&
    snapshot.cards.every(
      (card) =>
        Number.isInteger(card?.id) &&
        Number.isInteger(card.listId) &&
        Array.isArray(card.comments) &&
        Array.isArray(card.checklist) &&
        Array.isArray(card.attachments),
    )
  );
}

function problemOf(error: unknown): SyncProblem {
  if (error instanceof OutdatedServerError) {
    return 'outdated-server';
  }
  if (error instanceof TimeoutError) {
    return 'offline';
  }
  if (error instanceof IncompleteAnswerError) {
    return 'server';
  }
  if (error instanceof HttpErrorResponse) {
    return error.status === 0 ? 'offline' : error.status === 401 ? 'refused' : 'server';
  }
  return 'storage';
}
