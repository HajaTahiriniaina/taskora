-- Jeu de données de la tranche T5 (suppression définitive, purge planifiée) — données SYNTHÉTIQUES.
-- Chargé APRÈS board-reference.sql par T5Fixture.load() (T5ApiTestBase), seulement par les tests de T5.
-- Aucune donnée réelle : comptes du jeu de référence, clés de stockage synthétiques, contenus marqués t5-secret-.
--
-- Ids : plage 52000+ (jamais utilisée par T1 à T4).
--
-- Tableau 52101 : Alice (1) owner, Bruno (2) admin, Carla (3) member, Marc (4) member ; Nadia (5) non-membre.
-- Tableau 52102 (B) : Ève (7) owner, Dora (6) member.
-- Tableau 52103 : dans la corbeille (Alice owner, Bruno admin, Carla et Marc members), contenu vivant (liste 52204, cartes
--   52308 vivante et 52309 elle-même dans la corbeille).
-- Tableau 52104 : dans la corbeille (Alice owner), contient une liste dans la corbeille (52205) et une carte dans la
--   corbeille (52310), pour une purge de tableau qui emporte des éléments déjà dans la corbeille (E30).
--
-- Listes du tableau 52101 : 52201 ouverte ; 52202 dans la corbeille (contient 52305 vivante, 52306 archivée, 52307
--   individuellement dans la corbeille : une purge de liste emporte les trois, E30).
-- Cartes du tableau 52101, liste 52201 : 52301 dans la corbeille (pièces jointes, commentaire, liste de tâches, étiquette,
--   champ personnalisé, assigné, activité, notification, couverture) ; 52302 vivante (jamais purgée) ; 52303 dans la
--   corbeille sans aucune pièce jointe (aucun message de stockage) ; 52311 dans la corbeille, pièces jointes aux clés
--   « vides » seulement ('' et '0' exclues).
-- Tableau B : liste 52203, carte 52304 dans la corbeille (IDOR entre tableaux).
--
-- Clés de stockage : 2026/12/<32 hexadécimaux>[.png | /<nom>] ; 52501 et 52503 partagent la même miniature (V-ATT2)
--   (déduplication).

INSERT INTO board (id, title, description, background, created_at, owner_id, card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES
  (52101, 'Tableau T5 « Corbeille »', 'Données de la tranche T5', 'ocean', '2026-11-01 09:00:00', 1, 11, 1, NULL, NULL),
  (52102, 'Tableau T5 B', NULL, 'forest', '2026-11-01 09:00:00', 7, 1, 1, NULL, NULL),
  (52103, 'Tableau T5 corbeille', NULL, 'sand', '2026-11-01 09:00:00', 1, 2, 1, '2026-11-20 09:00:00', 1),
  (52104, 'Tableau T5 corbeille 2', NULL, 'sand', '2026-11-01 09:00:00', 1, 1, 1, '2026-11-20 09:00:00', 1);

INSERT INTO board_member (id, role, favorite, joined_at, board_id, user_id) VALUES
  (52111, 'owner', 0, '2026-11-01 09:00:00', 52101, 1),
  (52112, 'admin', 0, '2026-11-01 09:05:00', 52101, 2),
  (52113, 'member', 0, '2026-11-01 09:10:00', 52101, 3),
  (52114, 'member', 0, '2026-11-01 09:15:00', 52101, 4),
  (52115, 'owner', 0, '2026-11-01 09:00:00', 52102, 7),
  (52116, 'member', 0, '2026-11-01 09:05:00', 52102, 6),
  (52117, 'owner', 0, '2026-11-01 09:00:00', 52103, 1),
  (52118, 'admin', 0, '2026-11-01 09:05:00', 52103, 2),
  (52119, 'member', 0, '2026-11-01 09:10:00', 52103, 3),
  (52121, 'member', 0, '2026-11-01 09:15:00', 52103, 4),
  (52120, 'owner', 0, '2026-11-01 09:00:00', 52104, 1);

INSERT INTO board_list (id, title, position, color, board_id, archived_at, deleted_at, deleted_by_id) VALUES
  (52201, 'T5 ouverte', 0, NULL, 52101, NULL, NULL, NULL),
  (52202, 'T5 dans la corbeille', 1, NULL, 52101, NULL, '2026-11-20 08:00:00', 1),
  (52203, 'T5 B', 0, NULL, 52102, NULL, NULL, NULL),
  (52204, 'T5 tableau supprimé', 0, NULL, 52103, NULL, NULL, NULL),
  (52205, 'T5 tableau supprimé 2, liste dans la corbeille', 0, NULL, 52104, NULL, '2026-11-20 08:30:00', 1);

INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (52301, 'Carte T5 « supprimable »', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52201, 2, 1, 52101, NULL, NULL, '2026-11-20 09:00:00', 1),
  (52302, 'T5 vivante', NULL, 1, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52201, 2, 2, 52101, NULL, NULL, NULL, NULL),
  (52303, 'T5 sans pièce jointe', NULL, 2, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52201, 2, 3, 52101, NULL, NULL, '2026-11-20 09:00:00', 1),
  (52304, 'T5 tableau B', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52203, 7, 1, 52102, NULL, NULL, '2026-11-20 09:00:00', 7),
  (52305, 'T5 vivante dans une liste dans la corbeille', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52202, 2, 4, 52101, NULL, NULL, NULL, NULL),
  (52306, 'T5 archivée dans une liste dans la corbeille', NULL, 1, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52202, 2, 5, 52101, NULL, '2026-11-10 09:00:00', NULL, NULL),
  (52307, 'T5 dans la corbeille dans une liste dans la corbeille', NULL, 2, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52202, 2, 6, 52101, NULL, NULL, '2026-11-20 09:00:00', 1),
  (52308, 'T5 vivante dans un tableau dans la corbeille', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52204, 1, 1, 52103, NULL, NULL, NULL, NULL),
  (52309, 'T5 dans la corbeille dans un tableau dans la corbeille', NULL, 1, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52204, 1, 2, 52103, NULL, NULL, '2026-11-19 09:00:00', 1),
  (52310, 'T5 tableau supprimé 2', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52205, 1, 1, 52104, NULL, NULL, '2026-11-19 09:00:00', 1),
  (52311, 'T5 clés vides', NULL, 3, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 52201, 2, 7, 52101, NULL, NULL, '2026-11-20 09:00:00', 1);

INSERT INTO attachment (id, name, storage_key, mime_type, size, created_at, card_id, uploader_id, comment_id, thumb_key, preview_key) VALUES
  (52501, 'photo.png', '2026/12/52a00000000000000000000000000001.png', 'image/png', 4096, '2026-11-02 10:04:00', 52301, 3, NULL, '2026/12/52a00000000000000000000000000002.png', '2026/12/52a00000000000000000000000000003.png'),
  (52503, 'photo-bis.png', '2026/12/52a0000000000000000000000000000b.png', 'image/png', 4096, '2026-11-02 10:05:00', 52301, 3, NULL, '2026/12/52a00000000000000000000000000002.png', ''),
  (52504, 'live.pdf', '2026/12/52a00000000000000000000000000008/live.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52302, 1, NULL, NULL, NULL),
  (52505, 'a.pdf', '2026/12/52a00000000000000000000000000005/a.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52305, 1, NULL, NULL, NULL),
  (52506, 'c.pdf', '2026/12/52a00000000000000000000000000007/c.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52306, 1, NULL, NULL, NULL),
  (52507, 'b.pdf', '2026/12/52a00000000000000000000000000006/b.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52307, 1, NULL, NULL, NULL),
  (52508, 'tableau-b.png', '2026/12/52a00000000000000000000000000009.png', 'image/png', 1000, '2026-11-02 10:00:00', 52304, 7, NULL, NULL, NULL),
  (52509, 'tableau-supprime.pdf', '2026/12/52a00000000000000000000000000010/t.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52308, 1, NULL, NULL, NULL),
  (52510, 'tableau-supprime-2.pdf', '2026/12/52a00000000000000000000000000011/t.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52309, 1, NULL, NULL, NULL),
  (52511, 'liste-tableau.pdf', '2026/12/52a00000000000000000000000000012/t.pdf', 'application/pdf', 1000, '2026-11-02 10:00:00', 52310, 1, NULL, NULL, NULL),
  (52512, 'vide.bin', '0', 'application/octet-stream', 1, '2026-11-02 10:00:00', 52311, 1, NULL, '', '0');

INSERT INTO comment (id, content, created_at, card_id, author_id, external_author) VALUES
  (52401, '<p>t5-secret-commentaire</p>', '2026-11-02 10:03:00', 52301, 3, NULL);

INSERT INTO attachment (id, name, storage_key, mime_type, size, created_at, card_id, uploader_id, comment_id, thumb_key, preview_key) VALUES
  (52502, 'plan.pdf', '2026/12/52a00000000000000000000000000004/plan.pdf', 'application/pdf', 2048, '2026-11-02 10:04:00', 52301, 3, 52401, NULL, NULL);

UPDATE card SET cover_attachment_id = 52501 WHERE id = 52301;

INSERT INTO checklist_item (id, content, done, position, card_id) VALUES
  (52601, 't5-secret-tâche', 0, 0, 52301);

INSERT INTO label (id, name, color, board_id) VALUES
  (52701, 'T5 étiquette', '#22c55e', 52101);
INSERT INTO card_label (card_id, label_id) VALUES (52301, 52701), (52302, 52701);

INSERT INTO custom_field (id, name, type, options, show_on_card, position, board_id) VALUES
  (52801, 'T5 champ', 'text', '[]', 0, 0, 52101);
INSERT INTO custom_field_value (id, value, card_id, field_id) VALUES
  (52901, '"t5-secret-valeur"', 52301, 52801);

INSERT INTO card_assignee (card_id, user_id) VALUES (52301, 3);

INSERT INTO activity (id, external_actor, type, data, created_at, card_id, actor_id) VALUES
  (52951, NULL, 'comment', '{"preview":"t5"}', '2026-11-02 10:03:00', 52301, 3),
  (52952, NULL, 'comment', '{"preview":"t5 vivante"}', '2026-11-02 10:03:00', 52302, 3);

INSERT INTO notification (id, type, message, is_read, created_at, recipient_id, actor_id, board_id, card_id) VALUES
  (52961, 'assigned', 't5-secret-notification', 0, '2026-11-02 10:03:00', 3, 2, 52101, 52301),
  (52962, 'assigned', 't5-secret-vivante', 0, '2026-11-02 10:03:00', 3, 2, 52101, 52302);
