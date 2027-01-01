// Données synthétiques du serveur factice : trois tableaux, dont un de 2 000 cartes, et leurs fichiers.
// REPERE : mot présent dans les cartes et les fichiers, recherché en clair dans la base du téléphone
// (SC-MOB-050).
import { deflateSync } from "node:zlib";

export const REPERE = "repere-en-clair-4217";

const { TASKORA_EMAIL: email = "", TASKORA_NAME: name = "" } = process.env;
const DATE = "2026-12-20T09:00:00+00:00";
const day = (offset) => new Date(Date.now() + offset * 86400_000).toISOString();

const me = { avatarColor: "#0f766e", email, id: 1, name };
const person = (id, fullName, avatarColor) => ({
  avatarColor,
  email: `personne-${id}@exemple.test`,
  id,
  name: fullName,
});
const dominique = person(2, "Dominique Roy", "#8b5cf6");
const andrea = person(3, "Andrea Lopez", "#f97316");
const member = (user, role) => ({ ...user, joinedAt: DATE, role });
const members = [
  member(me, "owner"),
  member(dominique, "admin"),
  member(andrea, "member"),
];

// --- Images PNG en dégradé, sans dépendance ---
const CRC = Array.from({ length: 256 }, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});
function chunk(type, data) {
  const body = Buffer.concat([Buffer.from(type), data]);
  const length = Buffer.alloc(4);
  length.writeUInt32BE(data.length);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(
    (body.reduce((c, b) => CRC[(c ^ b) & 255] ^ (c >>> 8), 0xffffffff) ^ -1) >>>
      0,
  );
  return Buffer.concat([length, body, crc]);
}
function png(width, height, from, to) {
  const rows = Buffer.alloc((width * 3 + 1) * height);
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const t = (x / width + y / height) / 2;
      for (let c = 0; c < 3; c++) {
        rows[y * (width * 3 + 1) + 1 + x * 3 + c] = Math.round(
          from[c] * (1 - t) + to[c] * t,
        );
      }
    }
  }
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8);
  return Buffer.concat([
    Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(rows)),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

const facade = png(640, 360, [14, 165, 233], [245, 158, 11]);
const mini = png(320, 180, [14, 165, 233], [245, 158, 11]);
const plan = png(320, 180, [34, 197, 94], [99, 102, 241]);
const pdf = Buffer.from(
  `%PDF-1.4\n% ${REPERE}\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n` +
    "2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n" +
    "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]>>endobj\n" +
    "trailer<</Root 1 0 R>>\n%%EOF\n",
);

/** Chemin public → contenu, ou redirection vers le stockage. */
export const publicFiles = new Map([
  ["/uploads/ab/facade.png", { bytes: facade, mime: "image/png" }],
  ["/uploads/ab/facade-mini.png", { bytes: mini, mime: "image/png" }],
  [
    "/uploads/ab/plan-mini.png",
    { location: "/stockage/plan-mini.png?signature=essai" },
  ],
  ["/stockage/plan-mini.png", { bytes: plan, mime: "image/png" }],
  ["/uploads/ab/devis.pdf", { bytes: pdf, mime: "application/pdf" }],
]);
export const attachmentContent = new Map([
  [1, { bytes: facade, mime: "image/png" }],
  [2, { bytes: pdf, mime: "application/pdf" }],
  [3, { bytes: plan, mime: "image/png" }],
]);
const attachment = (id, file, size, mime, url, thumbUrl) => ({
  commentId: null,
  createdAt: DATE,
  ext: file.split(".").pop(),
  id,
  image: mime.startsWith("image/"),
  mime,
  name: file,
  size,
  thumbUrl,
  uploader: dominique,
  url,
});

// --- Tableaux ---
const label = (id, title, color) => ({ color, id, name: title });
const list = (id, title, position, color = null) => ({
  archivedAt: null,
  cardCount: 0,
  cards: [],
  color,
  id,
  position,
  title,
});
const card = (id, listId, title, changes = {}) => {
  const { attachments = [], checklist = [], comments = [] } = changes;
  return {
    archivedAt: null,
    assignees: [],
    attachmentCount: attachments.length,
    attachments,
    checklist,
    checklistDone: checklist.filter((item) => item.done).length,
    checklistTotal: checklist.length,
    commentCount: comments.length,
    comments,
    completed: false,
    cover: null,
    coverAttachmentId: null,
    coverImage: null,
    createdAt: DATE,
    createdBy: me,
    customValues: {},
    description: null,
    dueDate: null,
    id,
    labelIds: [],
    listArchived: false,
    listId,
    listTitle: "",
    number: id % 10000,
    position: id,
    priority: "none",
    title,
    ...changes,
  };
};
const items = (...contents) =>
  contents.map(([content, done], position) => ({
    content,
    done,
    id: position + 1,
    position,
  }));
const comment = (id, author, content, offset) => ({
  author,
  content,
  createdAt: day(offset),
  id,
});

function board(id, title, background, changes, cards) {
  const lists = changes.lists.map((l) => ({
    ...l,
    cardCount: cards.filter((c) => c.listId === l.id).length,
  }));
  const complete = {
    background,
    cardCount: cards.length,
    createdAt: DATE,
    customFields: [],
    description: null,
    favorite: false,
    id,
    invitations: [],
    labels: [],
    listCount: lists.length,
    members,
    role: "owner",
    showCardNumbers: true,
    title,
    trelloFiles: 0,
    ...changes,
    lists,
  };
  const titles = new Map(lists.map((l) => [l.id, l.title]));
  return {
    board: complete,
    cards: cards.map((c) => ({ ...c, listTitle: titles.get(c.listId) })),
  };
}

const chantier = board(
  1,
  "Chantier Horizon",
  "ocean",
  {
    customFields: [
      {
        id: 1,
        name: "Lot",
        options: [],
        position: 0,
        showOnCard: true,
        type: "text",
      },
      {
        id: 2,
        name: "Phase",
        options: [{ color: "#0ea5e9", id: "exe", label: "Exécution" }],
        position: 1,
        showOnCard: true,
        type: "select",
      },
      {
        id: 3,
        name: "Dossier",
        options: [],
        position: 2,
        showOnCard: false,
        type: "url",
      },
    ],
    favorite: true,
    labels: [
      label(1, "Électricité", "#eab308"),
      label(2, "Gros œuvre", "#ef4444"),
      label(3, "Client", "#6366f1"),
    ],
    lists: [
      list(11, "À faire", 0, "#0ea5e9"),
      list(12, "En cours", 1, "#f97316"),
      list(13, "Terminé", 2, "#22c55e"),
    ],
  },
  [
    card(101, 11, "Poser le tableau électrique", {
      assignees: [me, dominique],
      attachments: [
        attachment(
          1,
          "facade.png",
          facade.length,
          "image/png",
          "/uploads/ab/facade.png",
          "/uploads/ab/facade-mini.png",
        ),
        attachment(
          2,
          "devis.pdf",
          pdf.length,
          "application/pdf",
          "/uploads/ab/devis.pdf",
          null,
        ),
      ],
      checklist: items(
        ["Commander le matériel", true],
        ["Couper le courant", false],
        ["Raccorder", false],
      ),
      comments: [
        comment(
          1,
          dominique,
          `<p>Passage vu avec l’architecte, <strong>mur porteur évité</strong>. ${REPERE}</p>`,
          -1,
        ),
        comment(
          2,
          andrea,
          '<p>Plans à jour sur <a href="https://exemple.test/plans">le site</a>.</p>',
          -2,
        ),
      ],
      coverAttachmentId: 1,
      coverImage: "/uploads/ab/facade-mini.png",
      customValues: { 1: "B12", 2: "exe", 3: "https://exemple.test/dossier" },
      description:
        '<h2>Objectif</h2><p>Remplacer l’ancien tableau <mark>avant la livraison</mark>.</p><ul><li>Trois rangées</li><li>Différentiels neufs</li></ul><p><img src="/uploads/ab/facade.png" alt="Façade nord"></p>',
      dueDate: day(1),
      labelIds: [1, 3],
      priority: "high",
    }),
    card(102, 11, "Choisir le carrelage de l’entrée", {
      assignees: [andrea],
      cover: "#8b5cf6",
      labelIds: [3],
    }),
    card(103, 11, "Relancer le fournisseur de menuiseries", {
      dueDate: day(-3),
      priority: "urgent",
    }),
    card(104, 12, "Couler la dalle du garage", {
      assignees: [dominique, andrea],
      attachments: [
        attachment(
          3,
          "plan.png",
          plan.length,
          "image/png",
          "/uploads/ab/plan-mini.png",
          "/uploads/ab/plan-mini.png",
        ),
      ],
      checklist: items(["Coffrage", true], ["Ferraillage", true]),
      labelIds: [2],
    }),
    card(105, 13, "Obtenir le permis de construire", {
      completed: true,
      dueDate: day(-20),
    }),
  ],
);

const grand = board(
  2,
  "Grand tableau",
  "forest",
  { lists: [list(21, "Toutes les cartes", 0), list(22, "Vide", 1)] },
  Array.from({ length: 2000 }, (_, i) =>
    card(
      20001 + i,
      21,
      `Tâche ${i + 1}${i % 7 === 0 ? " avec un titre plus long, sur plusieurs lignes" : ""}`,
      {
        number: i + 1,
      },
    ),
  ),
);

const reunions = board(
  3,
  "Réunions",
  "berry",
  { lists: [list(31, "Ordre du jour", 0)], showCardNumbers: false },
  [
    card(301, 31, "Point hebdomadaire", {
      description: "Note en **Markdown**, importée.",
    }),
  ],
);

export const snapshots = new Map(
  [chantier, grand, reunions].map((s) => [s.board.id, s]),
);
/** `GET /api/boards` : sans le détail des listes. */
export const boards = [reunions, grand, chantier].map(({ board: full }) => {
  const {
    customFields: _f,
    invitations: _i,
    labels: _l,
    lists: _s,
    trelloFiles: _t,
    ...summary
  } = full;
  return summary;
});
