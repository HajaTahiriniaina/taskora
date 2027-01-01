import { HttpErrorResponse } from '@angular/common/http';
import {
  computed,
  effect,
  inject,
  Injectable,
  InjectionToken,
  signal,
  untracked,
} from '@angular/core';
import { CapacitorHttp } from '@capacitor/core';
import { Attachment } from '@taskora/core/models';
import { API_BASE_URL, PublicUrls } from '@taskora/core/server-address';
import { TimeoutError } from 'rxjs';

import { FileStore, MAX_FILE, MAX_IMAGE, MAX_TOTAL } from './file-store';
import { LocalStore, StaleWriteError, StoredFile } from './local-store';
import { SessionChangedError, SessionService } from './session.service';

export type KeepFailure =
  | 'disk'
  | 'full'
  | 'gone'
  | 'incomplete'
  | 'offline'
  | 'refused'
  | 'server'
  | 'too-big'
  | 'unavailable';

export class KeepFileError extends Error {
  constructor(readonly reason: KeepFailure) {
    super(reason);
  }
}

interface NativeResponse {
  /** Corps en base64 ; texte d'erreur si `status` n'est pas un succès. */
  data: unknown;
  headers: Record<string, string>;
  status: number;
}

/**
 * Lecture d'un fichier public par le système, redirections rendues telles quelles. `/uploads/…` n'a pas
 * d'en-têtes CORS : la webview ne peut pas le lire elle-même.
 */
export const NATIVE_GET = new InjectionToken<
  (url: string, headers: Record<string, string>) => Promise<NativeResponse>
>('NATIVE_GET', {
  factory: () => (url, headers) =>
    CapacitorHttp.get({
      connectTimeout: 15_000,
      disableRedirects: true,
      headers,
      readTimeout: 30_000,
      responseType: 'blob',
      url,
    }),
  providedIn: 'root',
});

/** Durée sans rien recevoir au-delà de laquelle un téléchargement est abandonné. */
const IDLE_MS = 30_000;
/** Octets réunis avant chaque écriture, pour limiter les appels au système. */
const CHUNK = 512 * 1024;
const PARALLEL_IMAGES = 3;

/** Fichiers gardés sur le téléphone : miniatures, d'elles-mêmes ; pièces jointes, à la demande. */
@Injectable({ providedIn: 'root' })
export class FilesService {
  private readonly disk = inject(FileStore);
  /** Faux en mode essai navigateur : les images viennent alors du serveur. */
  readonly available = this.disk.available;
  private readonly entriesState = signal<{ file: StoredFile; url: string }[]>([]);
  readonly keptFiles = computed(() =>
    this.entriesState()
      .map(({ file }) => file)
      .filter((file) => file.kind === 'kept'),
  );
  readonly usedBytes = computed(() =>
    this.entriesState().reduce((total, { file }) => total + file.size, 0),
  );

  private readonly api = inject(API_BASE_URL);
  private readonly bySource = computed(
    () => new Map(this.entriesState().map(({ file, url }) => [file.source, url])),
  );
  /** Changements du dossier et de ses fiches, un à un. */
  private changes: Promise<unknown> = Promise.resolve();
  private counter = 0;
  /** Téléchargements demandés par l'utilisateur, un à un. */
  private downloads: Promise<unknown> = Promise.resolve();
  private readonly nativeGet = inject(NATIVE_GET);
  private readonly publicUrls = inject(PublicUrls);
  private readonly session = inject(SessionService);
  private readonly store = inject(LocalStore);
  /** Fichiers en cours d'écriture, à ne pas balayer. */
  private readonly writing = new Set<string>();

  constructor() {
    // Déconnexion ou autre compte : les fichiers montrés sont ceux du compte présent.
    effect(() => {
      this.session.account();
      // Hors de l'effet : `load` lit et écrit la liste des fichiers.
      untracked(() => void this.load().catch(() => undefined));
    });
  }

  /**
   * Télécharge les miniatures qui manquent au tableau et retire celles qu'il n'emploie plus. `evict` :
   * remplacer au besoin d'anciennes miniatures d'autres tableaux. Un échec laisse l'image absente.
   */
  async fetchImages(boardId: number, evict: boolean): Promise<void> {
    if (!this.available) {
      return;
    }
    const generation = this.store.generation;
    const startedAt = Date.now();
    const images = await this.store.images(boardId);
    const wanted = new Set(images.map((image) => image.source));
    await this.exclusive(async () => {
      const thumbs = (await this.store.files()).filter(
        (file) => file.boardId === boardId && file.kind === 'thumb',
      );
      const unused = thumbs.filter((file) => !wanted.has(file.source)).map((file) => file.path);
      await this.discard(generation, unused);
      if (evict) {
        const used = thumbs.filter((file) => wanted.has(file.source)).map((file) => file.path);
        await this.store.touchFiles(generation, used, startedAt);
      }
      await this.load();
    });
    const known = this.bySource();
    const missing = [...new Map(images.map((image) => [image.source, image])).values()].filter(
      (image) => !known.has(image.source),
    );
    const next = async (): Promise<void> => {
      for (let image = missing.shift(); image; image = missing.shift()) {
        if (generation !== this.store.generation) {
          return;
        }
        const bytes = await this.readImage(image.source).catch(() => null);
        if (!bytes?.length) {
          continue;
        }
        const path = `thumbs/${safeName(image.source.slice('/uploads/'.length))}`;
        const file: StoredFile = {
          boardId,
          cardId: image.cardId,
          kind: 'thumb',
          mime: 'image/*',
          name: path.slice('thumbs/'.length),
          path,
          size: bytes.length,
          source: image.source,
          usedAt: Date.now(),
        };
        try {
          await this.write(generation, file, evict ? startedAt : 0, (append) => append(bytes));
        } catch {
          // Plus de place, ou compte quitté : les images suivantes n'en auraient pas davantage.
          return;
        }
      }
    };
    await Promise.all(Array.from({ length: PARALLEL_IMAGES }, next));
  }

  /** Adresse affichable d'une image `/uploads/…`, ou `null` si elle n'est pas sur ce téléphone. */
  image(source: null | string): null | string {
    if (!source) {
      return null;
    }
    return this.available ? (this.bySource().get(source) ?? null) : this.publicUrls.file(source);
  }

  /** Garde une pièce jointe hors ligne. Rejette avec `KeepFileError`, sans laisser de fichier partiel. */
  keep(boardId: number, cardId: number, attachment: Attachment): Promise<void> {
    const result = this.downloads.then(() => this.download(boardId, cardId, attachment));
    this.downloads = result.catch(() => undefined);
    return result;
  }

  kept(attachmentId: number): null | StoredFile {
    return this.keptFiles().find((file) => file.path.startsWith(`kept/${attachmentId}/`)) ?? null;
  }

  /** Relit les fiches des fichiers. */
  async load(): Promise<void> {
    // Sans compte, lire la base la recréerait, vide, juste après son effacement.
    const files = this.available && this.session.account() ? await this.store.files() : [];
    const urls = new Map(this.entriesState().map(({ file, url }) => [file.path, url]));
    this.entriesState.set(
      await Promise.all(
        files.map(async (file) => ({
          file,
          url: urls.get(file.path) ?? (await this.disk.url(file.path)),
        })),
      ),
    );
  }

  /** Ouvre un fichier gardé dans une autre application du téléphone. */
  open(file: StoredFile): Promise<void> {
    return this.disk.open(file.path, file.mime);
  }

  /** Retire un fichier gardé, à la demande de l'utilisateur. */
  release(file: StoredFile): Promise<void> {
    return this.exclusive(async () => {
      await this.discard(this.store.generation, [file.path]);
      await this.load();
    });
  }

  /**
   * Remet d'accord le dossier et ses fiches : restes d'un téléchargement interrompu, fichiers d'un
   * tableau effacé, fiches dont le fichier a disparu.
   */
  sweep(): Promise<void> {
    return this.exclusive(async () => {
      if (!this.available) {
        return;
      }
      const generation = this.store.generation;
      const [known, present] = [await this.store.files(), await this.disk.list()];
      const recorded = new Set(known.map((file) => file.path));
      const existing = new Set(present.map((file) => file.path));
      for (const { path } of present) {
        if (!recorded.has(path) && !this.writing.has(path)) {
          await this.disk.remove(path);
        }
      }
      await this.store.removeFiles(
        generation,
        known.map((file) => file.path).filter((path) => !existing.has(path)),
      );
      await this.load();
    });
  }

  private async discard(generation: number, paths: string[]): Promise<void> {
    if (paths.length > 0) {
      // La fiche d'abord : arrêtée au milieu, l'application retrouve un fichier inconnu, balayé au démarrage.
      await this.store.removeFiles(generation, paths);
      for (const path of paths) {
        await this.disk.remove(path);
      }
    }
  }

  private async download(boardId: number, cardId: number, attachment: Attachment): Promise<void> {
    if (!this.available) {
      throw new KeepFileError('unavailable');
    }
    if (attachment.size > MAX_FILE) {
      throw new KeepFileError('too-big');
    }
    const generation = this.store.generation;
    if (!(await this.hasRoom(attachment.size))) {
      throw new KeepFileError('full');
    }
    const aborter = new AbortController();
    try {
      const response = await this.request(attachment.id, aborter);
      const file: StoredFile = {
        boardId,
        cardId,
        kind: 'kept',
        mime: attachment.mime,
        name: attachment.name,
        path: `kept/${attachment.id}/${safeName(attachment.name)}`,
        size: attachment.size,
        source: attachment.url,
        usedAt: Date.now(),
      };
      await this.write(generation, file, Infinity, (append) =>
        receive(response, attachment.size, append),
      );
    } catch (error) {
      if (error instanceof KeepFileError) {
        throw error;
      }
      throw new KeepFileError(
        error instanceof StaleWriteError || error instanceof SessionChangedError
          ? 'refused'
          : 'disk',
      );
    } finally {
      aborter.abort();
    }
  }

  private exclusive<T>(change: () => Promise<T>): Promise<T> {
    const result = this.changes.then(change);
    this.changes = result.catch(() => undefined);
    return result;
  }

  /** Place trouvable sans toucher aux fichiers gardés. */
  private async hasRoom(size: number): Promise<boolean> {
    const kept = (await this.store.files()).filter((file) => file.kind === 'kept');
    return kept.reduce((total, file) => total + file.size, size) <= MAX_TOTAL;
  }

  /** Libère la place nécessaire en retirant les plus anciennes miniatures, d'avant `evictBefore`. */
  private async makeRoom(generation: number, size: number, evictBefore: number): Promise<void> {
    const files = await this.store.files();
    let excess = files.reduce((total, file) => total + file.size, size) - MAX_TOTAL;
    const evicted: string[] = [];
    const candidates = files
      .filter((file) => file.kind === 'thumb' && file.usedAt < evictBefore)
      .sort((a, b) => a.usedAt - b.usedAt);
    for (const file of candidates) {
      if (excess <= 0) {
        break;
      }
      evicted.push(file.path);
      excess -= file.size;
    }
    if (excess > 0) {
      throw new KeepFileError('full');
    }
    await this.discard(generation, evicted);
  }

  /** Octets d'une image publique, ou `null`. Une seule redirection, vers une adresse HTTPS. */
  private async readImage(source: string): Promise<null | Uint8Array> {
    // Borne la réponse : un fichier plus gros n'est lu qu'en partie, puis écarté.
    const headers = { Range: `bytes=0-${MAX_IMAGE - 1}` };
    const address = this.publicUrls.file(source);
    let response = await this.nativeGet(address, headers);
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      const location = header(response, 'location');
      const target = URL.canParse(location, address) ? new URL(location, address) : null;
      if (!target || target.protocol !== new URL(address).protocol) {
        return null;
      }
      response = await this.nativeGet(target.href, headers);
    }
    if (![200, 206].includes(response.status) || typeof response.data !== 'string') {
      return null;
    }
    const total = Number(/\/(\d+)$/.exec(header(response, 'content-range'))?.[1] ?? 0);
    const bytes = Uint8Array.from(atob(response.data), (char) => char.charCodeAt(0));
    return Math.max(total, bytes.length) > MAX_IMAGE ? null : bytes;
  }

  private async request(attachmentId: number, aborter: AbortController): Promise<Response> {
    const timer = setTimeout(() => aborter.abort(), IDLE_MS);
    let response: Response;
    try {
      response = await this.session.fetch(
        `${this.api}/attachments/${attachmentId}/content`,
        aborter.signal,
      );
    } catch (error) {
      if (error instanceof SessionChangedError) {
        throw error;
      }
      const status = error instanceof HttpErrorResponse ? error.status : 0;
      throw new KeepFileError(
        status === 401
          ? 'refused'
          : status > 0 && !(error instanceof TimeoutError)
            ? 'server'
            : 'offline',
      );
    } finally {
      clearTimeout(timer);
    }
    if (response.ok && response.body) {
      return response;
    }
    throw new KeepFileError(
      response.status === 401
        ? 'refused'
        : [403, 404].includes(response.status)
          ? 'gone'
          : 'server',
    );
  }

  /** Écrit sous un nom provisoire, puis enregistre la fiche et renomme : jamais de fichier partiel. */
  private async write(
    generation: number,
    file: StoredFile,
    evictBefore: number,
    produce: (append: (bytes: Uint8Array) => Promise<void>) => Promise<void>,
  ): Promise<void> {
    const draft = `tmp/${Date.now()}-${++this.counter}`;
    this.writing.add(draft);
    const assertCurrent = () => {
      if (generation !== this.store.generation) {
        throw new StaleWriteError();
      }
    };
    try {
      await produce(async (bytes) => {
        assertCurrent();
        await this.disk.append(draft, bytes);
      });
      await this.exclusive(async () => {
        await this.makeRoom(generation, file.size, evictBefore);
        await this.store.saveFile(generation, file);
        try {
          await this.disk.remove(file.path);
          await this.disk.rename(draft, file.path);
        } catch (error) {
          await this.store.removeFiles(generation, [file.path]);
          throw error;
        }
        await this.load();
      });
    } catch (error) {
      await this.disk.remove(draft).catch(() => undefined);
      throw error;
    } finally {
      this.writing.delete(draft);
    }
  }
}

function header(response: NativeResponse, name: string): string {
  const found = Object.entries(response.headers ?? {}).find(([key]) => key.toLowerCase() === name);
  return found ? String(found[1]) : '';
}

/** Lit la réponse par morceaux ; s'arrête dès qu'elle dépasse la taille annoncée. */
async function receive(
  response: Response,
  size: number,
  append: (bytes: Uint8Array) => Promise<void>,
): Promise<void> {
  const reader = response.body!.getReader();
  let received = 0;
  let pending: Uint8Array[] = [];
  let waiting = 0;
  const flush = async () => {
    const bytes = new Uint8Array(waiting);
    let offset = 0;
    for (const part of pending) {
      bytes.set(part, offset);
      offset += part.length;
    }
    pending = [];
    waiting = 0;
    await append(bytes);
  };
  try {
    for (;;) {
      const { done, value } = await readChunk(reader);
      if (done) {
        break;
      }
      received += value.length;
      if (received > size) {
        throw new KeepFileError('incomplete');
      }
      pending.push(value);
      waiting += value.length;
      if (waiting >= CHUNK) {
        await flush();
      }
    }
    if (received !== size) {
      throw new KeepFileError('incomplete');
    }
    await flush();
  } finally {
    void reader.cancel().catch(() => undefined);
  }
}

async function readChunk(reader: ReadableStreamDefaultReader<Uint8Array>) {
  let timer: ReturnType<typeof setTimeout> | undefined;
  const idle = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new Error('délai dépassé')), IDLE_MS);
  });
  try {
    return await Promise.race([reader.read(), idle]);
  } catch {
    throw new KeepFileError('offline');
  } finally {
    clearTimeout(timer);
  }
}

/** Nom sans séparateur, sans caractère spécial d'une adresse, d'au plus 100 caractères. */
function safeName(name: string): string {
  const clean = name
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .replace(/[^A-Za-z0-9.-]+/g, '_')
    .replace(/^[._]+/, '');
  const extension = /\.[A-Za-z0-9]{1,8}$/.exec(clean)?.[0] ?? '';
  return (
    clean.slice(0, clean.length - extension.length).slice(0, 100 - extension.length) + extension ||
    'fichier'
  );
}
