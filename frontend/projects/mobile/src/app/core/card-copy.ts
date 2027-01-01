import { formatFieldValue } from '@taskora/core/card-format';
import { Board, CardDetail } from '@taskora/core/models';
import { effectiveKeyword } from '@taskora/core/search-keyword';

import { MAX_IMAGE } from './file-store';
import { CardFace } from './local-store';

/** Texte comparé sans casse ni accent, comme la recherche du serveur. */
export function searchable(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/[’ʼ]/g, "'")
    .replace(/\s+/g, ' ');
}

/** Mot-clé d'une recherche locale ; vide : pas de filtre. */
export function searchKeyword(typed: string): string {
  return searchable(effectiveKeyword(typed)).trim();
}

/**
 * Ce que la recherche du serveur regarde (CardFilterSql) : titre, description, étiquettes, membres et
 * champs personnalisés.
 */
export function searchText(card: CardDetail, board: Board): string {
  const labels = board.labels.filter((label) => card.labelIds.includes(label.id));
  const fields = board.customFields.map((field) => {
    const value = card.customValues[field.id];
    return field.type === 'select'
      ? (formatFieldValue(field, value)?.text ?? '')
      : ['number', 'string'].includes(typeof value)
        ? String(value)
        : '';
  });
  return searchable(
    [
      card.title,
      plainText(card.description ?? ''),
      ...labels.map((label) => label.name),
      ...card.assignees.flatMap((user) => [user.name, user.email]),
      ...fields,
    ].join('\n'),
  );
}

export function cardFace(card: CardDetail): CardFace {
  const {
    attachments: _attachments,
    checklist: _checklist,
    comments: _comments,
    description,
    ...face
  } = card;
  return { ...face, hasDescription: !!description?.trim() };
}

/**
 * Adresses `/uploads/…` des images qu'une carte affiche, sans doublon. Un original sans miniature n'en
 * fait partie que s'il est assez petit pour être téléchargé de lui-même.
 */
export function cardImages(card: CardDetail): string[] {
  const images = card.attachments.filter((a) => a.image);
  const heavy = new Set(images.filter((a) => a.size > MAX_IMAGE).map((a) => a.url));
  const sources = [card.coverImage, ...images.map((a) => a.thumbUrl ?? a.url)];
  return [...new Set(sources)].filter(
    (url): url is string => !!url?.startsWith('/uploads/') && !heavy.has(url),
  );
}

/** Texte sans balises : ne sert qu'à la recherche, jamais affiché. */
function plainText(html: string): string {
  const separated = html.replace(/<(?=\/?(?:p|div|li|br|h[1-6]|t[dhr]|pre|hr)\b)/gi, ' <');
  return new DOMParser().parseFromString(separated, 'text/html').body.textContent;
}
