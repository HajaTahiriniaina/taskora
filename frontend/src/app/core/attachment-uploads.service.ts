import { HttpErrorResponse, HttpEvent, HttpEventType } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { ApiService } from '@taskora/core/api.service';
import { Attachment } from '@taskora/core/models';
import { serverMessage } from '@taskora/core/server-message';
import { finalize, Observable, Subject, Subscription, takeUntil } from 'rxjs';

import { AuthService } from './auth.service';
import { ToastService } from './toast.service';

export const MAX_ATTACHMENT = 100 * 1024 * 1024;
/** Files sent at the same time. nginx accepts 10 per address (frontend/nginx.conf): about three people. */
const AT_ONCE = 3;
/** Refusals (429, 503) of one file before giving up: about 10 minutes. */
const MAX_REFUSALS = 20;

export interface PendingUpload {
  cardId: number;
  /** 0: waiting for its turn */
  loaded: number;
  name: string;
  /** 0-100: bytes sent to the server */
  progress: number;
  /** All bytes sent: the server is storing the file (Amazon S3) */
  saving: boolean;
  size: number;
  uid: number;
}

/**
 * Card attachment uploads, shared by the board (file dropped on a card) and the card modal
 * (button, drop). Keeps the uploads, waiting or in flight, with their progress so both views can show them.
 * All uploads of the application, rich text included, go through one queue (`queued`).
 */
@Injectable({ providedIn: 'root' })
export class AttachmentUploadsService {
  private api = inject(ApiService);
  private toast = inject(ToastService);
  private sessionEnded = inject(AuthService).sessionEnded;
  private seq = 0;
  private running = 0;
  private subscriptions = new Map<number, Subscription>();
  /** Starts of the waiting uploads, in order. Rich text files first: someone is writing around them. */
  private waiting: { first: (() => void)[]; then: (() => void)[] } = { first: [], then: [] };

  readonly pending = signal<PendingUpload[]>([]);
  /** Emitted for each attachment once stored. */
  readonly added = new Subject<{ attachment: Attachment; cardId: number }>();

  /** cardId → overall progress (0-100) of its in-flight uploads (100 = being stored) */
  readonly progressByCard = computed(() => {
    const out = new Map<number, { done: number; total: number }>();
    for (const p of this.pending()) {
      const o = out.get(p.cardId) ?? { done: 0, total: 0 };
      o.done += Math.min(p.loaded, p.size);
      o.total += p.size;
      out.set(p.cardId, o);
    }
    return new Map(
      [...out].map(([id, o]) => [
        id,
        o.total ? Math.min(100, Math.floor((o.done / o.total) * 100)) : 0,
      ]),
    );
  });

  constructor() {
    // Before any `takeUntil` below frees a place: a waiting file never leaves under the next account.
    this.sessionEnded.subscribe(() => (this.waiting = { first: [], then: [] }));
  }

  /**
   * Sends `request` when a place is free, and again after a 429 or 503 (Retry-After), keeping its place
   * meanwhile. Unsubscribing cancels it. Completes without a response when the session ends.
   */
  queued<T>(request: Observable<HttpEvent<T>>, first = false): Observable<HttpEvent<T>> {
    return new Observable<HttpEvent<T>>((subscriber) => {
      const queue = first ? this.waiting.first : this.waiting.then;
      let started = false;
      let refusals = 0;
      let sent: Subscription | undefined;
      let timer: ReturnType<typeof setTimeout> | undefined;
      const send = () => {
        sent = request.subscribe({
          complete: () => subscriber.complete(),
          error: (err: unknown) => {
            const refused =
              err instanceof HttpErrorResponse && (err.status === 429 || err.status === 503);
            if (!refused || ++refusals > MAX_REFUSALS) {
              if (refused) this.toast.show(serverMessage(err), 'error');
              subscriber.error(err);
              return;
            }
            subscriber.next({ loaded: 0, type: HttpEventType.UploadProgress });
            timer = setTimeout(send, retryDelay(err, refusals));
          },
          next: (e) => subscriber.next(e),
        });
      };
      const start = () => {
        started = true;
        this.running++;
        send();
      };
      queue.push(start);
      this.startNext();
      return () => {
        clearTimeout(timer);
        sent?.unsubscribe();
        if (started) this.running--;
        else if (queue.includes(start)) queue.splice(queue.indexOf(start), 1);
        this.startNext();
      };
    }).pipe(takeUntil(this.sessionEnded));
  }

  private startNext() {
    while (this.running < AT_ONCE) {
      const start = this.waiting.first.shift() ?? this.waiting.then.shift();
      if (!start) return;
      start();
    }
  }

  /** Drops a waiting file or interrupts its upload. */
  cancel(uid: number) {
    this.subscriptions.get(uid)?.unsubscribe();
  }

  upload(cardId: number, files: Iterable<File>) {
    for (const file of files) {
      if (file.size > MAX_ATTACHMENT) {
        this.toast.show(`« ${file.name} » dépasse 100 Mo.`, 'error');
        continue;
      }
      if (!file.size && !file.type) {
        this.toast.show(`« ${file.name} » est un dossier ou un fichier vide.`, 'error');
        continue;
      }
      const uid = ++this.seq;
      this.pending.update((p) => [
        ...p,
        {
          uid,
          cardId,
          name: file.name,
          size: file.size || 1,
          progress: 0,
          loaded: 0,
          saving: false,
        },
      ]);
      const done = () => {
        this.subscriptions.delete(uid);
        this.pending.update((p) => p.filter((x) => x.uid !== uid));
      };
      const sent = this.queued(this.api.addAttachment(cardId, file)).pipe(finalize(done));
      const subscription = sent.subscribe({
        next: (e) => {
          if (e.type === HttpEventType.UploadProgress) {
            const total = e.total ?? file.size;
            const progress = total ? Math.min(100, Math.floor((e.loaded / total) * 100)) : 0;
            this.pending.update((p) =>
              p.map((x) =>
                x.uid === uid ? { ...x, progress, loaded: e.loaded, saving: progress >= 100 } : x,
              ),
            );
          } else if (e.type === HttpEventType.Response && e.body) {
            done();
            this.added.next({ cardId, attachment: e.body });
          }
        },
        error: () => undefined, // error toast already shown (interceptor or queue)
      });
      this.subscriptions.set(uid, subscription);
    }
  }
}

/** Milliseconds before sending again: Retry-After (5 s without it), doubled each time up to 30 s, spread over 1 s. */
function retryDelay(err: HttpErrorResponse, refusals: number): number {
  const asked = Number(err.headers.get('Retry-After')) || 5;
  const seconds = Math.min(asked * 2 ** (refusals - 1), Math.max(30, asked));
  return (seconds + Math.random()) * 1000;
}

/** Files of a drag event (only when the user drags files from the OS, not text or cards). */
export function draggedFiles(e: DragEvent): boolean {
  return !!e.dataTransfer && Array.from(e.dataTransfer.types).includes('Files');
}

export function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} o`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} Ko`;
  return `${(bytes / 1024 / 1024).toFixed(bytes < 10 * 1024 * 1024 ? 1 : 0).replace('.', ',')} Mo`;
}

/** Short type label shown on the file thumbnail (PDF, DOCX, ZIP…). */
export function fileExt(name: string): string {
  const m = /\.([a-z0-9]{1,5})$/i.exec(name);
  return m ? m[1].toUpperCase() : 'FICHIER';
}

/** Badge color by family of file. */
export function extColor(name: string): string {
  const ext = fileExt(name).toLowerCase();
  if (ext === 'pdf') return '#dc2626';
  if (['doc', 'docx', 'odt', 'rtf', 'txt', 'md', 'pages'].includes(ext)) return '#2563eb';
  if (['xls', 'xlsx', 'ods', 'csv', 'numbers'].includes(ext)) return '#16a34a';
  if (['ppt', 'pptx', 'odp', 'key'].includes(ext)) return '#ea580c';
  if (['zip', 'rar', '7z', 'gz', 'tar'].includes(ext)) return '#ca8a04';
  if (['mp4', 'mov', 'avi', 'mkv', 'webm', 'mp3', 'wav'].includes(ext)) return '#7c3aed';
  if (['svg', 'psd', 'ai', 'fig', 'sketch', 'heic', 'tif', 'tiff', 'bmp'].includes(ext))
    return '#db2777';
  return '#64748b';
}
