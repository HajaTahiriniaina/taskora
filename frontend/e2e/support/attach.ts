import { APIRequestContext, APIResponse, expect, Page, test } from '@playwright/test';

import { TestAccount } from './accounts';
import { bearer } from './boards';
import { filePayload } from './cards';
import {
  assignedCard,
  CardRef,
  expectAttachmentT2Backend,
  newCard,
  seedBoard,
} from './notif-attach';

// Aides des e2e @attachment : fichiers synthétiques créés dans le test (aucun fichier dans le
// dépôt, aucune donnée réelle), envoyés par l'API ; l'amont d'attachment-service est contrôlé
// quand il est déclaré (E2E_ATTACHMENT_T1_BACKEND, E2E_ATTACHMENT_T2_BACKEND).

/** Amont déclaré par la variable `E2E_*` (absente ou vide : `undefined`). */
export function declaredBackend(variable: string): string | undefined {
  const value = process.env[variable];
  return value === '' ? undefined : value;
}

/** Annotation du test en cours, visible dans le rapport Playwright. */
export function annotate(type: string, description: string): void {
  test.info().annotations.push({ description, type });
}

/** Signale dans le rapport que des assertions strictes ne sont pas jouées, faute d'amont déclaré. */
export function annotateUndeclared(variable: string, what: string): void {
  if (declaredBackend(variable) === undefined) {
    annotate('assertions-sautées', `${variable} non déclarée : ${what}`);
  }
}

/**
 * Statuts d'un refus dont le code dépend de l'amont : le statut exact quand l'amont est déclaré,
 * les deux sinon (avec annotation).
 */
export function refusalStatuses(variable: string, symfony: number, attachment: number): number[] {
  const declared = declaredBackend(variable);
  if (declared === 'symfony') return [symfony];
  if (declared === 'attachment') return [attachment];
  annotateUndeclared(
    variable,
    `statut exact du refus (${symfony} Symfony, ${attachment} attachment)`,
  );
  return [symfony, attachment];
}

/**
 * Nom réellement servi par l'amont : `Content-Disposition` de `<url>?download=1`, sans passer par
 * l'attribut `download` du front. Garanti par attachment-service seulement (DV-10 : le pilote
 * `local` de Symfony ne pose pas l'en-tête).
 */
export async function expectServedName(
  request: APIRequestContext,
  url: string,
  name: string,
): Promise<void> {
  const variable = 'E2E_ATTACHMENT_T1_BACKEND';
  if (declaredBackend(variable) !== 'attachment') {
    annotateUndeclared(variable, `nom servi « ${name} » (Content-Disposition) non vérifié`);
    if (declaredBackend(variable) === 'symfony') {
      annotate(
        'écart',
        `DV-10 : pilote local de Symfony sans Content-Disposition, nom servi « ${name} » non vérifiable`,
      );
    }
    return;
  }
  const response = await request.get(`${url.split('?')[0]}?download=1`, { maxRedirects: 0 });
  expect(response.status(), url).toBe(200);
  const disposition = response.headers()['content-disposition'];
  expect(disposition, `Content-Disposition de ${url}`).toBeDefined();
  expect(disposition).toMatch(/^attachment/);
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(disposition)?.[1];
  const plain = /filename=(?:"([^"]*)"|([^;]+))/i.exec(disposition);
  const served = encoded ? decodeURIComponent(encoded) : (plain?.[1] ?? plain?.[2]);
  expect(served, `nom servi par l'amont (${disposition})`).toBe(name);
}

export interface AttachmentRef {
  commentId: null | number;
  createdAt: string;
  ext: string;
  id: number;
  image: boolean;
  mime: string;
  name: string;
  size: number;
  thumbUrl: null | string;
  uploader: null | { id: number; name: string };
  url: string;
}

export interface UploadedFile {
  image: boolean;
  mime: string;
  name: string;
  size: number;
  url: string;
}

export interface FileSpec {
  base64: string;
  mimeType: string;
  name: string;
}

/** Contenu (texte UTF-8 ou octets) en base64, comme attendu par `filePayload`. */
export function base64Of(content: string | Uint8Array): string {
  const bytes = typeof content === 'string' ? new TextEncoder().encode(content) : content;
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary);
}

export function fileOf(name: string, mimeType: string, content: string | Uint8Array): FileSpec {
  return { base64: base64Of(content), mimeType, name };
}

/** Les 256 valeurs d'octet, deux fois : pas de texte, pas de fin de ligne à normaliser. */
export function allBytes(): Uint8Array {
  return Uint8Array.from({ length: 512 }, (_, i) => i % 256);
}

/** PDF minimal valide pour la détection de type (en-tête, un objet, xref sommaire, trailer). */
export function pdfFile(name: string, label = 'Rapport'): FileSpec {
  const body = [
    '%PDF-1.4',
    '1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj',
    '2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj',
    '3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 200 100] >> endobj',
    `% ${label}`,
    'trailer << /Root 1 0 R /Size 4 >>',
    '%%EOF',
    '',
  ].join('\n');
  return fileOf(name, 'application/pdf', body);
}

/** JPEG réel dessiné par le navigateur (finfo et getimagesize le reconnaissent). */
export async function jpegFile(page: Page, name: string): Promise<FileSpec> {
  const base64 = await page.evaluate(() => {
    const canvas = document.createElement('canvas');
    canvas.width = 80;
    canvas.height = 60;
    const context = canvas.getContext('2d')!;
    context.fillStyle = '#ec4899';
    context.fillRect(0, 0, 80, 60);
    context.fillStyle = '#0ea5e9';
    context.fillRect(20, 15, 40, 30);
    return canvas.toDataURL('image/jpeg', 0.9).split(',')[1];
  });
  return { base64, mimeType: 'image/jpeg', name };
}

/** POST /api/cards/{id}/attachments (multipart, champ `file`), réponse brute. */
export function postAttachment(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  file: FileSpec,
): Promise<APIResponse> {
  return request.post(`/api/cards/${cardId}/attachments`, {
    headers: bearer(account),
    multipart: { file: filePayload(file) },
  });
}

/** Joint le fichier (201 exigé) et rend la pièce jointe. */
export async function attachFile(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  file: FileSpec,
): Promise<AttachmentRef> {
  const response = await postAttachment(request, account, cardId, file);
  expect(response.status(), `POST /api/cards/${cardId}/attachments (${file.name})`).toBe(201);
  expectAttachmentT2Backend(response);
  return (await response.json()) as AttachmentRef;
}

/** POST /api/uploads (multipart, champ `file`), réponse brute. */
export function postUpload(
  request: APIRequestContext,
  account: null | TestAccount,
  file: FileSpec,
): Promise<APIResponse> {
  return request.post('/api/uploads', {
    headers: account ? bearer(account) : {},
    multipart: { file: filePayload(file) },
  });
}

/** GET /api/cards/{id}/attachments (liste de la fiche). */
export async function listAttachments(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
): Promise<AttachmentRef[]> {
  const response = await request.get(`/api/cards/${cardId}/attachments`, {
    headers: bearer(account),
  });
  expect(response.status(), `GET /api/cards/${cardId}/attachments`).toBe(200);
  expectAttachmentT2Backend(response);
  return (await response.json()) as AttachmentRef[];
}

/** GET /api/attachments/{id}/content (jeton facultatif), réponse brute. */
export function getContent(
  request: APIRequestContext,
  account: null | TestAccount,
  attachmentId: number | string,
): Promise<APIResponse> {
  return request.get(`/api/attachments/${attachmentId}/content`, {
    headers: account ? bearer(account) : {},
  });
}

export interface SeededCard {
  boardId: number;
  boardTitle: string;
  card: CardRef;
  listId: number;
}

/** Tableau neuf (propriétaire = `owner`) avec une carte ; `members` y sont ajoutés. */
export async function seedCard(
  request: APIRequestContext,
  owner: TestAccount,
  label: string,
  members: { account: TestAccount; role?: 'admin' | 'member' }[] = [],
): Promise<SeededCard> {
  const { board, listId } = await seedBoard(request, owner, label);
  for (const { account, role } of members) {
    const response = await request.post(`/api/boards/${board.id}/members`, {
      data: { email: account.email, role: role ?? 'member' },
      headers: bearer(owner),
    });
    expect(response.status(), `POST /api/boards/${board.id}/members`).toBe(201);
  }
  const card = await newCard(request, owner, listId, `Fiche ${label}`);
  return { boardId: board.id, boardTitle: board.title, card, listId };
}

export { assignedCard };

/** Octets de la réponse en base64 (comparaison d'octets exacte). */
export async function bytesOf(response: APIResponse): Promise<string> {
  const body = (await response.body()) as unknown as { toString(encoding: 'base64'): string };
  return body.toString('base64');
}

/** Données des activités d'un type pour la carte (plus récentes d'abord). */
export async function activityData(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  type: string,
): Promise<Record<string, unknown>[]> {
  const response = await request.get(`/api/cards/${cardId}/activity?limit=100`, {
    headers: bearer(account),
  });
  expect(response.status(), `GET /api/cards/${cardId}/activity`).toBe(200);
  const page = (await response.json()) as {
    items: { data: Record<string, unknown>; type: string }[];
  };
  return page.items.filter((a) => a.type === type).map((a) => a.data);
}

/** Fiche de la carte (compteur et couverture). */
export async function cardDetail(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
): Promise<{
  attachmentCount: number;
  attachments: AttachmentRef[];
  coverAttachmentId: null | number;
  coverImage: null | string;
  description: null | string;
}> {
  const response = await request.get(`/api/cards/${cardId}`, { headers: bearer(account) });
  expect(response.status(), `GET /api/cards/${cardId}`).toBe(200);
  return (await response.json()) as Awaited<ReturnType<typeof cardDetail>>;
}

/**
 * En-tête `X-Content-Type-Options` : `nosniff` (le service et nginx le posent tous deux, d'où
 * parfois « nosniff, nosniff » : valeurs répétées, jamais une autre valeur).
 */
export function isNosniff(value: string | undefined): boolean {
  return (
    value !== undefined && value.split(',').every((part) => part.trim().toLowerCase() === 'nosniff')
  );
}
