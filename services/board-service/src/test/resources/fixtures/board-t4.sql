-- Jeu de données de la tranche T4 (commentaires, mentions, fichiers postés dans un commentaire) — données SYNTHÉTIQUES.
-- Chargé APRÈS board-reference.sql et board-t2.sql, par T4Fixture.load() (T4ApiTestBase), seulement par les tests de T4.
-- board-reference.sql, board-t2.sql et board-t3.sql ne sont pas modifiés (ordre de travail T4 §3).
-- Aucune donnée réelle : comptes @exemple.test, aucun mot de passe, aucune URL réelle ; contenus marqués t4-secret-.
--
-- Ids : plage 42000+ (jamais utilisée par T1, T2 ni T3). Utilisateurs 42001-42003, tableaux 42101-42103, membres
--   42111+, listes 42201+, cartes 42301+, commentaires 42401+, pièces jointes 42501+, fichiers Trello 42601+,
--   activités 42701+.
--
-- Utilisateurs ajoutés (noms préfixes l'un de l'autre et non ASCII, SC-COMMENT-003) : 42001 « Dan », 42002
--   « Dan Martin », 42003 « Élodie Ñúñez ».
-- Tableau 42101 : Alice (1) owner, Bruno (2) admin, Carla (3) member, Marc (4) member, Dan, Dan Martin, Élodie members ;
--   Nadia (5) non-membre. Tableau 42102 (B) : Ève (7) owner, Dora (6) member. Tableau 42103 : dans la corbeille (Alice
--   owner, Carla member).
--
-- Cartes du tableau 42101 (liste 42201, positions 0 à 4 contiguës ; card_seq = 8 = plus grand numéro) :
--   42301 « Carte T4 « été » » créée par Bruno, assignée à Carla et Marc (notifications) ;
--   42302 créateur NULL, sans assigné ; 42303 créée par Alice, sans assigné ; 42304 archivée (commentable) ;
--   42305 dans la corbeille ; 42306 d'une liste dans la corbeille (42202) ; 42309 commentaires hérités écrits par
--   Symfony (HTML, texte, Markdown, auteur externe Trello) et pièces jointes de commentaire (dont la couverture) ;
--   42310 carte vierge (écritures des tests). 42307 : tableau B. 42308 : tableau dans la corbeille.
--
-- Clés de stockage (Uploads::KEY_PATTERN) : 2026/12/<32 hexadécimaux>[/<nom> | .png].
--   42503 « connu.pdf » : clé CONNUE sur une autre carte (clé connue = n'importe où dans attachment) ;
--   42504 « Rapport.pdf » : clé connue dont une variante ne diffère que par la casse (collation utf8mb4_unicode_ci).
--
-- Invariants : verify V1 à V8 inchangés par ce jeu (positions contiguës, card_seq = plus grand numéro).

INSERT INTO `user` (id, email, name, password, avatar_color, roles, created_at) VALUES
  (42001, 'dan@exemple.test', 'Dan', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.042001', '#64748b', '[]', '2026-11-01 09:00:00'),
  (42002, 'dan.martin@exemple.test', 'Dan Martin', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.042002', '#84cc16', '[]', '2026-11-01 09:00:00'),
  (42003, 'elodie@exemple.test', 'Élodie Ñúñez', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.042003', '#d946ef', '[]', '2026-11-01 09:00:00');

INSERT INTO board (id, title, description, background, created_at, owner_id, card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES
  (42101, 'Tableau T4 « Commentaires »', 'Données de la tranche T4', 'ocean', '2026-12-01 09:00:00', 1, 8, 1, NULL, NULL),
  (42102, 'Tableau T4 B', NULL, 'forest', '2026-12-01 09:00:00', 7, 1, 1, NULL, NULL),
  (42103, 'Tableau T4 corbeille', NULL, 'sand', '2026-12-01 09:00:00', 1, 1, 1, '2026-12-05 09:00:00', 1);

INSERT INTO board_member (id, role, favorite, joined_at, board_id, user_id) VALUES
  (42111, 'owner', 0, '2026-12-01 09:00:00', 42101, 1),
  (42112, 'admin', 0, '2026-12-01 09:05:00', 42101, 2),
  (42113, 'member', 0, '2026-12-01 09:10:00', 42101, 3),
  (42114, 'member', 0, '2026-12-01 09:15:00', 42101, 4),
  (42115, 'member', 0, '2026-12-01 09:20:00', 42101, 42001),
  (42116, 'member', 0, '2026-12-01 09:25:00', 42101, 42002),
  (42117, 'member', 0, '2026-12-01 09:30:00', 42101, 42003),
  (42118, 'owner', 0, '2026-12-01 09:00:00', 42102, 7),
  (42119, 'member', 0, '2026-12-01 09:05:00', 42102, 6),
  (42120, 'owner', 0, '2026-12-01 09:00:00', 42103, 1),
  (42121, 'member', 0, '2026-12-01 09:05:00', 42103, 3);

INSERT INTO board_list (id, title, position, color, board_id, archived_at, deleted_at, deleted_by_id) VALUES
  (42201, 'T4 ouverte', 0, NULL, 42101, NULL, NULL, NULL),
  (42202, 'T4 dans la corbeille', 1, NULL, 42101, NULL, '2026-12-05 08:00:00', 1),
  (42203, 'T4 B', 0, NULL, 42102, NULL, NULL, NULL),
  (42204, 'T4 tableau supprimé', 0, NULL, 42103, NULL, NULL, NULL);

INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (42301, 'Carte T4 « été »', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 2, 1, 42101, NULL, NULL, NULL, NULL),
  (42302, 'T4 sans créateur', NULL, 1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, NULL, 2, 42101, NULL, NULL, NULL, NULL),
  (42303, 'T4 créée par Alice', NULL, 2, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 1, 3, 42101, NULL, NULL, NULL, NULL),
  (42304, 'T4 archivée', NULL, -1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 1, 4, 42101, NULL, '2026-12-04 08:00:00', NULL, NULL),
  (42305, 'T4 dans la corbeille', NULL, -1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 1, 5, 42101, NULL, NULL, '2026-12-05 09:00:00', 1),
  (42309, 'T4 commentaires hérités', NULL, 3, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 1, 6, 42101, NULL, NULL, NULL, NULL),
  (42310, 'T4 vierge', NULL, 4, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42201, 1, 7, 42101, NULL, NULL, NULL, NULL),
  (42306, 'T4 de liste supprimée', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42202, 1, 8, 42101, NULL, NULL, NULL, NULL),
  (42307, 'T4 B carte', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42203, 7, 1, 42102, NULL, NULL, NULL, NULL),
  (42308, 'T4 carte du tableau supprimé', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 42204, 1, 1, 42103, NULL, NULL, NULL, NULL);

INSERT INTO card_assignee (card_id, user_id) VALUES (42301, 3), (42301, 4);

-- Commentaires écrits par Symfony (heure de Paris).
INSERT INTO comment (id, content, created_at, card_id, author_id, external_author) VALUES
  (42401, '<p>t4-secret-ancien commentaire de Carla</p>', '2026-12-02 10:00:00', 42301, 3, NULL),
  (42402, 't4-secret-texte hérité sans HTML', '2026-12-02 10:01:00', 42309, 4, NULL),
  (42403, '**t4-secret-markdown** hérité\n- point', '2026-12-02 10:02:00', 42309, 1, NULL),
  (42404, '<p>t4-secret-importé de Trello</p>', '2026-07-14 09:15:00', 42309, 1, 'Trello Bob'),
  (42405, '<p>t4-secret-fichiers <img src="/uploads/2026/12/42a0000000000000000000000000c501.png" alt="photo.png"><a href="/uploads/2026/12/42a0000000000000000000000000c502/plan.pdf">📎 plan.pdf</a></p>', '2026-12-02 10:04:00', 42309, 3, NULL),
  (42406, '<p>t4-secret-sur une carte archivée</p>', '2026-12-02 10:05:00', 42304, 2, NULL),
  (42407, '<p>t4-secret-carte dans la corbeille</p>', '2026-12-02 10:06:00', 42305, 3, NULL),
  (42408, '<p>t4-secret-liste dans la corbeille</p>', '2026-12-02 10:07:00', 42306, 3, NULL),
  (42409, '<p>t4-secret-tableau B</p>', '2026-12-02 10:08:00', 42307, 7, NULL),
  (42410, '<p>t4-secret-tableau dans la corbeille</p>', '2026-12-02 10:09:00', 42308, 3, NULL),
  (42411, '<p>t4-secret-commentaire de Dan</p>', '2026-12-02 10:10:00', 42301, 42001, NULL);

INSERT INTO attachment (id, name, storage_key, mime_type, size, created_at, card_id, uploader_id, comment_id, thumb_key, preview_key) VALUES
  (42501, 'photo.png', '2026/12/42a0000000000000000000000000c501.png', 'image/png', 4096, '2026-12-02 10:04:00', 42309, 3, 42405, NULL, NULL),
  (42502, 'plan.pdf', '2026/12/42a0000000000000000000000000c502/plan.pdf', 'application/pdf', 2048, '2026-12-02 10:04:00', 42309, 3, 42405, NULL, NULL),
  (42503, 'connu.pdf', '2026/12/42a0000000000000000000000000c503/connu.pdf', 'application/pdf', 1000, '2026-12-01 11:00:00', 42309, 1, NULL, NULL, NULL),
  (42504, 'Rapport.pdf', '2026/12/42a0000000000000000000000000c504/Rapport.pdf', 'application/pdf', 1000, '2026-12-01 11:00:00', 42309, 1, NULL, NULL, NULL);

-- Couverture de 42309 = image du commentaire 42405 (cascade card.cover_attachment_id → NULL à la suppression).
UPDATE card SET cover_attachment_id = 42501 WHERE id = 42309;

-- Fichier Trello lié à la pièce jointe 42502 (cascade trello_import_file.attachment_id → NULL).
INSERT INTO trello_import_file (id, trello_id, url, name, bytes, `date`, cover, status, error, board_id, card_id, uploader_id, attachment_id) VALUES
  (42601, 'trello-t4-0001', 'https://trello.exemple.test/plan.pdf', 'plan.pdf', 2048, '2026-07-14 09:15:00', 0, 'done', NULL, 42101, 42309, 1, 42502);

-- Activités de pièces jointes écrites par Symfony (octets de Doctrine : non-ASCII en \u00XX, / en \/).
INSERT INTO activity (id, external_actor, type, data, created_at, card_id, actor_id) VALUES
  (42701, NULL, 'attachment', '{"name":"photo.png"}', '2026-12-02 10:04:00', 42309, 3),
  (42702, NULL, 'attachment', '{"name":"plan.pdf"}', '2026-12-02 10:04:00', 42309, 3);
