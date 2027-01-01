import { effect, inject, Injectable, Injector, signal, untracked } from '@angular/core';

import { DeviceEvents } from './device-events';
import { FilesService } from './files.service';
import { SessionService } from './session.service';
import { SyncService } from './sync.service';

const OPEN_BOARD_PERIOD_MS = 120_000;

/** Quand synchroniser : à l'ouverture, au retour au premier plan ou du réseau, puis toutes les 2 minutes. */
@Injectable({ providedIn: 'root' })
export class AutoSyncService {
  /** Tableau affiché, ou `null`. */
  readonly openBoard = signal<null | number>(null);
  private readonly device = inject(DeviceEvents);
  private readonly files = inject(FilesService);
  private readonly injector = inject(Injector);
  private readonly session = inject(SessionService);
  private readonly sync = inject(SyncService);

  /** Une fois par démarrage de l'application. */
  start(): void {
    if (this.session.account()) {
      void this.files.sweep().catch((error: unknown) => this.sync.report(error));
    }
    effect(
      () => {
        if (this.active()) {
          untracked(() => void this.sync.syncAll());
        }
      },
      { injector: this.injector },
    );
    effect(
      (onCleanup) => {
        const board = this.openBoard();
        if (board === null || !this.active()) {
          return;
        }
        untracked(() => void this.sync.syncBoard(board));
        const timer = setInterval(() => void this.sync.syncBoard(board), OPEN_BOARD_PERIOD_MS);
        onCleanup(() => clearInterval(timer));
      },
      { injector: this.injector },
    );
  }

  private active(): boolean {
    return this.session.user() !== null && this.device.foreground() && this.device.online();
  }
}
