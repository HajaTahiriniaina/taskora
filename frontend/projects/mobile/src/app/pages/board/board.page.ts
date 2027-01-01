import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import {
  IonContent,
  IonHeader,
  IonRefresher,
  IonRefresherContent,
  NavController,
} from '@ionic/angular';
import { IconComponent } from '@taskora/core/icon.component';
import { Board } from '@taskora/core/models';

import { AutoSyncService } from '../../core/auto-sync.service';
import { routeId } from '../../core/format';
import { LocalStore } from '../../core/local-store';
import { SyncService } from '../../core/sync.service';
import { HeaderComponent } from '../../ui/header.component';
import { StatusComponent } from '../../ui/status.component';
import { UnreadableComponent } from '../../ui/unreadable.component';
import { CardColumnComponent } from './card-column.component';

/** `pending` : tableau connu, sa copie n'est pas encore arrivée. */
type State = 'loading' | 'missing' | 'pending' | 'ready';

const SEARCH_DELAY_MS = 200;

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    CardColumnComponent,
    HeaderComponent,
    IconComponent,
    IonContent,
    IonHeader,
    IonRefresher,
    IonRefresherContent,
    StatusComponent,
    UnreadableComponent,
  ],
  selector: 'tk-board',
  styleUrl: './board.page.scss',
  templateUrl: './board.page.html',
})
export class BoardPage {
  protected readonly board = signal<Board | null>(null);
  protected readonly background = computed(() => `lists bg-${this.board()?.background ?? ''}`);
  protected readonly counts = signal<Record<number, number>>({});
  protected readonly error = signal<null | string>(null);
  protected readonly fields = computed(
    () => this.board()?.customFields.filter((field) => field.showOnCard) ?? [],
  );
  protected readonly id = routeId(inject(ActivatedRoute).snapshot.paramMap.get('board'));
  protected readonly labels = computed(
    () => new Map(this.board()?.labels.map((label) => [label.id, label])),
  );
  protected readonly lists = computed(() =>
    [...(this.board()?.lists ?? [])].sort((a, b) => a.position - b.position),
  );
  /** Recherche dont les résultats sont affichés. */
  protected readonly search = signal('');
  protected readonly noResult = computed(
    () => this.search() !== '' && Object.values(this.counts()).every((count) => count === 0),
  );
  /** Rang de la liste à l'écran. */
  private readonly current = signal(0);
  private readonly scrolled = signal<ReadonlySet<number>>(new Set());
  /** Tirer vers le bas ne met à jour que si la liste à l'écran est tout en haut. */
  protected readonly pullable = computed(() => !this.scrolled().has(this.current()));
  protected readonly state = signal<State>('loading');
  protected readonly sync = inject(SyncService);
  protected readonly syncedAt = signal<null | number>(null);
  protected readonly title = signal('Tableau');
  /** Version de la base affichée : les listes se relisent avec le tableau, pas avant. */
  protected readonly version = signal(0);
  private readonly auto = inject(AutoSyncService);
  private loads = 0;
  private readonly navigation = inject(NavController);
  private readonly store = inject(LocalStore);
  private timer: ReturnType<typeof setTimeout> | undefined;
  private typed = '';

  constructor() {
    effect(() => {
      this.sync.revision();
      untracked(() => void this.load());
    });
  }

  ionViewWillEnter(): void {
    this.auto.openBoard.set(this.id);
  }

  protected back(): void {
    void this.navigation.navigateBack('/tableaux');
  }

  protected async load(): Promise<void> {
    const load = ++this.loads;
    const search = this.typed;
    try {
      const copy = this.id === null ? null : await this.store.boardCopy(this.id);
      if (this.id === null || !copy) {
        const row = (await this.store.boards()).find(({ board }) => board.id === this.id);
        if (load === this.loads) {
          this.title.set(row?.board.title ?? 'Tableau');
          this.board.set(null);
          this.state.set(row ? 'pending' : 'missing');
        }
        return;
      }
      const counts = await this.store.cardCounts(this.id, search);
      if (load !== this.loads) {
        return;
      }
      this.board.set(copy.board);
      this.counts.set(counts);
      this.search.set(search);
      this.syncedAt.set(copy.syncedAt);
      this.title.set(copy.board.title);
      this.version.update((version) => version + 1);
      this.state.set('ready');
      this.error.set(null);
    } catch (error) {
      if (load === this.loads) {
        this.error.set(this.sync.report(error));
      }
    }
  }

  protected onScroll(event: Event): void {
    const lists = event.target as HTMLElement;
    const width = lists.scrollWidth / Math.max(1, this.lists().length);
    this.current.set(Math.round(lists.scrollLeft / Math.max(1, width)));
  }

  protected onTop(index: number, atTop: boolean): void {
    if (this.scrolled().has(index) === atTop) {
      const scrolled = new Set(this.scrolled());
      if (atTop) {
        scrolled.delete(index);
      } else {
        scrolled.add(index);
      }
      this.scrolled.set(scrolled);
    }
  }

  protected open(card: number): void {
    void this.navigation.navigateForward(`/tableaux/${this.id}/cartes/${card}`);
  }

  protected async pull(event: Event): Promise<void> {
    await this.refresh();
    await (event.target as HTMLIonRefresherElement).complete();
  }

  protected async refresh(): Promise<void> {
    if (this.id !== null) {
      await this.sync.syncBoard(this.id);
    }
  }

  protected type(event: Event): void {
    this.typed = (event.target as HTMLInputElement).value.trim();
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.load(), SEARCH_DELAY_MS);
  }
}
