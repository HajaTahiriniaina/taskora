import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import {
  IonContent,
  IonHeader,
  IonRefresher,
  IonRefresherContent,
  NavController,
  Platform,
} from '@ionic/angular';
import { AvatarComponent } from '@taskora/core/avatar.component';
import { dueState, formatFieldValue } from '@taskora/core/card-format';
import { IconComponent } from '@taskora/core/icon.component';
import { Attachment, Board, CardDetail, PRIORITIES } from '@taskora/core/models';
import { TimeAgoPipe } from '@taskora/core/time-ago.pipe';

import { AutoSyncService } from '../../core/auto-sync.service';
import { ExternalLinks, LinkAddresses } from '../../core/external-links';
import { FileOpenError, MAX_FILE } from '../../core/file-store';
import { FilesService, KeepFailure, KeepFileError } from '../../core/files.service';
import { formatSize, routeId } from '../../core/format';
import { LocalStore } from '../../core/local-store';
import { SyncService } from '../../core/sync.service';
import { HeaderComponent } from '../../ui/header.component';
import { RichTextComponent } from '../../ui/rich-text.component';
import { StatusComponent } from '../../ui/status.component';
import { UnreadableComponent } from '../../ui/unreadable.component';

const KEEP_FAILURES: Record<KeepFailure, string> = {
  disk: 'Le fichier n’a pas pu être enregistré : vérifiez la place libre du téléphone.',
  full: 'Les 500 Mo réservés aux fichiers sont occupés. Retirez des fichiers gardés dans les réglages.',
  gone: 'Ce fichier n’existe plus, ou vous n’y avez plus accès.',
  incomplete: 'Téléchargement incomplet. Réessayez.',
  offline: 'Téléchargement interrompu : vérifiez la connexion, puis réessayez.',
  refused: 'Reconnectez-vous pour télécharger ce fichier.',
  server: 'Le serveur n’a pas pu envoyer ce fichier. Réessayez plus tard.',
  'too-big': 'Ce fichier dépasse 25 Mo : il ne peut pas être gardé hors ligne.',
  unavailable: 'Les fichiers hors ligne ne sont pas disponibles ici.',
};
const DUE_LABELS = { done: 'Terminée', later: '', overdue: 'En retard', soon: 'Bientôt' };
/** Au-dessus du retour à la page précédente (0). */
const VIEWER_BACK_PRIORITY = 110;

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
    RichTextComponent,
    StatusComponent,
    TimeAgoPipe,
    UnreadableComponent,
  ],
  selector: 'tk-card',
  styleUrl: './card.page.scss',
  templateUrl: './card.page.html',
})
export class CardPage {
  protected readonly board = signal<Board | null>(null);
  protected readonly card = signal<CardDetail | null>(null);
  protected readonly files = inject(FilesService);
  protected readonly cover = computed(() => this.files.image(this.card()?.coverImage ?? null));
  protected readonly due = computed(() => {
    const card = this.card();
    if (!card?.dueDate) {
      return null;
    }
    const state = dueState(card)!;
    const date = new Date(card.dueDate).toLocaleString('fr-FR', {
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      month: 'long',
      year: 'numeric',
    });
    return { date, label: DUE_LABELS[state], state };
  });
  protected readonly error = signal<null | string>(null);
  /** Dernier échec de chaque pièce jointe. */
  protected readonly failures = signal<Record<number, string>>({});
  private readonly addresses = inject(LinkAddresses);
  protected readonly fields = computed(() => {
    const card = this.card();
    return (this.board()?.customFields ?? []).flatMap((field) => {
      const raw = card?.customValues[field.id];
      const value = formatFieldValue(field, raw);
      const link = field.type === 'url' ? this.addresses.resolve(String(raw ?? '')) : null;
      return value ? [{ ...value, id: field.id, link, name: field.name }] : [];
    });
  });
  protected readonly formatSize = formatSize;
  /** Téléchargements en cours. */
  protected readonly keeping = signal<ReadonlySet<number>>(new Set());
  protected readonly labels = computed(() => {
    const ids = this.card()?.labelIds ?? [];
    return (this.board()?.labels ?? []).filter((label) => ids.includes(label.id));
  });
  protected readonly listTitle = computed(
    () =>
      this.board()?.lists.find((list) => list.id === this.card()?.listId)?.title ??
      this.card()?.listTitle,
  );
  protected readonly loaded = signal(false);
  protected readonly maxFile = MAX_FILE;
  protected readonly priority = computed(() =>
    PRIORITIES.find(({ value }) => value !== 'none' && value === this.card()?.priority),
  );
  protected readonly progress = computed(() => {
    const items = this.card()?.checklist ?? [];
    return { done: items.filter((item) => item.done).length, total: items.length };
  });
  protected readonly sync = inject(SyncService);
  protected readonly syncedAt = signal<null | number>(null);
  protected readonly viewed = signal<null | { name: string; url: string }>(null);
  protected readonly zoomed = signal(false);
  private readonly auto = inject(AutoSyncService);

  private readonly params = inject(ActivatedRoute).snapshot.paramMap;
  private readonly boardId = routeId(this.params.get('board'));
  private readonly cardId = routeId(this.params.get('card'));
  private readonly closeButton = viewChild<ElementRef<HTMLButtonElement>>('closeViewer');
  private readonly links = inject(ExternalLinks);
  private readonly navigation = inject(NavController);
  private readonly store = inject(LocalStore);

  constructor() {
    effect(() => {
      this.sync.revision();
      untracked(() => void this.load());
    });
    const platform = inject(Platform);
    effect((onCleanup) => {
      if (this.viewed()) {
        this.closeButton()?.nativeElement.focus();
        const back = platform.backButton.subscribeWithPriority(VIEWER_BACK_PRIORITY, () =>
          this.viewed.set(null),
        );
        onCleanup(() => back.unsubscribe());
      }
    });
    inject(DestroyRef).onDestroy(() => this.viewed.set(null));
  }

  ionViewWillEnter(): void {
    this.auto.openBoard.set(this.boardId);
  }

  protected back(): void {
    void this.navigation.navigateBack(`/tableaux/${this.boardId ?? ''}`);
  }

  protected async keep(attachment: Attachment): Promise<void> {
    if (this.boardId === null || this.cardId === null || this.keeping().has(attachment.id)) {
      return;
    }
    this.fail(attachment.id, null);
    this.setKeeping(attachment.id, true);
    try {
      await this.files.keep(this.boardId, this.cardId, attachment);
    } catch (error) {
      const reason = error instanceof KeepFileError ? error.reason : 'disk';
      this.fail(attachment.id, KEEP_FAILURES[reason]);
    } finally {
      this.setKeeping(attachment.id, false);
    }
  }

  protected async load(): Promise<void> {
    try {
      const [found, copy] =
        this.boardId === null || this.cardId === null
          ? [null, null]
          : await Promise.all([this.store.card(this.cardId), this.store.boardCopy(this.boardId)]);
      const here = copy !== null && found?.boardId === this.boardId;
      this.card.set(here ? found.card : null);
      this.board.set(copy?.board ?? null);
      this.syncedAt.set(copy?.syncedAt ?? null);
      this.loaded.set(true);
      this.error.set(null);
    } catch (error) {
      this.error.set(this.sync.report(error));
    }
  }

  /** Image gardée ou sa miniature : dans l'application. Autre fichier : dans celle qui sait l'ouvrir. */
  protected async open(attachment: Attachment): Promise<void> {
    const file = this.files.kept(attachment.id);
    const image = attachment.image
      ? (this.files.image(attachment.url) ?? this.files.image(attachment.thumbUrl))
      : null;
    this.fail(attachment.id, null);
    if (image) {
      this.zoomed.set(false);
      this.viewed.set({ name: attachment.name, url: image });
    } else if (file) {
      await this.files
        .open(file)
        .catch((error: unknown) =>
          this.fail(
            attachment.id,
            error instanceof FileOpenError
              ? 'Aucune application de ce téléphone n’ouvre ce type de fichier.'
              : 'Ce fichier n’a pas pu être ouvert.',
          ),
        );
    }
  }

  protected openLink(address: string): void {
    void this.links.open(address).catch(() => undefined);
  }

  protected async pull(event: Event): Promise<void> {
    await this.refresh();
    await (event.target as HTMLIonRefresherElement).complete();
  }

  protected async refresh(): Promise<void> {
    if (this.boardId !== null) {
      await this.sync.syncBoard(this.boardId);
    }
  }

  protected async release(attachment: Attachment): Promise<void> {
    const file = this.files.kept(attachment.id);
    if (file) {
      await this.files
        .release(file)
        .catch(() => this.fail(attachment.id, 'Ce fichier n’a pas pu être retiré.'));
    }
  }

  protected thumbnail(attachment: Attachment): null | string {
    return attachment.image
      ? (this.files.image(attachment.thumbUrl) ?? this.files.image(attachment.url))
      : null;
  }

  private fail(id: number, message: null | string): void {
    this.failures.update(({ [id]: _, ...others }) =>
      message ? { ...others, [id]: message } : others,
    );
  }

  private setKeeping(id: number, active: boolean): void {
    const keeping = new Set(this.keeping());
    if (active) {
      keeping.add(id);
    } else {
      keeping.delete(id);
    }
    this.keeping.set(keeping);
  }
}
