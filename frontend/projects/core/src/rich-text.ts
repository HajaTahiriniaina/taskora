import DOMPurify from 'dompurify';
import { marked } from 'marked';

/** True when the stored text was produced by the rich editor (HTML) rather than legacy text / Markdown. */
export function isHtml(value: string): boolean {
  return /^\s*<(p|h[1-6]|ul|ol|blockquote|pre|div|hr|img|span|strong|em|a|br)[\s>/]/i.test(value);
}

/** Legacy plain text and Markdown (e.g. Trello imports) → HTML. */
export function toHtml(value: null | string | undefined): string {
  const v = (value ?? '').trim();
  if (!v) return '';
  return isHtml(v) ? v : (marked.parse(v, { async: false, gfm: true, breaks: true }) as string);
}

// Same allow list as RichText.java (board-service)
const COLOR = String.raw`(?:#[0-9a-f]{3,8}|rgba?\([\d\s,.%]+\)|var\(--[a-z0-9-]+\)|[a-z]+)`;
const COLOR_DECLARATION = new RegExp(
  String.raw`^\s*(color|background-color)\s*:\s*(${COLOR})\s*$`,
  'i',
);
const ALIGN_DECLARATION = /^\s*(text-align)\s*:\s*(left|right|center|justify)\s*$/i;
const COLOR_VALUE = new RegExp(String.raw`^\s*${COLOR}\s*$`, 'i');

function keptDeclarations(style: string): string {
  return style
    .split(';')
    .map((d) => COLOR_DECLARATION.exec(d) ?? ALIGN_DECLARATION.exec(d))
    .filter((m) => m !== null)
    .map((m) => `${m[1].toLowerCase()}: ${m[2]}`)
    .join('; ');
}

/** Address shown for a file link; set for the duration of one renderRich() call. */
let resolveUrl: ((url: string) => string) | null = null;

// Dedicated instance: these hooks must not apply to the e-mails of the file viewer
const purifier = DOMPurify(window);
purifier.addHook('afterSanitizeAttributes', (node) => {
  const style = node.getAttribute('style');
  if (style !== null) {
    const kept = keptDeclarations(style);
    if (kept) node.setAttribute('style', kept);
    else node.removeAttribute('style');
  }
  // The Highlight extension of the editor copies data-color into style
  const color = node.getAttribute('data-color');
  if (color !== null && !COLOR_VALUE.test(color)) node.removeAttribute('data-color');
  if (node.tagName === 'A') {
    node.setAttribute('target', '_blank');
    node.setAttribute('rel', 'noopener noreferrer');
  }
  if (resolveUrl) {
    for (const name of ['href', 'src']) {
      const url = node.getAttribute(name);
      if (url !== null) node.setAttribute(name, resolveUrl(url));
    }
  }
  // The only inputs in rich text are task-list checkboxes: force the type (DOMPurify drops it) and make them read-only
  if (node.tagName === 'INPUT') {
    node.setAttribute('type', 'checkbox');
    node.setAttribute('disabled', '');
    if (node.closest('li[data-checked="true"]')) node.setAttribute('checked', '');
  }
});

const DISPLAY_URL = /^(?:https?:|mailto:|\/(?!\/))/i;
// Editor: also every URL without a scheme (UrlRules.java), or saving would lose it
const EDITOR_URL = /^(?:(?:https?|mailto):|(?![a-z][a-z0-9+.-]*:))/i;

/** Anything rendered with innerHTML goes through here (stored data is untrusted). */
export function sanitizeHtml(html: string, allowedUrl = DISPLAY_URL): string {
  return purifier.sanitize(html, {
    USE_PROFILES: { html: true },
    FORBID_TAGS: [
      'style',
      'form',
      'iframe',
      'object',
      'embed',
      'button',
      'textarea',
      'select',
      'svg',
      'math',
    ],
    FORBID_ATTR: ['srcset', 'formaction', 'background'],
    ADD_ATTR: ['type', 'checked'],
    // Not URLs (kept by the server): without this, ALLOWED_URI_REGEXP drops them and the editor loses them
    ADD_URI_SAFE_ATTR: ['start', 'width', 'height'],
    ALLOWED_URI_REGEXP: allowedUrl,
  });
}

/**
 * Rich text ready for innerHTML. `fileUrl` (mobile: PublicUrls.file) rewrites the addresses of links
 * and images, once sanitized; without it (web) they stay relative.
 */
export function renderRich(
  value: null | string | undefined,
  fileUrl: ((url: string) => string) | null = null,
): string {
  resolveUrl = fileUrl;
  try {
    return sanitizeHtml(toHtml(value));
  } finally {
    resolveUrl = null;
  }
}

/** Content loaded into the rich editor: keeps every URL the server keeps. */
export function editorContent(value: null | string | undefined): string {
  return sanitizeHtml(toHtml(value), EDITOR_URL);
}
