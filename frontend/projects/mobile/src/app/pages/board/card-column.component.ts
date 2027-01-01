import {
  afterNextRender,
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  input,
  output,
  signal,
  untracked,
  viewChildren,
} from '@angular/core';
import { CustomField, Label } from '@taskora/core/models';

import { CardFace, LocalStore } from '../../core/local-store';
import { SyncService } from '../../core/sync.service';
import { CardFaceComponent, describeCard } from '../../ui/card-face.component';

/** Cartes lues dans la base en une fois. */
const PAGE = 50;
/** Hauteur supposée d'une carte avant de l'avoir mesurée, et avant la première mise en page. */
const CARD_HEIGHT = 92;
const VIEWPORT_HEIGHT = 700;
/** Cartes préparées au-dessus et au-dessous de l'écran (px). */
const MARGIN = 400;

/**
 * Cartes d'une liste. Seules celles de l'écran et leurs voisines existent dans la page, et elles sont
 * lues dans la base par tranches : 2 000 cartes coûtent le même prix que 50.
 */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(scroll)': 'onScroll()', tabindex: '-1' },
  imports: [CardFaceComponent],
  selector: 'tk-card-column',
  styles: `
    :host {
      display: block;
      flex: 1;
      min-height: 0;
      overflow-y: auto;
      overscroll-behavior: contain;
      padding: 2px 8px 8px;
    }
    .item {
      padding-bottom: 8px;
    }
    button {
      display: block;
      width: 100%;
      min-height: 48px;
      padding: 0;
      border: 0;
      border-radius: 12px;
      background: none;
      font: inherit;
    }
    .loading {
      height: 84px;
      border-radius: 12px;
      background: var(--surface-3);
    }
  `,
  template: `
    <div role="list" [attr.aria-label]="'Cartes de la liste ' + name()">
      <div role="presentation" [style.height.px]="before()"></div>
      @for (row of rows(); track row.index) {
        <div
          #item
          class="item"
          role="listitem"
          [attr.aria-posinset]="row.index + 1"
          [attr.aria-setsize]="total()"
          [attr.data-index]="row.index"
        >
          @if (row.card; as card) {
            <button
              type="button"
              [attr.aria-label]="describe(card)"
              [attr.data-card]="card.id"
              [attr.data-testid]="'card-' + card.id"
              (click)="opened.emit(card.id)"
            >
              <tk-card-face
                [card]="card"
                [fields]="fields()"
                [labelMap]="labels()"
                [showNumber]="showNumbers()"
              />
            </button>
          } @else {
            <div class="loading"></div>
          }
        </div>
      }
      <div role="presentation" [style.height.px]="after()"></div>
    </div>
  `,
})
export class CardColumnComponent {
  /** Vrai quand la liste est tout en haut : tirer vers le bas met alors à jour. */
  readonly atTop = output<boolean>();
  readonly boardId = input.required<number>();
  readonly fields = input.required<CustomField[]>();
  readonly labels = input.required<Map<number, Label>>();
  readonly listId = input.required<number>();
  readonly name = input.required<string>();
  readonly opened = output<number>();
  /** Change quand la base a changé. */
  readonly revision = input.required<number>();
  readonly search = input.required<string>();
  readonly showNumbers = input(true);
  /** Nombre de cartes à montrer, recherche comprise. */
  readonly total = input.required<number>();

  private readonly heights = signal<readonly number[]>([]);
  /** Position de chaque carte ; la dernière valeur est la hauteur totale. */
  private readonly offsets = computed(() => {
    const heights = this.heights();
    const offsets = [0];
    for (let i = 0; i < this.total(); i++) {
      offsets.push(offsets[i] + (heights[i] ?? CARD_HEIGHT));
    }
    return offsets;
  });
  private readonly scrollTop = signal(0);
  private readonly viewport = signal(VIEWPORT_HEIGHT);
  private readonly range = computed(
    () => {
      const offsets = this.offsets();
      const total = this.total();
      // Une liste raccourcie laisse un défilement trop grand jusqu'à la prochaine mise en page.
      const top = Math.min(this.scrollTop(), Math.max(0, offsets[total] - this.viewport()));
      const start = Math.max(0, lastAtOrBefore(offsets, top - MARGIN));
      const end = Math.min(total, lastAtOrBefore(offsets, top + this.viewport() + MARGIN) + 1);
      return { end, start };
    },
    { equal: (a, b) => a.start === b.start && a.end === b.end },
  );
  protected readonly after = computed(
    () => this.offsets()[this.total()] - this.offsets()[this.range().end],
  );
  protected readonly before = computed(() => this.offsets()[this.range().start]);
  private readonly pages = signal<ReadonlyMap<number, CardFace[]>>(new Map());
  protected readonly rows = computed(() => {
    const { end, start } = this.range();
    const pages = this.pages();
    return Array.from({ length: end - start }, (_, i) => {
      const index = start + i;
      return { card: pages.get(Math.floor(index / PAGE))?.[index % PAGE], index };
    });
  });
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly items = viewChildren<ElementRef<HTMLElement>>('item');
  /** Lectures déjà demandées pour l'état présent de la base et de la recherche. */
  private requested = new Set<number>();
  private readonly store = inject(LocalStore);
  private readonly sync = inject(SyncService);
  private version = 0;

  constructor() {
    let search: string | undefined;
    effect(() => {
      this.revision();
      this.boardId();
      this.listId();
      this.total();
      const changed = search !== undefined && search !== this.search();
      search = this.search();
      untracked(() => this.reset(changed));
    });
    effect(() => {
      const { end, start } = this.range();
      this.revision();
      this.search();
      this.total();
      for (let page = Math.floor(start / PAGE); page * PAGE < end; page++) {
        untracked(() => void this.load(page));
      }
    });
    afterRenderEffect({
      read: () => {
        this.rows();
        this.measure(this.items().map((item) => item.nativeElement));
      },
    });
    const destroyRef = inject(DestroyRef);
    afterNextRender(() => {
      if (typeof ResizeObserver === 'undefined') {
        return;
      }
      const observer = new ResizeObserver(() => {
        if (this.host.clientHeight > 0) {
          this.viewport.set(this.host.clientHeight);
          this.measure(this.items().map((item) => item.nativeElement));
        }
      });
      observer.observe(this.host);
      destroyRef.onDestroy(() => observer.disconnect());
    });
  }

  protected describe(card: CardFace): string {
    return describeCard(card, this.labels());
  }

  protected onScroll(): void {
    this.scrollTop.set(this.host.scrollTop);
    this.atTop.emit(this.host.scrollTop <= 0);
  }

  private async load(page: number): Promise<void> {
    if (this.requested.has(page)) {
      return;
    }
    this.requested.add(page);
    const version = this.version;
    try {
      const cards = await this.store.cards(this.boardId(), this.listId(), {
        limit: PAGE,
        offset: page * PAGE,
        search: this.search(),
      });
      if (version === this.version) {
        this.pages.update((pages) => new Map(pages).set(page, cards));
      }
    } catch (error) {
      this.requested.delete(page);
      this.sync.report(error);
    }
  }

  private measure(items: HTMLElement[]): void {
    const heights = untracked(this.heights);
    let changed: number[] | undefined;
    for (const item of items) {
      const index = Number(item.dataset['index']);
      const height = item.offsetHeight;
      if (height > 0 && Math.abs((heights[index] ?? 0) - height) > 0.5) {
        changed ??= [...heights];
        changed[index] = height;
      }
    }
    if (changed) {
      this.heights.set(changed);
    }
  }

  /** Les cartes affichées restent jusqu'à l'arrivée des nouvelles, sauf pour une autre recherche. */
  private reset(otherSearch: boolean): void {
    this.version++;
    this.requested = new Set();
    if (otherSearch) {
      this.pages.set(new Map());
      this.heights.set([]);
      this.host.scrollTop = 0;
      this.scrollTop.set(0);
    }
  }
}

/** Rang de la dernière valeur de `sorted` au plus égale à `value` (0 au minimum). */
function lastAtOrBefore(sorted: readonly number[], value: number): number {
  let low = 0;
  let high = sorted.length - 1;
  while (low < high) {
    const middle = Math.ceil((low + high) / 2);
    if (sorted[middle] <= value) {
      low = middle;
    } else {
      high = middle - 1;
    }
  }
  return low;
}
