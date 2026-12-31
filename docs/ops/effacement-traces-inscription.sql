-- Taskora : efface le nom et l'e-mail gardés dans les anciennes traces d'inscription (SC-IDENT-037).
-- IRRÉVERSIBLE. À lancer seulement avec l'accord du responsable, après une sauvegarde, et une fois
-- identity-service à jour : une version antérieure continuerait d'écrire ces champs.
-- Mode d'emploi : docs/ops/suppression-compte.md. Compte administrateur.
--
-- Concerné : identity.outbox_message, lignes HELD (événements jamais publiés) et DELIVERED (claims livrés).
-- Intact   : lignes PENDING et FAILED (l'e-mail sert à la livraison ou au rejeu manuel), les autres clés de
--            la charge, les autres colonnes. Aucune ligne n'est supprimée.
-- Peut être relancé : la seconde exécution modifie 0 ligne.
-- N'affiche que des nombres : moment, statut, messages, messages qui portent encore un nom ou un e-mail.

-- Ne bloque ni n'attend les messages PENDING que le relais est en train de livrer.
SET SESSION TRANSACTION ISOLATION LEVEL READ COMMITTED;

SELECT 'avant' AS moment, status, COUNT(*) AS messages,
       SUM(JSON_EXISTS(payload, '$.email') OR JSON_EXISTS(payload, '$.name')) AS avec_nom_ou_email
FROM identity.outbox_message GROUP BY status ORDER BY status;

START TRANSACTION;

UPDATE identity.outbox_message
SET payload = JSON_REMOVE(payload, '$.email', '$.name')
WHERE status IN ('HELD', 'DELIVERED')
  AND (JSON_EXISTS(payload, '$.email') OR JSON_EXISTS(payload, '$.name'));

SELECT 'lignes modifiees' AS moment, ROW_COUNT() AS messages;

COMMIT;

SELECT 'apres' AS moment, status, COUNT(*) AS messages,
       SUM(JSON_EXISTS(payload, '$.email') OR JSON_EXISTS(payload, '$.name')) AS avec_nom_ou_email
FROM identity.outbox_message GROUP BY status ORDER BY status;
