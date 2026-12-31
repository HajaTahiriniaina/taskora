-- Taskora : ce qui est rattaché à un compte, avant une suppression sur demande.
-- Mode d'emploi : docs/ops/suppression-compte.md. LECTURE SEULE : session et transaction en lecture seule,
-- aucune écriture, aucun DDL. À lancer dans une session « mariadb » interactive, compte administrateur :
--   SET @email = 'adresse de la demande';
--   SOURCE /chemin/reperage-compte.sql;
-- La sortie contient des données personnelles (titres, clés de fichiers) : ne pas la publier ni la garder.
SET SESSION TRANSACTION READ ONLY;
START TRANSACTION READ ONLY;

-- C0. Le compte. Les deux identifiants doivent être égaux ; un NULL signale une incohérence à comprendre.
SET @uid  = (SELECT id FROM identity.user_account WHERE email = CONVERT(@email USING utf8mb4) COLLATE utf8mb4_unicode_ci);
SET @proj = (SELECT id FROM taskora.`user` WHERE email = CONVERT(@email USING utf8mb4) COLLATE utf8mb4_unicode_ci);
SELECT 'C0 compte' AS quoi, @uid AS identity_id, @proj AS taskora_id, @uid <=> @proj AND @uid IS NOT NULL AS coherent;

-- C1. Tableaux possédés : supprimés avec le compte, pour tous leurs membres.
SELECT 'C1 tableau possede' AS quoi, b.id, b.title, b.deleted_at,
       (SELECT COUNT(*) FROM taskora.board_member m WHERE m.board_id = b.id AND m.user_id <> @uid) AS autres_membres,
       (SELECT COUNT(*) FROM taskora.card c WHERE c.board_id = b.id) AS cartes,
       (SELECT COUNT(*) FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id WHERE c.board_id = b.id) AS pieces_jointes
FROM taskora.board b WHERE b.owner_id = @uid ORDER BY b.id;

-- C2. Tableaux d'autres personnes dont il est membre.
SELECT 'C2 membre de' AS quoi, b.id, b.title, m.role
FROM taskora.board_member m JOIN taskora.board b ON b.id = m.board_id
WHERE m.user_id = @uid AND b.owner_id <> @uid ORDER BY b.id;

-- C3. Lignes liées au compte, et ce que ferait une suppression de taskora.user (clés étrangères du schéma).
SELECT 'C3' AS quoi, t AS lien, effet, n FROM (
            SELECT 'comment.author_id' t, 'supprime' effet, COUNT(*) n FROM taskora.comment WHERE author_id = @uid
  UNION ALL SELECT 'board_member.user_id', 'supprime', COUNT(*) FROM taskora.board_member WHERE user_id = @uid
  UNION ALL SELECT 'card_assignee.user_id', 'supprime', COUNT(*) FROM taskora.card_assignee WHERE user_id = @uid
  UNION ALL SELECT 'notification.recipient_id', 'supprime', COUNT(*) FROM taskora.notification WHERE recipient_id = @uid
  UNION ALL SELECT 'push_subscription.user_id', 'supprime', COUNT(*) FROM taskora.push_subscription WHERE user_id = @uid
  UNION ALL SELECT 'card.created_by_id', 'auteur vide', COUNT(*) FROM taskora.card WHERE created_by_id = @uid
  UNION ALL SELECT 'attachment.uploader_id', 'auteur vide', COUNT(*) FROM taskora.attachment WHERE uploader_id = @uid
  UNION ALL SELECT 'activity.actor_id', 'auteur vide', COUNT(*) FROM taskora.activity WHERE actor_id = @uid
  UNION ALL SELECT 'notification.actor_id', 'auteur vide, texte garde', COUNT(*) FROM taskora.notification WHERE actor_id = @uid
  UNION ALL SELECT 'invitation.invited_by_id', 'auteur vide', COUNT(*) FROM taskora.invitation WHERE invited_by_id = @uid
  UNION ALL SELECT 'trello_import_file.uploader_id', 'auteur vide', COUNT(*) FROM taskora.trello_import_file WHERE uploader_id = @uid
  UNION ALL SELECT 'board/list/card.deleted_by_id', 'auteur vide',
                   (SELECT COUNT(*) FROM taskora.board WHERE deleted_by_id = @uid)
                 + (SELECT COUNT(*) FROM taskora.board_list WHERE deleted_by_id = @uid)
                 + (SELECT COUNT(*) FROM taskora.card WHERE deleted_by_id = @uid)
) x;

-- C4. Restes qu'aucune clé étrangère n'atteint.
SELECT 'C4' AS quoi, t AS reste, n FROM (
            SELECT 'identity.user_account' t, COUNT(*) n FROM identity.user_account WHERE id = @uid
  UNION ALL SELECT 'identity.outbox_message (nom, e-mail)', COUNT(*) FROM identity.outbox_message WHERE aggregate_id = @uid
  UNION ALL SELECT 'taskora.invitation a cette adresse', COUNT(*) FROM taskora.invitation
                   WHERE email = CONVERT(@email USING utf8mb4) COLLATE utf8mb4_unicode_ci
  UNION ALL SELECT 'notification.push_delivery', COUNT(*) FROM notification.push_delivery WHERE user_id = @uid
  UNION ALL SELECT 'board.outbox_message, auteur', COUNT(*) FROM board.outbox_message
                   WHERE JSON_VALUE(payload, '$.actorId') = @uid
  UNION ALL SELECT 'board.outbox_message, destinataire', COUNT(*) FROM board.outbox_message
                   WHERE JSON_CONTAINS(payload, CAST(@uid AS CHAR), '$.recipientIds')
  UNION ALL SELECT 'attachment.outbox_message, auteur', COUNT(*) FROM attachment.outbox_message
                   WHERE JSON_VALUE(payload, '$.actorId') = @uid
  UNION ALL SELECT 'auteur externe Trello du meme nom',
                   (SELECT COUNT(*) FROM taskora.comment WHERE external_author = (SELECT name FROM taskora.`user` WHERE id = @uid))
                 + (SELECT COUNT(*) FROM taskora.activity WHERE external_actor = (SELECT name FROM taskora.`user` WHERE id = @uid))
  UNION ALL SELECT 'commentaires des autres qui le mentionnent', COUNT(*) FROM taskora.comment
                   WHERE author_id <> @uid AND content LIKE '%data-type="mention"%'
                     AND content LIKE CONCAT('%data-id="', @uid, '"%')
  UNION ALL SELECT 'historique ou son nom est ecrit (assignation)', COUNT(*) FROM taskora.activity
                   WHERE type IN ('member_added', 'member_removed')
                     AND JSON_VALUE(data, '$.name') = (SELECT name FROM taskora.`user` WHERE id = @uid)
) x;

-- C5. Fichiers dont la clé est en base et que la suppression du compte rendrait introuvables :
-- pièces des tableaux possédés, et pièces des commentaires écrits ailleurs. À relever AVANT toute suppression.
SELECT 'C5 fichier' AS quoi,
       IF(b.owner_id = @uid, 'tableau possede', 'son commentaire') AS raison,
       a.id, a.storage_key, a.thumb_key, a.preview_key
FROM taskora.attachment a
JOIN taskora.card c ON c.id = a.card_id
JOIN taskora.board b ON b.id = c.board_id
LEFT JOIN taskora.comment k ON k.id = a.comment_id
WHERE b.owner_id = @uid OR k.author_id = @uid
ORDER BY a.id;

-- C6. Fichiers qu'il a joints aux cartes d'autres personnes : ils restent (décision au cas par cas).
SELECT 'C6 fichier laisse' AS quoi, a.id, a.card_id, a.storage_key
FROM taskora.attachment a
JOIN taskora.card c ON c.id = a.card_id
JOIN taskora.board b ON b.id = c.board_id
LEFT JOIN taskora.comment k ON k.id = a.comment_id
WHERE a.uploader_id = @uid AND b.owner_id <> @uid AND (k.id IS NULL OR k.author_id <> @uid)
ORDER BY a.id;

-- C7. Textes qui citent un fichier /uploads/ : leurs clés ne sont dans aucune table, à relever dans le texte.
SELECT 'C7 texte avec fichier' AS quoi, 'card.description' AS champ, c.id
FROM taskora.card c JOIN taskora.board b ON b.id = c.board_id
WHERE b.owner_id = @uid AND c.description LIKE '%/uploads/%'
UNION ALL
SELECT 'C7 texte avec fichier', 'comment.content', k.id
FROM taskora.comment k JOIN taskora.card c ON c.id = k.card_id JOIN taskora.board b ON b.id = c.board_id
WHERE (b.owner_id = @uid OR k.author_id = @uid) AND k.content LIKE '%/uploads/%';

-- C8. Notifications reçues par d'autres et dues à ce compte : leur texte garde son nom et parfois un extrait.
SELECT 'C8 notification d un autre' AS quoi, id, type FROM taskora.notification
WHERE actor_id = @uid AND recipient_id <> @uid ORDER BY id;

ROLLBACK;
SET SESSION TRANSACTION READ WRITE;
