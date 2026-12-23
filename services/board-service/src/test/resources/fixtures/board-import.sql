-- Jeu de l'import Trello (T1 d'import) : comptes et voisins de l'oracle PHP
-- (import-service/src/test/resources/php-oracle/t0-cases.json). Données SYNTHÉTIQUES uniquement.
-- 1 Alice importe ; 2, 3, 4, 7 partagent « Équipe » ; 6 ne partage qu'un tableau dans la corbeille (EI9) ;
-- 5 (Zoë) ne partage rien avec Alice.
INSERT INTO `user` (id, email, name, password, avatar_color, roles, created_at) VALUES
  (1, 'alice@exemple.test', 'Alice Martin', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000001', '#6366f1', '[]', '2026-01-10 09:00:00'),
  (2, 'elodie@exemple.test', 'Élodie Durand', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000002', '#ef4444', '[]', '2026-01-11 09:00:00'),
  (3, 'bob3@exemple.test', 'Bob Lemoine', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000003', '#14b8a6', '[]', '2026-01-12 09:00:00'),
  (4, 'bob4@exemple.test', 'Bob Lemoine', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000004', '#f97316', '[]', '2026-01-13 09:00:00'),
  (5, 'zoe@exemple.test', 'Zoë Nobody', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000005', '#ec4899', '[]', '2026-01-14 09:00:00'),
  (6, 'chloe@exemple.test', 'Chloé Trash', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000006', '#eab308', '[]', '2026-01-15 09:00:00'),
  (7, 'orsted@exemple.test', 'Ørsted Strasse', '$2y$13$factice.hash.de.test.aucun.mot.de.passe.reel.000007', '#0ea5e9', '[]', '2026-01-16 09:00:00');

INSERT INTO board (id, title, description, background, created_at, owner_id, card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES
  (101, 'Équipe', NULL, 'ocean', '2026-07-14 09:15:00', 1, 0, 1, NULL, NULL),
  (102, 'Corbeille', NULL, 'ocean', '2026-07-14 09:15:00', 1, 0, 1, '2026-11-25 09:30:00', 1),
  (103, 'Autre', NULL, 'ocean', '2026-07-14 09:15:00', 5, 0, 1, NULL, NULL);

INSERT INTO board_member (id, role, favorite, joined_at, board_id, user_id) VALUES
  (1001, 'owner', 0, '2026-07-14 09:15:00', 101, 1),
  (1002, 'member', 0, '2026-07-14 09:15:00', 101, 2),
  (1003, 'member', 0, '2026-07-14 09:15:00', 101, 3),
  (1004, 'member', 0, '2026-07-14 09:15:00', 101, 4),
  (1005, 'member', 0, '2026-07-14 09:15:00', 101, 7),
  (1006, 'owner', 0, '2026-07-14 09:15:00', 102, 1),
  (1007, 'member', 0, '2026-07-14 09:15:00', 102, 6),
  (1008, 'owner', 0, '2026-07-14 09:15:00', 103, 5);
