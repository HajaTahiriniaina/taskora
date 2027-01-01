// Tableaux et cartes de test, au format de GET /api/boards, /api/boards/{id} et /api/cards/{id}.
import { Attachment, Board, BoardSummary, CardDetail, Member } from '@taskora/core/models';

import { Snapshot } from '../src/app/core/local-store';
import { USER } from './fakes';

const DATE = '2026-12-20T09:00:00+00:00';

export const MEMBER: Member = { ...USER, joinedAt: DATE, role: 'owner' };

export function summary(id: number, changes: Partial<BoardSummary> = {}): BoardSummary {
  return {
    background: 'ocean',
    cardCount: 2,
    createdAt: DATE,
    description: null,
    favorite: false,
    id,
    listCount: 2,
    members: [MEMBER],
    role: 'owner',
    showCardNumbers: true,
    title: `Tableau ${id}`,
    ...changes,
  };
}

/** Deux listes (id × 10 + 1 et + 2), une étiquette et un champ. */
export function board(id: number, changes: Partial<Board> = {}): Board {
  const list = (n: number, title: string) => ({
    cardCount: 1,
    cards: [],
    color: null,
    id: id * 10 + n,
    position: n,
    title,
  });
  return {
    ...summary(id),
    customFields: [
      { id: 7, name: 'Lot', options: [], position: 0, showOnCard: true, type: 'text' },
      {
        id: 8,
        name: 'Phase',
        options: [{ color: '#22c55e', id: 'p1', label: 'Étude' }],
        position: 1,
        showOnCard: false,
        type: 'select',
      },
    ],
    invitations: [],
    labels: [{ color: '#ef4444', id: 5, name: 'Électricité' }],
    lists: [list(1, 'À faire'), list(2, 'Terminé')],
    trelloFiles: 0,
    ...changes,
  };
}

export function card(id: number, listId: number, changes: Partial<CardDetail> = {}): CardDetail {
  return {
    archivedAt: null,
    assignees: [],
    attachmentCount: 0,
    attachments: [],
    checklist: [],
    checklistDone: 0,
    checklistTotal: 0,
    commentCount: 0,
    comments: [],
    completed: false,
    cover: null,
    coverAttachmentId: null,
    coverImage: null,
    createdAt: DATE,
    createdBy: USER,
    customValues: {},
    description: null,
    dueDate: null,
    id,
    labelIds: [],
    listArchived: false,
    listId,
    listTitle: 'À faire',
    number: id,
    position: 0,
    priority: 'none',
    title: `Carte ${id}`,
    ...changes,
  };
}

export function attachment(id: number, changes: Partial<Attachment> = {}): Attachment {
  return {
    commentId: null,
    createdAt: DATE,
    ext: 'pdf',
    id,
    image: false,
    mime: 'application/pdf',
    name: `devis-${id}.pdf`,
    size: 1200,
    thumbUrl: null,
    uploader: USER,
    url: `/uploads/cle-${id}.pdf`,
    ...changes,
  };
}

/** Un tableau et une carte par liste. */
export function snapshot(id: number, cards?: CardDetail[], changes: Partial<Board> = {}): Snapshot {
  return {
    board: board(id, changes),
    cards: cards ?? [card(id * 100 + 1, id * 10 + 1), card(id * 100 + 2, id * 10 + 2)],
  };
}
