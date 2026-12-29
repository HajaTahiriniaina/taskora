import { NgTemplateOutlet } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  Component,
  computed,
  HostListener,
  inject,
  OnInit,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { ApiService, TrashedBoard } from '../../core/api.service';
import { AuthService } from '../../core/auth.service';
import { DialogService } from '../../core/dialog.service';
import { BACKGROUNDS, BoardSummary } from '../../core/models';
import { serverMessage } from '../../core/server-message';
import { ToastService } from '../../core/toast.service';
import { TrelloTransferService } from '../../core/trello-transfer.service';
import { AvatarComponent } from '../../shared/avatar.component';
import { IconComponent } from '../../shared/icon.component';
import { TrelloAccessComponent } from '../../shared/trello-access.component';

@Component({
  imports: [
    NgTemplateOutlet,
    FormsModule,
    RouterLink,
    IconComponent,
    AvatarComponent,
    TrelloAccessComponent,
  ],
  selector: 'tk-dashboard',
  styleUrl: './dashboard.component.scss',
  templateUrl: './dashboard.component.html',
})
export class DashboardComponent implements OnInit {
  access = viewChild(TrelloAccessComponent);
  auth = inject(AuthService);
  backgrounds = BACKGROUNDS;
  boards = signal<BoardSummary[]>([]);

  collaborators = computed(
    () => new Set(this.boards().flatMap((b) => b.members.map((m) => m.id))).size,
  );
  copyFiles = signal(true);
  creating = signal(false);
  query = signal('');
  filtered = computed(() => {
    const q = this.query().toLowerCase().trim();
    return this.boards().filter(
      (b) =>
        !q || b.title.toLowerCase().includes(q) || (b.description ?? '').toLowerCase().includes(q),
    );
  });
  favorites = computed(() => this.filtered().filter((b) => b.favorite));
  form = { background: 'aurora', description: '', title: '' };
  greeting = (() => {
    const h = new Date().getHours();
    return h < 6 ? 'Bonne nuit' : h < 18 ? 'Bonjour' : 'Bonsoir';
  })();
  importError = signal<null | string>(null);
  importFile = signal<File | null>(null);
  importing = signal(false);
  loading = signal(true);
  showCreate = signal(false);
  /** Trello import dialog */
  showImport = signal(false);
  // ---------- trash (boards deleted by their owner, 30 days) ----------
  showTrash = signal(false);

  totalCards = computed(() => this.boards().reduce((s, b) => s + b.cardCount, 0));
  trashedBoards = signal<null | TrashedBoard[]>(null);
  private api = inject(ApiService);
  private dialog = inject(DialogService);

  private router = inject(Router);

  private toast = inject(ToastService);
  private trello = inject(TrelloTransferService);

  @HostListener('document:keydown.escape')
  closeCreate() {
    if (this.dialog.isOpen()) return;
    this.showCreate.set(false);
    this.showTrash.set(false);
    if (!this.importing()) this.showImport.set(false);
  }

  create() {
    if (!this.form.title.trim()) return;
    this.creating.set(true);
    this.api.createBoard(this.form).subscribe({
      error: () => this.creating.set(false),
      next: (b) => {
        this.toast.success('Tableau créé 🎉');
        this.router.navigate(['/boards', b.id]);
      },
    });
  }

  daysLeft(purgeAt: string): number {
    return Math.max(0, Math.ceil((new Date(purgeAt).getTime() - Date.now()) / 86400000));
  }

  firstName() {
    return this.auth.user()?.name.split(' ')[0] ?? '';
  }

  /**
   * Trello JSON export → new board (card numbers, labels, comments, checklists kept), then,
   * when asked, copy of the files attached on Trello into Taskora (key / token in memory only).
   */
  async importTrello() {
    const file = this.importFile();
    if (!file || this.importing()) return;
    this.importError.set(null);
    const copy = this.copyFiles();
    if (copy && !(await this.access()!.verify())) return;
    this.importing.set(true);
    this.api.importTrello(file).subscribe({
      error: (error: HttpErrorResponse) => {
        this.importing.set(false);
        // 401: the interceptor ends the session, nothing to show in the dialog.
        if (error.status === 401) return;
        this.importError.set(serverMessage(error));
      },
      next: ({ boardId, report: r }) => {
        this.importing.set(false);
        this.showImport.set(false);
        this.toast.show(
          `Import terminé : ${r.lists} listes, ${r.cards} cartes (numéros conservés), ${r.comments} commentaires.`,
          'success',
          6000,
        );
        if (r.membersUnmatched.length) {
          this.toast.show(
            `${r.membersUnmatched.length} membre(s) Trello sans compte Taskora : invitez-les depuis « Partager ».`,
            'info',
            8000,
          );
        }
        this.router.navigate(['/boards', boardId]);
        if (copy && r.files) this.trello.start(boardId);
      },
    });
  }

  ngOnInit() {
    this.api.boards().subscribe({
      error: () => this.loading.set(false),
      next: (b) => {
        this.boards.set(b);
        this.loading.set(false);
      },
    });
  }

  openCreate() {
    this.form = {
      background: BACKGROUNDS[Math.floor(Math.random() * BACKGROUNDS.length)],
      description: '',
      title: '',
    };
    this.showCreate.set(true);
  }

  openImport() {
    this.importFile.set(null);
    this.importError.set(null);
    this.showImport.set(true);
  }

  openTrash() {
    this.trashedBoards.set(null);
    this.showTrash.set(true);
    this.api.trashBoards().subscribe((b) => this.trashedBoards.set(b));
  }

  pickImportFile(input: HTMLInputElement) {
    this.importFile.set(input.files?.[0] ?? null);
    this.importError.set(null);
    input.value = '';
  }

  async purgeBoard(b: TrashedBoard) {
    if (
      !(await this.dialog.confirm({
        confirmText: 'Supprimer définitivement',
        text: `« ${b.title} », ses listes, cartes et pièces jointes seront effacés. Cette action est irréversible.`,
        title: 'Supprimer définitivement ?',
      }))
    )
      return;
    this.api
      .purgeTrashBoard(b.id)
      .subscribe(() => this.trashedBoards.update((l) => (l ?? []).filter((x) => x.id !== b.id)));
  }

  restoreBoard(b: TrashedBoard) {
    this.api.restoreTrashBoard(b.id).subscribe(() => {
      this.trashedBoards.update((l) => (l ?? []).filter((x) => x.id !== b.id));
      this.api.boards().subscribe((list) => this.boards.set(list));
      this.toast.success(`« ${b.title} » restauré`);
    });
  }

  shortDate(d: string) {
    return new Date(d).toLocaleDateString('fr-FR', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
    });
  }

  toggleFavorite(b: BoardSummary, e: Event) {
    e.preventDefault();
    e.stopPropagation();
    this.boards.update((list) =>
      list.map((x) => (x.id === b.id ? { ...x, favorite: !x.favorite } : x)),
    );
    this.api.toggleFavorite(b.id).subscribe();
  }
}
