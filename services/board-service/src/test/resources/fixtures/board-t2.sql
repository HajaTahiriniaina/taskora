-- Jeu de données de la tranche T2 (listes, cartes, archives, corbeille, historique) — données SYNTHÉTIQUES.
-- Chargé APRÈS board-reference.sql, par BoardDatabase.loadT2() (T2ApiTestBase), seulement par les tests de T2.
-- Pourquoi un fichier séparé : un tableau d'Alice de plus ferait échouer ListMyBoardsIT (containsExactly 101, 102),
--   et la liste aux 75 cartes (doublons de position voulus) fait échouer VerifyInvariantsIT.healthy (V1 doit être 0).
--   Les tests de T1 ne chargent donc jamais ce fichier. board-reference.sql n'est pas modifié.
-- Aucune donnée réelle : comptes du jeu de référence (@exemple.test), aucun mot de passe, aucune URL réelle.
--
-- Ids : plage 2000+ (jamais utilisée par T1). Tableaux 2101-2103, membres 2001+, listes 2201+, étiquettes 2401+,
--   champs 2301+, valeurs 2501+, pièces jointes 5001+, commentaires 6001+, checklist 6101+, activités 7001+.
--
-- Horloge des tests : Fixture.NOW = 2026-11-27 10:00:00 UTC (T2Fixture.NOW_WALL). Les échéances (E31) sont écrites en
--   heure murale UTC, telles que Symfony les écrit. Les autres dates sont en heure murale de Paris (FA4).
--   Les catégories « relatives » (en retard, dans le jour, la semaine, le mois) sont donc exactes tant que l'horloge
--   vaut NOW. Pour une autre horloge, voir T2Fixture.setDueRelative / T2Fixture.expectedDueBuckets.
--
-- Invariants : verify (V1 à V8) = 0 sur ce jeu, SAUF V1.open_card_positions = 1 : la liste 2204 (75 cartes ouvertes)
--   porte 10 positions en doublon, un écart hérité voulu (SC-LIST-014). T2FixtureIntegrityIT le vérifie.
-- Encodage PHP (R5) : json_encode sans option échappe l'Unicode et « / » (é, \/). Dans ce fichier SQL
--   l'antislash est doublé (\\u00e9, \\/) pour que la colonne contienne é et \/ comme chez Symfony.

-- ---------------------------------------------------------------------------------------------- tableaux
-- 2101 : tableau T2 d'Alice. Alice owner, Bruno admin, Carla et Marc members. Nadia (5), Dora (6) : non-membres.
--   card_seq = 175 = plus grand numéro (la liste 2204 porte les numéros 101 à 175).
-- 2102 : tableau B (Ève owner, Dora member), Alice n'est PAS membre.
-- 2103 : tableau importé : plus grand numéro 248, carte 3205 sans idShort numérotée 249, card_seq = 249 (SC-CARD-032).
INSERT INTO board (id, title, description, background, created_at, owner_id, card_seq, show_card_numbers, deleted_at, deleted_by_id) VALUES
  (2101, 'Tableau T2 Alice', 'Données de la tranche T2', 'ocean', '2026-11-01 09:00:00', 1, 175, 1, NULL, NULL),
  (2102, 'Tableau B', NULL, 'forest', '2026-11-02 09:00:00', 7, 3, 1, NULL, NULL),
  (2103, 'Import Trello T2', NULL, 'aurora', '2026-07-14 09:15:00', 1, 249, 1, NULL, NULL);

INSERT INTO board_member (id, role, favorite, joined_at, board_id, user_id) VALUES
  (2001, 'owner', 0, '2026-11-01 09:00:00', 2101, 1),
  (2002, 'admin', 0, '2026-11-01 09:05:00', 2101, 2),
  (2003, 'member', 0, '2026-11-01 09:10:00', 2101, 3),
  (2004, 'member', 0, '2026-11-01 09:15:00', 2101, 4),
  (2005, 'owner', 0, '2026-11-02 09:00:00', 2102, 7),
  (2006, 'member', 0, '2026-11-02 09:05:00', 2102, 6),
  (2007, 'owner', 0, '2026-07-14 09:15:00', 2103, 1),
  (2008, 'member', 0, '2026-08-01 08:00:00', 2103, 3);

-- ---------------------------------------------------------------------------------------------- listes
-- Positions des listes du tableau 2101 : 0 (2201), 1 (2202), 2 (2203), 3 (2204), 4 (2205 archivée), 5 (2206 corbeille),
--   6 (2207 archivée), 7 (2208 corbeille). Création de liste = max(toutes) + 1 = 8. Restauration de 2206 =
--   max(listes ouvertes) + 1 = 4. 2205 est « L4 » de SC-CARD-036 (archivée, même tableau). 2211 = L2, 2212 = L3.
-- 2205 et 2207 archivées au même instant (tri archives : archivedAt DESC puis position, id).
-- 2206 et 2208 dans la corbeille au même instant (tri corbeille : deletedAt DESC puis id ASC).
INSERT INTO board_list (id, title, position, color, board_id, archived_at, deleted_at, deleted_by_id) VALUES
  (2201, 'À faire', 0, NULL, 2101, NULL, NULL, NULL),
  (2202, 'En cours', 1, '#6366f1', 2101, NULL, NULL, NULL),
  (2203, 'Terminé', 2, NULL, 2101, NULL, NULL, NULL),
  (2204, 'Grande liste', 3, NULL, 2101, NULL, NULL, NULL),
  (2205, 'Liste archivée', 4, NULL, 2101, '2026-11-15 08:00:00', NULL, NULL),
  (2206, 'Liste dans la corbeille', 5, NULL, 2101, NULL, '2026-11-24 08:00:00', 1),
  (2207, 'Autre liste archivée', 6, NULL, 2101, '2026-11-15 08:00:00', NULL, NULL),
  (2208, 'Autre liste dans la corbeille', 7, NULL, 2101, NULL, '2026-11-24 08:00:00', 1),
  (2211, 'Liste B ouverte', 0, NULL, 2102, NULL, NULL, NULL),
  (2212, 'Liste B archivée', 1, NULL, 2102, '2026-11-16 08:00:00', NULL, NULL),
  (2221, 'Import', 0, NULL, 2103, NULL, NULL, NULL);

-- ---------------------------------------------------------------------------------------------- étiquettes, champs
INSERT INTO label (id, name, color, board_id) VALUES
  (2401, 'Urgent', '#ef4444', 2101),
  (2402, 'paiement', '#f97316', 2101),
  (2403, 'Bug', '#6366f1', 2101),
  (2411, 'Étiquette B', '#14b8a6', 2102);

-- Client (select : acme, globex, opt_é), Bloquant (case à cocher), Estimation (nombre), Note (texte).
INSERT INTO custom_field (id, name, type, options, show_on_card, position, board_id) VALUES
  (2301, 'Client', 'select', '[{"id":"acme","label":"ACME"},{"id":"globex","label":"Globex"},{"id":"opt_\\u00e9","label":"Soci\\u00e9t\\u00e9 \\u00e9"}]', 1, 0, 2101),
  (2302, 'Bloquant', 'checkbox', '[]', 1, 1, 2101),
  (2303, 'Estimation', 'number', '[]', 0, 2, 2101),
  (2304, 'Note', 'text', '[]', 0, 3, 2101),
  (2311, 'Champ B', 'text', '[]', 0, 0, 2102);

-- ---------------------------------------------------------------------------------------------- cartes du tableau 2101
-- Numéro = id - 3000 pour 3001 à 3037 (carte n° 12 = 3012). 3310 à 3323 : numéros 40 à 53. 4001 à 4075 : numéros 101 à 175.
-- Liste 2201 « À faire » : 3001 à 3005 ouvertes (positions 0 à 4) ; 3006, 3007 archivées ; 3008 corbeille ; 3009 archivée
--   puis mise à la corbeille. Toutes à la position -1.
-- Liste 2202 « En cours » : 3010 à 3037 (positions 0 à 27), cartes des filtres (SC-CARD-023 à 025, 040).
-- Liste 2203 « Terminé » : vide. Liste 2204 : 4001 à 4075 (insérées plus bas).
-- Liste 2205 (archivée) : 3310, 3311 ouvertes (0, 1), 3312 archivée (-1).
-- Liste 2206 (corbeille) : 3320 à 3322 ouvertes avec positions conservées (0 à 2), 3323 dans la corbeille (-1).
INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (3001, 'Carte T2-A', '<p>Description <strong>riche</strong></p>', 0, NULL, 0, NULL, 'none', '2026-11-20 10:00:00', 2201, 1, 1, 2101, NULL, NULL, NULL, NULL),
  (3002, 'Carte T2-B', 'Markdown **hérité**', 1, NULL, 0, '#6366f1', 'low', '2026-11-20 10:01:00', 2201, 1, 2, 2101, NULL, NULL, NULL, NULL),
  (3003, 'Carte T2-C', NULL, 2, NULL, 0, NULL, 'none', '2026-11-20 10:02:00', 2201, 2, 3, 2101, NULL, NULL, NULL, NULL),
  (3004, 'Carte T2-D (75 activités)', NULL, 3, NULL, 0, NULL, 'none', '2026-11-20 10:03:00', 2201, 2, 4, 2101, NULL, NULL, NULL, NULL),
  (3005, 'Carte T2-E', NULL, 4, NULL, 0, NULL, 'none', '2026-11-20 10:04:00', 2201, 3, 5, 2101, NULL, NULL, NULL, NULL),
  (3006, 'Carte archivée 1', NULL, -1, NULL, 0, NULL, 'none', '2026-11-20 10:05:00', 2201, 1, 6, 2101, NULL, '2026-11-10 08:00:00', NULL, NULL),
  (3007, 'Carte archivée 2', 'texte archivé', -1, NULL, 0, NULL, 'none', '2026-11-20 10:06:00', 2201, 1, 7, 2101, NULL, '2026-11-12 08:00:00', NULL, NULL),
  (3008, 'Carte supprimée', NULL, -1, NULL, 0, NULL, 'none', '2026-11-20 10:07:00', 2201, 1, 8, 2101, NULL, NULL, '2026-11-24 09:00:00', 1),
  (3009, 'Carte archivée puis supprimée', NULL, -1, NULL, 0, NULL, 'none', '2026-11-20 10:08:00', 2201, 1, 9, 2101, NULL, '2026-11-13 08:00:00', '2026-11-24 09:00:00', 2),
  (3310, 'Carte de liste archivée A', NULL, 0, NULL, 0, NULL, 'none', '2026-11-20 10:20:00', 2205, 1, 40, 2101, NULL, NULL, NULL, NULL),
  (3311, 'Carte de liste archivée B', NULL, 1, NULL, 0, NULL, 'none', '2026-11-20 10:21:00', 2205, 1, 41, 2101, NULL, NULL, NULL, NULL),
  (3312, 'Carte archivée dans liste archivée', NULL, -1, NULL, 0, NULL, 'none', '2026-11-20 10:22:00', 2205, 1, 42, 2101, NULL, '2026-11-12 08:00:00', NULL, NULL),
  (3320, 'Carte de liste supprimée A', NULL, 0, NULL, 0, NULL, 'none', '2026-11-20 10:30:00', 2206, 1, 50, 2101, NULL, NULL, NULL, NULL),
  (3321, 'Carte de liste supprimée B', NULL, 1, NULL, 0, NULL, 'none', '2026-11-20 10:31:00', 2206, 1, 51, 2101, NULL, NULL, NULL, NULL),
  (3322, 'Carte de liste supprimée C', NULL, 2, NULL, 0, NULL, 'none', '2026-11-20 10:32:00', 2206, 1, 52, 2101, NULL, NULL, NULL, NULL),
  (3323, 'Carte supprimée avant sa liste', NULL, -1, NULL, 0, NULL, 'none', '2026-11-20 10:33:00', 2206, 1, 53, 2101, NULL, NULL, '2026-11-23 09:00:00', NULL);

-- Cartes des filtres (liste 2202). Dates d'échéance relatives à NOW = 2026-11-27 10:00:00 UTC :
--   3025 en retard (non achevée) ; 3026 passée mais achevée ; 3027 dans 2 h (jour) ; 3028 dans 3 jours (semaine) ;
--   3029 dans 20 jours (mois) ; 3030 dans 49 jours (aucune catégorie) ; 3031 = NOW exactement (jour, borne basse incluse) ;
--   3032 = NOW + 1 j exactement (semaine, pas jour) ; 3033 = NOW + 7 j (mois, pas semaine) ; 3034 = NOW + 30 j (aucune) ;
--   3035 = NOW - 1 s (en retard) ; 3036 hiver Symfony 2026-12-01 16:00:00 (semaine) ; 3037 été Symfony 2026-07-01 15:00:00
--   (en retard) ; 3015 = 2026-11-27 18:00:00 (jour). Les autres cartes n'ont pas d'échéance.
INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (3010, 'Paiement facture', NULL, 0, NULL, 0, NULL, 'none', '2026-11-20 11:00:00', 2202, 1, 10, 2101, NULL, NULL, NULL, NULL),
  (3011, 'Relance client', NULL, 1, NULL, 0, NULL, 'none', '2026-11-20 11:01:00', 2202, 1, 11, 2101, NULL, NULL, NULL, NULL),
  (3012, 'Revue trimestrielle', NULL, 2, NULL, 0, NULL, 'none', '2026-11-20 11:02:00', 2202, 1, 12, 2101, NULL, NULL, NULL, NULL),
  (3013, 'Rapport mensuel', NULL, 3, NULL, 0, NULL, 'none', '2026-11-20 11:03:00', 2202, 1, 13, 2101, NULL, NULL, NULL, NULL),
  (3014, 'Note de frais', 'Détail du remboursement', 4, NULL, 0, NULL, 'none', '2026-11-20 11:04:00', 2202, 1, 14, 2101, NULL, NULL, NULL, NULL),
  (3015, 'Client ACME bloquant', NULL, 5, '2026-11-27 18:00:00', 0, NULL, 'high', '2026-11-20 11:05:00', 2202, 1, 15, 2101, NULL, NULL, NULL, NULL),
  (3016, 'Client Globex bloquant', NULL, 6, NULL, 1, NULL, 'none', '2026-11-20 11:06:00', 2202, 1, 16, 2101, NULL, NULL, NULL, NULL),
  (3017, 'Client à accent', NULL, 7, NULL, 0, NULL, 'none', '2026-11-20 11:07:00', 2202, 1, 17, 2101, NULL, NULL, NULL, NULL),
  (3018, 'Remise 50% fournisseur', NULL, 8, NULL, 0, NULL, 'none', '2026-11-20 11:08:00', 2202, 1, 18, 2101, NULL, NULL, NULL, NULL),
  (3019, 'Remise 50 fournisseur', NULL, 9, NULL, 0, NULL, 'none', '2026-11-20 11:09:00', 2202, 1, 19, 2101, NULL, NULL, NULL, NULL),
  (3020, 'Code a_b', NULL, 10, NULL, 0, NULL, 'none', '2026-11-20 11:10:00', 2202, 1, 20, 2101, NULL, NULL, NULL, NULL),
  (3021, 'Code axb', NULL, 11, NULL, 0, NULL, 'none', '2026-11-20 11:11:00', 2202, 1, 21, 2101, NULL, NULL, NULL, NULL),
  (3022, 'Éléphant à l''école', NULL, 12, NULL, 0, NULL, 'none', '2026-11-20 11:12:00', 2202, 1, 22, 2101, NULL, NULL, NULL, NULL),
  (3023, 'Café du matin', NULL, 13, NULL, 0, NULL, 'none', '2026-11-20 11:13:00', 2202, 1, 23, 2101, NULL, NULL, NULL, NULL),
  (3024, 'Cafe du soir', NULL, 14, NULL, 0, NULL, 'none', '2026-11-20 11:14:00', 2202, 1, 24, 2101, NULL, NULL, NULL, NULL),
  (3025, 'Échéance en retard', NULL, 15, '2026-11-20 09:00:00', 0, NULL, 'none', '2026-11-20 11:15:00', 2202, 1, 25, 2101, NULL, NULL, NULL, NULL),
  (3026, 'Échéance passée achevée', NULL, 16, '2026-11-20 09:00:00', 1, NULL, 'none', '2026-11-20 11:16:00', 2202, 1, 26, 2101, NULL, NULL, NULL, NULL),
  (3027, 'Échéance dans 2 h', NULL, 17, '2026-11-27 12:00:00', 0, NULL, 'none', '2026-11-20 11:17:00', 2202, 1, 27, 2101, NULL, NULL, NULL, NULL),
  (3028, 'Échéance dans 3 jours', NULL, 18, '2026-11-30 10:00:00', 0, NULL, 'none', '2026-11-20 11:18:00', 2202, 1, 28, 2101, NULL, NULL, NULL, NULL),
  (3029, 'Échéance dans 20 jours', NULL, 19, '2026-12-17 10:00:00', 0, NULL, 'none', '2026-11-20 11:19:00', 2202, 1, 29, 2101, NULL, NULL, NULL, NULL),
  (3030, 'Échéance au-delà du mois', NULL, 20, '2027-01-15 10:00:00', 0, NULL, 'none', '2026-11-20 11:20:00', 2202, 1, 30, 2101, NULL, NULL, NULL, NULL),
  (3031, 'Échéance borne jour (maintenant)', NULL, 21, '2026-11-27 10:00:00', 0, NULL, 'none', '2026-11-20 11:21:00', 2202, 1, 31, 2101, NULL, NULL, NULL, NULL),
  (3032, 'Échéance borne semaine (+1 j)', NULL, 22, '2026-11-28 10:00:00', 0, NULL, 'none', '2026-11-20 11:22:00', 2202, 1, 32, 2101, NULL, NULL, NULL, NULL),
  (3033, 'Échéance borne mois (+7 j)', NULL, 23, '2026-12-04 10:00:00', 0, NULL, 'none', '2026-11-20 11:23:00', 2202, 1, 33, 2101, NULL, NULL, NULL, NULL),
  (3034, 'Échéance borne haute (+30 j)', NULL, 24, '2026-12-27 10:00:00', 0, NULL, 'none', '2026-11-20 11:24:00', 2202, 1, 34, 2101, NULL, NULL, NULL, NULL),
  (3035, 'Échéance une seconde avant', NULL, 25, '2026-11-27 09:59:59', 0, NULL, 'none', '2026-11-20 11:25:00', 2202, 1, 35, 2101, NULL, NULL, NULL, NULL),
  (3036, 'Échéance hiver écrite par Symfony', NULL, 26, '2026-12-01 16:00:00', 0, NULL, 'none', '2026-11-20 11:26:00', 2202, 1, 36, 2101, NULL, NULL, NULL, NULL),
  (3037, 'Échéance été écrite par Symfony', NULL, 27, '2026-07-01 15:00:00', 0, NULL, 'none', '2026-11-20 11:27:00', 2202, 1, 37, 2101, NULL, NULL, NULL, NULL);

-- Grande liste 2204 : 75 cartes ouvertes, numéros 101 à 175 (k = 1 à 75), id = 4000 + k.
--   position = k - 1 pour k <= 65, k - 66 pour k >= 66 : les cartes 4066 à 4075 DOUBLENT les positions 0 à 9 des cartes
--   4001 à 4010. Ordre attendu (position, id) : 4001, 4066, 4002, 4067, ..., 4010, 4075, 4011, 4012, ..., 4065 (T2Fixture.bigListOrder()).
INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id)
WITH RECURSIVE seq (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM seq WHERE k < 75)
SELECT 4000 + k, CONCAT('Carte lot ', LPAD(k, 2, '0')), NULL, IF(k <= 65, k - 1, k - 66), NULL, 0, NULL, 'none',
       TIMESTAMPADD(SECOND, k, '2026-11-20 12:00:00'), 2204, 1, 100 + k, 2101, NULL, NULL, NULL, NULL
FROM seq;

-- ---------------------------------------------------------------------------------------------- tableau B et import
-- 2211 (L2, ouverte) : 3101 et 3102 ; 2212 (L3, archivée) : 3103. Numéros 1 à 3, card_seq = 3.
INSERT INTO card (id, title, description, position, due_date, completed, cover, priority, created_at, list_id, created_by_id, number, board_id, cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES
  (3101, 'Carte B1', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:00:00', 2211, 7, 1, 2102, NULL, NULL, NULL, NULL),
  (3102, 'Carte B2', NULL, 1, NULL, 0, NULL, 'none', '2026-11-02 10:01:00', 2211, 7, 2, 2102, NULL, NULL, NULL, NULL),
  (3103, 'Carte B3 (liste archivée)', NULL, 0, NULL, 0, NULL, 'none', '2026-11-02 10:02:00', 2212, 7, 3, 2102, NULL, NULL, NULL, NULL),
  (3201, 'Import 1', NULL, 0, NULL, 0, NULL, 'none', '2026-07-14 09:15:00', 2221, 1, 1, 2103, NULL, NULL, NULL, NULL),
  (3202, 'Import 2', NULL, 1, NULL, 0, NULL, 'none', '2026-07-14 09:15:00', 2221, 1, 2, 2103, NULL, NULL, NULL, NULL),
  (3203, 'Import 247', NULL, 2, NULL, 0, NULL, 'none', '2026-07-14 09:15:00', 2221, 1, 247, 2103, NULL, NULL, NULL, NULL),
  (3204, 'Import 248', NULL, 3, NULL, 0, NULL, 'none', '2026-07-14 09:15:00', 2221, 1, 248, 2103, NULL, NULL, NULL, NULL),
  (3205, 'Carte importée sans idShort', NULL, 4, NULL, 0, NULL, 'none', '2026-07-14 09:15:00', 2221, 1, 249, 2103, NULL, NULL, NULL, NULL);

-- ---------------------------------------------------------------------------------------------- assignés, étiquettes, valeurs
-- Assignés (tous membres de 2101, V5) : 3001 Carla ; 3013 Marc ; 3014 Carla et Marc ; 3015 Alice ; 3017 Carla ; 3320 Marc.
-- Tableau B : 3101 Ève.
INSERT INTO card_assignee (card_id, user_id) VALUES
  (3001, 3), (3013, 4), (3014, 3), (3014, 4), (3015, 1), (3017, 3), (3320, 4), (3101, 7);

-- Étiquettes (V6) : 3001 Urgent ; 3010 Urgent ; 3011 paiement ; 3015 Urgent et Bug ; 3020 Bug ; 3025 Urgent ;
--   3027 Urgent et paiement ; 3101 Étiquette B.
INSERT INTO card_label (card_id, label_id) VALUES
  (3001, 2401), (3010, 2401), (3011, 2402), (3015, 2401), (3015, 2403), (3020, 2403), (3025, 2401), (3027, 2401),
  (3027, 2402), (3101, 2411);

-- Valeurs (JSON tel qu'écrit par Symfony). Client : 3015 acme, 3016 globex, 3017 opt_é, 3019 globex.
--   Bloquant : 3015 true, 3016 true, 3017 true, 3019 false. Estimation : 3012 = 8 (nombre), 3013 = 12.5.
--   Note : 3014 « paiement-v2 » (SC-CARD-023). Tableau B : 3101 champ 2311.
INSERT INTO custom_field_value (id, value, card_id, field_id) VALUES
  (2501, '"acme"', 3015, 2301),
  (2502, '"globex"', 3016, 2301),
  (2503, '"opt_\\u00e9"', 3017, 2301),
  (2504, '"globex"', 3019, 2301),
  (2505, 'true', 3015, 2302),
  (2506, 'true', 3016, 2302),
  (2507, 'true', 3017, 2302),
  (2508, 'false', 3019, 2302),
  (2509, '8', 3012, 2303),
  (2510, '12.5', 3013, 2303),
  (2511, '"paiement-v2"', 3014, 2304),
  (2512, '"valeur B"', 3101, 2311);

-- ---------------------------------------------------------------------------------------------- commentaires, checklist
-- Carte 3001 : 6001 et 6002 à la MÊME seconde (tri createdAt DESC puis id ASC à égalité, ordre de Symfony : 6001 avant 6002), 6003 importé de Trello (external_author).
INSERT INTO comment (id, content, created_at, card_id, author_id, external_author) VALUES
  (6001, '<p>Premier commentaire</p>', '2026-11-21 15:00:00', 3001, 3, NULL),
  (6002, '<p>Deuxième commentaire</p>', '2026-11-21 15:00:00', 3001, 1, NULL),
  (6003, '<p>Commentaire importé</p>', '2026-07-14 09:15:00', 3001, 1, 'Trello'),
  (6004, '<p>Commentaire de B</p>', '2026-11-03 10:00:00', 3101, 7, NULL);

-- Checklist de 3001 : 4 éléments dont 2 faits (checklistTotal 4, checklistDone 2). 3002 : 1 élément non fait.
INSERT INTO checklist_item (id, content, done, position, card_id) VALUES
  (6101, 'Écrire le plan', 1, 0, 3001),
  (6102, 'Relire', 0, 1, 3001),
  (6103, 'Publier', 0, 2, 3001),
  (6104, 'Annoncer', 1, 3, 3001),
  (6105, 'Un seul élément', 0, 0, 3002);

-- ---------------------------------------------------------------------------------------------- pièces jointes
-- 5001 image AVEC miniature (couverture de 3001) ; 5002 image SANS miniature (3001) ; 5003 fichier non image (3001) ;
-- 5004 fichier posté dans un commentaire (3001, comment 6001) ; 5005 image d'une AUTRE carte (3002, avec miniature) ;
-- 5006 image sans miniature sur 3003 (carte sans couverture) ; 5007 pièce jointe du tableau B (IDOR).
INSERT INTO attachment (id, name, storage_key, mime_type, size, created_at, card_id, uploader_id, comment_id, thumb_key, preview_key) VALUES
  (5001, 'photo.png', 't2/photo-couverture.png', 'image/png', 20480, '2026-11-20 10:10:00', 3001, 1, NULL, 't2/thumb/photo-couverture.png', NULL),
  (5002, 'schema.jpg', 't2/schema-sans-miniature.jpg', 'image/jpeg', 30720, '2026-11-20 10:11:00', 3001, 1, NULL, NULL, NULL),
  (5003, 'contrat.pdf', 't2/contrat.pdf', 'application/pdf', 51200, '2026-11-20 10:12:00', 3001, 1, NULL, NULL, NULL),
  (5004, 'releve.csv', 't2/releve-commentaire.csv', 'text/csv', 2048, '2026-11-21 15:00:00', 3001, 3, 6001, NULL, NULL),
  (5005, 'autre-carte.png', 't2/autre-carte.png', 'image/png', 10240, '2026-11-20 10:13:00', 3002, 1, NULL, 't2/thumb/autre-carte.png', NULL),
  (5006, 'sans-miniature.webp', 't2/sans-miniature-3003.webp', 'image/webp', 8192, '2026-11-20 10:14:00', 3003, 2, NULL, NULL, NULL),
  (5007, 'tableau-b.png', 't2/tableau-b.png', 'image/png', 4096, '2026-11-03 10:00:00', 3101, 7, NULL, NULL, NULL);
UPDATE card SET cover_attachment_id = 5001 WHERE id = 3001;

-- ---------------------------------------------------------------------------------------------- historique
-- Carte 3001 (entrées de plusieurs types, des deux backends) :
--   7005, 7006, 7007, 7011, 7012 à la MÊME seconde (2026-11-21 09:00:00) : tri createdAt DESC puis id DESC ;
--   7008 acteur EXTERNE « Trello » (actor_id NULL, external_actor) ; 7009 acteur SUPPRIMÉ (actor_id NULL) ;
--   7010 data « [] ». Ordre de lecture attendu (plus récent d'abord) : 7010, 7012, 7011, 7007, 7006, 7005, 7004, 7003,
--   7002, 7001, 7009, 7008.
INSERT INTO activity (id, external_actor, type, data, created_at, card_id, actor_id) VALUES
  (7001, NULL, 'created', '{"list":"\\u00c0 faire"}', '2026-11-20 10:00:00', 3001, 1),
  (7002, NULL, 'renamed', '{"from":"Caf\\u00e9","to":"Th\\u00e9"}', '2026-11-20 10:05:00', 3001, 2),
  (7003, NULL, 'member_added', '{"name":"Carla Membre"}', '2026-11-20 10:10:00', 3001, 1),
  (7004, NULL, 'cover_set', '{"image":"\\/uploads\\/t2\\/photo-couverture.png"}', '2026-11-20 10:15:00', 3001, 1),
  (7005, NULL, 'attachment', '{"name":"plan.pdf"}', '2026-11-21 09:00:00', 3001, 1),
  (7006, NULL, 'checklist_done', '{"item":"\\u00c9crire le plan"}', '2026-11-21 09:00:00', 3001, 3),
  (7007, NULL, 'moved', '{"from":"Backlog","to":"\\u00c0 faire"}', '2026-11-21 09:00:00', 3001, 1),
  (7008, 'Trello', 'created', '{"list":"Import"}', '2026-07-14 09:15:00', 3001, NULL),
  (7009, NULL, 'renamed', '{"from":"Brouillon","to":"Carte T2-A"}', '2026-11-19 08:00:00', 3001, NULL),
  (7010, NULL, 'completed', '[]', '2026-11-22 08:00:00', 3001, 1),
  (7011, NULL, 'priority', '{"to":"high"}', '2026-11-21 09:00:00', 3001, 2),
  (7012, NULL, 'label_added', '{"name":"Urgent","color":"#ef4444"}', '2026-11-21 09:00:00', 3001, 1),
  (7013, NULL, 'created', '{"list":"Liste B ouverte"}', '2026-11-02 10:00:00', 3101, 7);

-- Carte 3004 : 75 entrées (SC-ACTIVITY-003), ids 7101 à 7175, par groupes de 3 à la même seconde
--   (created_at = 2026-11-20 08:00:00 + (k DIV 3) s) : 30, 30 puis 15 entrées en pages de 30.
INSERT INTO activity (id, external_actor, type, data, created_at, card_id, actor_id)
WITH RECURSIVE seq (k) AS (SELECT 1 UNION ALL SELECT k + 1 FROM seq WHERE k < 75)
SELECT 7100 + k, NULL, 'checklist_done', CONCAT('{"item":"Etape ', k, '"}'),
       TIMESTAMPADD(SECOND, k DIV 3, '2026-11-20 08:00:00'), 3004, IF(k MOD 5 = 0, 2, 1)
FROM seq;
