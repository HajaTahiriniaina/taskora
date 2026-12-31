import { HttpErrorResponse } from '@angular/common/http';
import { inject, Injectable, signal } from '@angular/core';
import { ApiService, TrelloCredentials, TrelloFilesState } from '@taskora/core/api.service';
import { firstValueFrom, Subject } from 'rxjs';

import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

export interface TrelloTransferState extends TrelloFilesState {
  boardId: number;
  error: null | string;
  /** Last files copied (most recent first) */
  recent: string[];
  running: boolean;
  waitingSeconds: number;
}

/**
 * Copies the files of an imported Trello board, slice by slice (each API call works ~40 s).
 * The Trello key / token live ONLY in this service's memory: never in localStorage, never sent
 * anywhere but to our API with each slice. Reloading the page or ending the session (logout, 401,
 * expired token) forgets them, and answers that arrive afterwards are ignored.
 * Root service: the copy goes on while the user browses other boards.
 */
@Injectable({ providedIn: 'root' })
export class TrelloTransferService {
  private api = inject(ApiService);
  private auth = inject(AuthService);
  private toast = inject(ToastService);

  /** Key / token given in this tab (memory only). */
  readonly credentials = signal<null | (TrelloCredentials & { account: string })>(null);
  readonly state = signal<null | TrelloTransferState>(null);
  /** Emitted when files were copied on a board (the board view refreshes its cards). */
  readonly progressed = new Subject<number>();
  private stopRequested = false;

  constructor() {
    this.auth.sessionEnded.subscribe(() => {
      this.credentials.set(null);
      this.state.set(null);
    });
  }

  setCredentials(c: null | (TrelloCredentials & { account: string })) {
    this.credentials.set(c);
  }

  async start(boardId: number) {
    const creds = this.credentials();
    const s = this.state();
    if (!creds || (s?.running && s.boardId === boardId)) return;
    if (s?.running) {
      this.toast.show(
        'Une copie de pièces jointes Trello est déjà en cours sur un autre tableau.',
        'info',
      );
      return;
    }
    const session = this.auth.sessionId;
    const ended = () => session !== this.auth.sessionId;
    this.stopRequested = false;
    const status = await this.inSession(this.status(boardId));
    if (!status) return;
    this.state.set({
      ...status,
      boardId,
      running: true,
      recent: [],
      waitingSeconds: 0,
      error: null,
    });

    while (!this.stopRequested) {
      const current = this.state()!;
      if (current.pending === 0) break;
      try {
        const r = await firstValueFrom(this.api.transferTrelloFiles(boardId, creds));
        if (ended()) return;
        const recent = [...r.transferred.map((t) => t.name).reverse(), ...current.recent].slice(
          0,
          5,
        );
        this.state.set({
          ...current,
          ...r,
          boardId,
          running: true,
          recent,
          waitingSeconds: 0,
          error: null,
        });
        if (r.transferred.length) this.progressed.next(boardId);
        if (r.retryAfter) await this.wait(r.retryAfter, ended); // Trello rate limit
        if (ended()) return;
      } catch (e) {
        if (ended()) return;
        const err = e as HttpErrorResponse | undefined;
        const error =
          err?.error?.error ?? 'La copie a été interrompue (réseau ?). Vous pouvez la reprendre.';
        if (err?.status === 422) this.credentials.set(null); // key / token refused: ask again
        this.state.set({ ...current, running: false, error });
        return;
      }
    }
    const end = this.state()!;
    this.state.set({ ...end, running: false });
    if (!this.stopRequested) {
      this.toast.show(
        end.failed
          ? `Pièces jointes Trello copiées : ${end.done} sur ${end.total}. ${end.failed} n’ont pas pu l’être.`
          : `Toutes les pièces jointes Trello (${end.done}) sont copiées dans Taskora.`,
        end.failed ? 'info' : 'success',
        7000,
      );
      this.progressed.next(boardId);
    }
  }

  stop() {
    this.stopRequested = true;
  }

  async refresh(boardId: number) {
    const s = this.state();
    if (s?.running) return;
    const status = await this.inSession(this.status(boardId));
    if (!status) return;
    this.state.set({
      ...status,
      boardId,
      running: false,
      recent: s?.boardId === boardId ? s.recent : [],
      waitingSeconds: 0,
      error: s?.boardId === boardId ? s.error : null,
    });
  }

  async retryFailed(boardId: number) {
    const session = this.auth.sessionId;
    if (!(await this.inSession(firstValueFrom(this.api.retryTrelloFiles(boardId))))) return;
    await this.refresh(boardId);
    if (session !== this.auth.sessionId) return;
    if (this.credentials()) this.start(boardId);
  }

  async abandon(boardId: number) {
    this.stop();
    const s = await this.inSession(firstValueFrom(this.api.abandonTrelloFiles(boardId)));
    if (!s) return;
    this.state.set({ ...s, boardId, running: false, recent: [], waitingSeconds: 0, error: null });
    this.progressed.next(boardId);
  }

  /** The answer, or null when the session ended meanwhile (its error is then ignored too). */
  private async inSession<T>(answer: Promise<T>): Promise<null | T> {
    const session = this.auth.sessionId;
    try {
      const value = await answer;
      return session === this.auth.sessionId ? value : null;
    } catch (e) {
      if (session !== this.auth.sessionId) return null;
      throw e;
    }
  }

  private status(boardId: number) {
    return firstValueFrom(this.api.trelloFiles(boardId));
  }

  private async wait(seconds: number, ended: () => boolean) {
    for (let s = seconds; s > 0 && !this.stopRequested; s--) {
      this.state.update((x) => x && { ...x, waitingSeconds: s });
      await new Promise((r) => setTimeout(r, 1000));
      if (ended()) return;
    }
    this.state.update((x) => x && { ...x, waitingSeconds: 0 });
  }
}
