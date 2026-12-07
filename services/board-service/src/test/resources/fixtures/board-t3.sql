-- Jeu de données de la tranche T3 (étiquettes, champs personnalisés et leurs valeurs, checklists) — données SYNTHÉTIQUES.
-- Chargé APRÈS board-reference.sql et board-t2.sql, par T3Fixture.load() (T3ApiTestBase), seulement par les tests de T3.
-- board-reference.sql et board-t2.sql ne sont pas modifiés (ordre de travail T3 §3).
-- Aucune donnée réelle : comptes du jeu de référence (@exemple.test), aucun mot de passe, aucune URL réelle.
--
-- Ids : plage 41000+ (jamais utilisée par T1 ni T2). Tableaux 41001-41003, membres 41101+, listes 41201+, cartes 41301+,
--   étiquettes 41401+, champs 41501+, valeurs 41601+, checklist 41701+.
--
-- Rôles du tableau 41001 : Alice (1) owner, Bruno (2) admin, Carla (3) member, Marc (4) member ; Nadia (5) non-membre.
-- Tableau 41002 (B) : Ève (7) owner, Dora (6) member ; Alice n'y est pas.
-- Tableau 41003 : dans la corbeille (Alice owner, Carla member).
--
-- Encodage (R5, Doctrine : json_encode + JSON_PRESERVE_ZERO_FRACTION) : les valeurs héritées sont écrites comme Symfony
--   les écrit (octets de l'oracle php-oracle/t3-values.json). Dans ce fichier SQL l'antislash est doublé (\\u00e9, \\/)
--   pour que la colonne contienne é et \/ comme chez Symfony.
--
-- Invariants : verify V1 à V8 inchangés par ce jeu (positions de cartes contiguës, card_seq = plus grand numéro).
--   Positions de checklist et de champs en doublon voulues (héritage E25, V9 non retenu : B-ADR-15 point 12).

-- ---------------------------------------------------------------------------------------------- tableaux
INSERT INTO board (id, title, description, background, created_at, owner_id, card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES
  (41001, 'Tableau T3 Alice', 'Données de la tranche T3', 'ocean', '2026-12-01 09:00:00', 1, 17, 1, NULL, NULL),
  (41002, 'Tableau T3 B', NULL, 'forest', '2026-12-01 09:00:00', 7, 1, 1, NULL, NULL),
  (41003, 'Tableau T3 corbeille', NULL, 'sand', '2026-12-01 09:00:00', 1, 1, 1, '2026-12-05 09:00:00', 1);

INSERT INTO board_member (id, role, favorite, joined_at, board_id, user_id) VALUES
  (41101, 'owner', 0, '2026-12-01 09:00:00', 41001, 1),
  (41102, 'admin', 0, '2026-12-01 09:05:00', 41001, 2),
  (41103, 'member', 0, '2026-12-01 09:10:00', 41001, 3),
  (41104, 'member', 0, '2026-12-01 09:15:00', 41001, 4),
  (41105, 'owner', 0, '2026-12-01 09:00:00', 41002, 7),
  (41106, 'member', 0, '2026-12-01 09:05:00', 41002, 6),
  (41107, 'owner', 0, '2026-12-01 09:00:00', 41003, 1),
  (41108, 'member', 0, '2026-12-01 09:05:00', 41003, 3);

-- ---------------------------------------------------------------------------------------------- listes
-- 41201 ouverte, 41202 dans la corbeille (tableau 41001) ; 41203 tableau B ; 41204 tableau dans la corbeille.
INSERT INTO board_list (id, title, position, color, board_id, archived_at, deleted_at, deleted_by_id) VALUES
  (41201, 'T3 ouverte', 0, NULL, 41001, NULL, NULL, NULL),
  (41202, 'T3 dans la corbeille', 1, NULL, 41001, NULL, '2026-12-05 08:00:00', 1),
  (41203, 'T3 B', 0, NULL, 41002, NULL, NULL, NULL),
  (41204, 'T3 tableau supprimé', 0, NULL, 41003, NULL, NULL, NULL);

-- ---------------------------------------------------------------------------------------------- cartes
-- 41301-41310 : 10 cartes portant l'étiquette E (41401) et une valeur du champ F (41501) (SC-CARD-045, SC-CARD-022).
-- 41311 : checklist de 3 éléments (positions 0, 1, 2 ; SC-CARD-046). 41312 : checklist héritée à positions en doublon.
-- 41313 : carte sans valeur ni checklist (écritures des tests). 41314 : archivée (modifiable, §1.3).
-- 41315 : dans la corbeille. 41316 : carte d'une liste dans la corbeille. 41317 : tableau B. 41318 : tableau dans la
-- corbeille. 41319 : valeurs héritées de chaque type écrites par Symfony.
INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (41301, 'T3 carte 1', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 1, 41001, NULL, NULL, NULL, NULL),
  (41302, 'T3 carte 2', NULL, 1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 2, 41001, NULL, NULL, NULL, NULL),
  (41303, 'T3 carte 3', NULL, 2, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 3, 41001, NULL, NULL, NULL, NULL),
  (41304, 'T3 carte 4', NULL, 3, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 4, 41001, NULL, NULL, NULL, NULL),
  (41305, 'T3 carte 5', NULL, 4, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 5, 41001, NULL, NULL, NULL, NULL),
  (41306, 'T3 carte 6', NULL, 5, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 6, 41001, NULL, NULL, NULL, NULL),
  (41307, 'T3 carte 7', NULL, 6, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 7, 41001, NULL, NULL, NULL, NULL),
  (41308, 'T3 carte 8', NULL, 7, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 8, 41001, NULL, NULL, NULL, NULL),
  (41309, 'T3 carte 9', NULL, 8, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 9, 41001, NULL, NULL, NULL, NULL),
  (41310, 'T3 carte 10', NULL, 9, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 10, 41001, NULL, NULL, NULL, NULL),
  (41311, 'T3 checklist', NULL, 10, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 11, 41001, NULL, NULL, NULL, NULL),
  (41312, 'T3 checklist héritée', NULL, 11, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 12, 41001, NULL, NULL, NULL, NULL),
  (41313, 'T3 vierge', NULL, 12, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 13, 41001, NULL, NULL, NULL, NULL),
  (41314, 'T3 archivée', NULL, -1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 14, 41001, NULL, '2026-12-04 08:00:00', NULL, NULL),
  (41315, 'T3 dans la corbeille', NULL, -1, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 15, 41001, NULL, NULL, '2026-12-05 09:00:00', 1),
  (41316, 'T3 de liste supprimée', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41202, 1, 16, 41001, NULL, NULL, NULL, NULL),
  (41317, 'T3 B carte', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41203, 7, 1, 41002, NULL, NULL, NULL, NULL),
  (41318, 'T3 tableau supprimé carte', NULL, 0, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41204, 1, 1, 41003, NULL, NULL, NULL, NULL),
  (41319, 'T3 valeurs héritées', NULL, 13, NULL, 0, NULL, 'none', '2026-12-01 10:00:00', 41201, 1, 17, 41001, NULL, NULL, NULL, NULL);

-- ---------------------------------------------------------------------------------------------- étiquettes
-- 41401 = E (10 cartes) ; 41402 sur la carte 41319 ; 41403 tableau B ; 41404 tableau dans la corbeille.
INSERT INTO label (id, name, color, board_id) VALUES
  (41401, 'E t3', '#ef4444', 41001),
  (41402, 'Urgent t3', '#f97316', 41001),
  (41403, 'B t3', '#6366f1', 41002),
  (41404, 'Corbeille t3', '#6366f1', 41003);
INSERT INTO card_label (card_id, label_id) VALUES
  (41301, 41401), (41302, 41401), (41303, 41401), (41304, 41401), (41305, 41401),
  (41306, 41401), (41307, 41401), (41308, 41401), (41309, 41401), (41310, 41401),
  (41319, 41402), (41317, 41403);

-- ---------------------------------------------------------------------------------------------- champs
-- Un champ de chaque type sur 41001 ; 41501 = F (10 valeurs). 41505 : select à options orphelines (valeur « zz9 »
-- retirée des options), ids en double (« dup ») et id vide. 41507 : options non ASCII. 41506 et 41507 : position 5 en
-- doublon (héritage E25) ; plus grande position 6 → prochain champ 7. 41508 : tableau B. 41509 : tableau dans la corbeille.
INSERT INTO custom_field (id, name, type, options, show_on_card, position, board_id) VALUES
  (41501, 'Notes', 'text', '[]', 1, 0, 41001),
  (41502, 'Estimation', 'number', '[]', 1, 1, 41001),
  (41503, 'Échéance client', 'date', '[]', 0, 2, 41001),
  (41504, 'Validé', 'checkbox', '[]', 1, 3, 41001),
  (41505, 'Client', 'select', '[{"id":"a1b2c3d4","label":"Soci\\u00e9t\\u00e9","color":"#94a3b8"},{"id":"dup","label":"Premier","color":"#94a3b8"},{"id":"dup","label":"Second","color":"#94a3b8"},{"id":"","label":"Vide","color":"#94a3b8"},{"id":"opt_\\u00e9","label":"\\u00c9tiquette \\u00e9","color":"#94a3b8"}]', 1, 4, 41001),
  (41506, 'Lien', 'url', '[]', 0, 5, 41001),
  (41507, 'Région', 'select', '[{"id":"r\\u00e9g","label":"\\u00cele-de-France","color":"#94a3b8"},{"id":"\\u6f22","label":"\\u6f22\\u5b57","color":"#94a3b8"}]', 1, 5, 41001),
  (41510, 'Commentaire', 'text', '[]', 0, 6, 41001),
  (41508, 'Champ B', 'text', '[]', 1, 0, 41002),
  (41509, 'Champ corbeille', 'text', '[]', 1, 0, 41003);

-- ---------------------------------------------------------------------------------------------- valeurs
-- 41601-41610 : F sur les 10 cartes. Puis valeurs héritées (octets de Symfony, oracle) : nombres 12, 12.5, 1000.0,
-- 1.0e+20 ; booléens true, false ; date ; texte avec \/ et \uXXXX ; select valide, orpheline (zz9), non ASCII ; url.
INSERT INTO custom_field_value (id, value, card_id, field_id) VALUES
  (41601, '"note 1"', 41301, 41501), (41602, '"note 2"', 41302, 41501), (41603, '"note 3"', 41303, 41501),
  (41604, '"note 4"', 41304, 41501), (41605, '"note 5"', 41305, 41501), (41606, '"note 6"', 41306, 41501),
  (41607, '"note 7"', 41307, 41501), (41608, '"note 8"', 41308, 41501), (41609, '"note 9"', 41309, 41501),
  (41610, '"note 10"', 41310, 41501),
  (41611, '12', 41319, 41502),
  (41612, '12.5', 41301, 41502),
  (41613, '1000.0', 41302, 41502),
  (41614, '1.0e+20', 41303, 41502),
  (41615, 'true', 41319, 41504),
  (41616, 'false', 41301, 41504),
  (41617, '"2026-12-01"', 41319, 41503),
  (41618, '"Caf\\u00e9 \\ud83d\\ude00 a\\/b"', 41319, 41510),
  (41619, '"zz9"', 41319, 41505),
  (41620, '"a1b2c3d4"', 41301, 41505),
  (41621, '"r\\u00e9g"', 41319, 41507),
  (41622, '"https:\\/\\/exemple.fr\\/a"', 41319, 41506);

-- ---------------------------------------------------------------------------------------------- checklist
-- 41311 : 0 « Un », 1 « Deux » (fait), 2 « Trois ». 41312 (héritage E25) : ordre attendu (position, id) =
-- 41705 (0), 41704 (1), 41706 (1), 41707 (2). Puis un élément sur chaque carte « refusée » ou archivée.
INSERT INTO checklist_item (id, content, done, position, card_id) VALUES
  (41701, 'Un', 0, 0, 41311),
  (41702, 'Deux', 1, 1, 41311),
  (41703, 'Trois', 0, 2, 41311),
  (41704, 'B', 0, 1, 41312),
  (41705, 'A', 1, 0, 41312),
  (41706, 'C', 0, 1, 41312),
  (41707, 'D', 0, 2, 41312),
  (41708, 'Archivée', 0, 0, 41314),
  (41709, 'Corbeille', 0, 0, 41315),
  (41710, 'Liste supprimée', 0, 0, 41316),
  (41711, 'Tableau B', 0, 0, 41317),
  (41712, 'Tableau supprimé', 0, 0, 41318);
