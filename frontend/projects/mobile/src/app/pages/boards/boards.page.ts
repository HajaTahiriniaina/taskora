import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import {
  IonContent,
  IonHeader,
  IonRefresher,
  IonRefresherContent,
  NavController,
} from '@ionic/angular';
import { AvatarComponent } from '@taskora/core/avatar.component';
import { IconComponent } from '@taskora/core/icon.component';

import { AutoSyncService } from '../../core/auto-sync.service';
import { DeviceEvents } from '../../core/device-events';
import { BoardRow, LocalStore } from '../../core/local-store';
import { SessionService } from '../../core/session.service';
import { SyncService } from '../../core/sync.service';
import { HeaderComponent } from '../../ui/header.component';
import { StatusComponent } from '../../ui/status.component';
import { UnreadableComponent } from '../../ui/unreadable.component';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AvatarComponent,
    HeaderComponent,
    IconComponent,
    IonContent,
    IonHeader,
    IonRefresher,
    IonRefresherContent,
    StatusComponent,
    UnreadableComponent,
  ],
  selector: 'tk-boards',
  styleUrl: './boards.page.scss',
  templateUrl: './boards.page.html',
})
export class BoardsPage {
  /** `null` : pas encore lus. Favoris d'abord, puis l'ordre du serveur. */
  protected readonly rows = signal<BoardRow[] | null>(null);
  protected readonly sync = inject(SyncService);
  private readonly device = inject(DeviceEvents);
  private readonly session = inject(SessionService);
  /** Liste vide : ce qu'il faut en comprendre. */
  protected readonly emptiness = computed(() => {
    if (this.rows() === null || this.sync.running()) {
      return 'loading';
    }
    if (this.session.expired()) {
      return 'refused';
    }
    const problem = this.device.online() ? this.sync.problem() : 'offline';
    return problem === 'offline' ? 'offline' : problem ? 'problem' : 'none';
  });
  protected readonly error = signal<null | string>(null);
  protected readonly syncedAt = computed(() => {
    const times = (this.rows() ?? []).map((row) => row.syncedAt ?? 0);
    return Math.max(0, ...times) || null;
  });
  private readonly auto = inject(AutoSyncService);
  private readonly navigation = inject(NavController);
  private readonly store = inject(LocalStore);

  constructor() {
    effect(() => {
      this.sync.revision();
      this.session.account();
      untracked(() => void this.load());
    });
  }

  ionViewWillEnter(): void {
    this.auto.openBoard.set(null);
  }

  protected async load(): Promise<void> {
    try {
      const rows = await this.store.boards();
      this.rows.set([
        ...rows.filter((row) => row.board.favorite),
        ...rows.filter((row) => !row.board.favorite),
      ]);
      this.error.set(null);
    } catch (error) {
      this.error.set(this.sync.report(error));
    }
  }

  protected open(id: number): void {
    void this.navigation.navigateForward(`/tableaux/${id}`);
  }

  protected openSettings(): void {
    void this.navigation.navigateForward('/reglages');
  }

  protected async pull(event: Event): Promise<void> {
    await this.refresh();
    await (event.target as HTMLIonRefresherElement).complete();
  }

  protected refresh(): Promise<void> {
    return this.sync.syncAll();
  }
}
