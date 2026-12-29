import { APIRequestContext, expect, Locator, Page, Response } from '@playwright/test';

import { TestAccount } from './accounts';
import { bearer, waitApi } from './boards';
import { api, AttachmentDto, cardModal, expectT4Upstream, uploadFile } from './cards';
import { expectAttachmentT1Backend, expectAttachmentT2Backend } from './notif-attach';

// e2e @board (phase 3, tranche T4) : commentaires, mentions, fichiers postés dans un commentaire
// (docs/specs/comments-mentions.md, phase-3-board-workorder-t4.md §7). Données synthétiques créées
// dans chaque test ; tout contenu de commentaire porte le motif « t4-secret- » (contrôle de fuite
// des journaux de board, frontend.md §11.4 point 5). Chaque réponse T4 est contrôlée par
// expectT4Upstream (api(), t4Action, fixture `upstreams`).

export interface AuthorDto {
  avatarColor: string;
  email?: string;
  external?: boolean;
  id: number;
  name: string;
}

export interface CommentDto {
  author: AuthorDto;
  content: string;
  createdAt: string;
  id: number;
}

/** Réponse 201 de addComment (CommentCreated). */
export interface CommentCreatedDto extends CommentDto {
  attachments: (AttachmentDto & { mime: null | string; size: null | number })[];
}

/** Réponse de POST /api/uploads (attachment-service). */
export interface StoredFileDto {
  image: boolean;
  mime: string;
  name: string;
  size: number;
  url: string;
}

export const DELETE_FORBIDDEN = 'Vous ne pouvez supprimer que vos propres commentaires.';
export const NOT_FOUND = 'Ressource introuvable.';
export const IN_TRASH = 'Cet élément est dans la corbeille.';

export function postComment(
  request: APIRequestContext,
  account: TestAccount,
  cardId: number,
  content: string,
): Promise<CommentCreatedDto> {
  return api(request, account, 'POST', `/api/cards/${cardId}/comments`, 201, { content });
}

export async function deleteComment(
  request: APIRequestContext,
  account: TestAccount,
  commentId: number,
): Promise<void> {
  await api(request, account, 'DELETE', `/api/comments/${commentId}`, 204);
}

/**
 * Les commentaires sont triés par `createdAt` décroissant seulement (Card::$comments, à la
 * seconde) : le suivant doit tomber dans une seconde ultérieure pour un ordre déterministe.
 */
export async function afterSecondOf(date: string): Promise<void> {
  await expect
    .poll(() => Date.now() - Date.parse(date), { intervals: [100], timeout: 10_000 })
    .toBeGreaterThan(1_100);
}

/** Fichier téléversé hors carte (POST /api/uploads), comme le fait l'éditeur. */
export async function storeFile(
  request: APIRequestContext,
  account: TestAccount,
  file: { base64: string; mimeType: string; name: string },
): Promise<StoredFileDto> {
  const response = await uploadFile(request, account, '/api/uploads', file);
  return (await response.json()) as StoredFileDto;
}

/** Fichier texte synthétique au contenu choisi (UTF-8). */
export function textContent(name: string, text: string) {
  const bytes = Array.from(new TextEncoder().encode(text), (byte) => String.fromCharCode(byte));
  return { base64: btoa(bytes.join('')), mimeType: 'text/plain', name };
}

/** Octets d'une pièce jointe, lus par attachment-service (/api/attachments/{id}/content). */
export async function attachmentText(
  request: APIRequestContext,
  account: TestAccount,
  attachmentId: number,
): Promise<string> {
  const response = await request.get(`/api/attachments/${attachmentId}/content`, {
    headers: bearer(account),
  });
  expectAttachmentT1Backend(response);
  expect(response.status(), `GET /api/attachments/${attachmentId}/content`).toBe(200);
  return response.text();
}

/** Clé de stockage conforme à Uploads::KEY_PATTERN, jamais téléversée (objet absent). */
export function absentUploadUrl(name: string): string {
  const hex = Array.from({ length: 32 }, () => Math.floor(Math.random() * 16).toString(16)).join(
    '',
  );
  return `/uploads/2026/12/${hex}/${name}`;
}

/** Puce de mention telle que l'insère l'éditeur (attributs dans l'ordre demandé). */
export function mentionChip(user: { id: number; name: string }, idFirst = false): string {
  const attrs = idFirst
    ? `data-id="${user.id}" data-type="mention"`
    : `data-type="mention" data-id="${user.id}"`;
  return `<span ${attrs} data-label="${user.name}">@${user.name}</span>`;
}

/**
 * Texte brut de la notification, calculé comme CardController::comment sur le **contenu stocké**
 * (`trim(html_entity_decode(strip_tags(str_replace(['</p>', '<br>'], ' ', $content))))`). Limité
 * aux contenus de ces tests : entités nommées courantes et numériques ; `trim` de PHP (garde
 * U+00A0). Les contenus restent sous 80 colonnes : aucune troncature.
 */
export function plainText(content: string): string {
  const named: Record<string, string> = {
    amp: '&',
    apos: "'",
    gt: '>',
    lt: '<',
    nbsp: ' ',
    quot: '"',
  };
  const decoded = content
    .replace(/<\/p>|<br>/g, ' ')
    .replace(/<[^>]*>/g, '')
    .replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (entity, code: string) => {
      if (code[0] === '#') {
        const value =
          code[1] === 'x' || code[1] === 'X' ? parseInt(code.slice(2), 16) : +code.slice(1);
        return String.fromCodePoint(value);
      }
      return named[code] ?? entity;
    });
  return phpTrim(decoded);
}

/** `trim` de PHP : espace, \t, \n, \r, \0 et \x0B seulement (U+00A0 gardé). */
function phpTrim(text: string): string {
  const blank = new Set([' ', '\t', '\n', '\r', '\0', '\v']);
  let start = 0;
  let end = text.length;
  while (start < end && blank.has(text[start])) start++;
  while (end > start && blank.has(text[end - 1])) end--;
  return text.slice(start, end);
}

/**
 * Largeur au sens de mb_strwidth, majorée : tout caractère hors ASCII et Latin étendu compte 2
 * (CJK, emoji). Sert seulement à garantir que les contenus de test ne sont pas tronqués.
 */
function maxWidth(text: string): number {
  return Array.from(text).reduce(
    (width, char) => width + (char.codePointAt(0)! < 0x1100 ? 1 : 2),
    0,
  );
}

/** Message `card_comment` de board-service (texte brut de moins de 80 colonnes : aucune troncature). */
export function commentMessage(author: string, cardTitle: string, content: string): string {
  const plain = plainText(content);
  expect(maxWidth(plain), `contenu de test sous 80 colonnes : ${plain}`).toBeLessThan(80);
  return `${author} a commenté « ${cardTitle} » : ${plain}`;
}

// ---------- fiche carte ----------

export function composer(page: Page): Locator {
  return cardModal(page).locator('.composer');
}

/** Zone de saisie du compositeur (éditeur Tiptap, role="textbox"). */
export function composerBox(page: Page): Locator {
  return composer(page).getByRole('textbox');
}

/** Ouvre le compositeur replié (« Écrivez un commentaire… ») et attend l'éditeur. */
export async function openComposer(page: Page): Promise<Locator> {
  await composer(page).getByRole('button', { name: 'Écrivez un commentaire…' }).click();
  const box = composerBox(page);
  await expect(box).toBeVisible();
  await expect(box).toBeFocused();
  return box;
}

/** Commentaires affichés dans le fil, du plus récent au plus ancien. */
export function commentArticles(page: Page): Locator {
  return cardModal(page).locator('.feed article.comment');
}

export function commentArticle(page: Page, commentId: number): Locator {
  return cardModal(page).locator(`#comment-${commentId}`);
}

/** Bouton « Supprimer » d'un commentaire (pas celui des pièces jointes). */
export function deleteCommentButton(article: Locator): Locator {
  return article.locator('.c-actions').getByRole('button', { exact: true, name: 'Supprimer' });
}

/** Noms des pièces jointes affichés dans la fiche. */
export function attachmentNames(page: Page): Locator {
  return cardModal(page).locator('a.f-name');
}

/**
 * Action de l'interface qui déclenche une requête T4 : attend sa réponse, vérifie le statut et
 * le marqueur de board-service.
 */
export async function t4Action(
  page: Page,
  method: string,
  path: RegExp | string,
  status: number,
  action: () => Promise<unknown>,
): Promise<Response> {
  const pending = waitApi(page, method, path);
  await action();
  const response = await pending;
  expect(response.status(), `${method} ${new URL(response.url()).pathname}`).toBe(status);
  expectT4Upstream(response);
  return response;
}

/** Envoi du compositeur au clavier (⌘/Ctrl + Entrée), réponse T4 contrôlée. */
export function sendWithShortcut(page: Page, cardId: number, status = 201): Promise<Response> {
  return t4Action(page, 'POST', `/api/cards/${cardId}/comments`, status, () =>
    composerBox(page).press('ControlOrMeta+Enter'),
  );
}

/** Attend l'envoi d'un fichier par l'éditeur (POST /api/uploads, attachment-service). */
export async function editorUpload(page: Page, action: () => Promise<unknown>) {
  const pending = waitApi(page, 'POST', '/api/uploads');
  await action();
  const response = await pending;
  expect(response.status(), 'POST /api/uploads').toBe(201);
  expectAttachmentT2Backend(response);
  return (await response.json()) as StoredFileDto;
}

/** Colle une image PNG synthétique (dessinée par le navigateur) dans l'éditeur. */
export async function pasteImage(box: Locator, name: string): Promise<void> {
  await box.evaluate(async (element, fileName) => {
    const canvas = document.createElement('canvas');
    canvas.width = 64;
    canvas.height = 48;
    const context = canvas.getContext('2d')!;
    context.fillStyle = '#0ea5e9';
    context.fillRect(0, 0, 64, 48);
    const blob = await new Promise<Blob>((resolve) =>
      canvas.toBlob((b) => resolve(b!), 'image/png'),
    );
    const data = new DataTransfer();
    data.items.add(new File([blob], fileName, { type: 'image/png' }));
    element.dispatchEvent(
      new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: data }),
    );
  }, name);
}

/** Glisse un fichier texte sur l'éditeur (dragenter, dragover, drop au centre de la zone). */
export async function dropTextFile(box: Locator, name: string, text: string): Promise<void> {
  const page = box.page();
  const files = await page.evaluateHandle(
    ([fileName, body]) => {
      const data = new DataTransfer();
      data.items.add(new File([body], fileName, { type: 'text/plain' }));
      return data;
    },
    [name, text] as const,
  );
  const area = (await box.boundingBox())!;
  const at = { clientX: area.x + area.width / 2, clientY: area.y + area.height / 2 };
  for (const type of ['dragenter', 'dragover', 'drop']) {
    await box.dispatchEvent(type, { ...at, dataTransfer: files });
  }
  await files.dispose();
}
