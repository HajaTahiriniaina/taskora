#!/bin/bash
# GO-N1 : mesures N1-N7 (phase-5-notification-cadrage.md §10.2). LECTURE SEULE (session READ ONLY),
# nombres seulement : aucun message, titre, endpoint, clé ni adresse. A lancer par l'utilisateur.
# Ecrit le relevé et le verdict dans $D/mesures-n1-n7.txt (lu par go-notification-t1.sh).
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
OUT="$D/mesures-n1-n7.txt"
: > "$OUT"
q() { # q ETIQUETTE SQL
  r=$(dbq "SET SESSION TRANSACTION READ ONLY; $2") || { echo "ARRET : $1 en échec, aucun verdict"; exit 1; }
  printf '%s\n' "$r" | sed "/^$/d; s/^/$1 /" | tee -a "$OUT"; }
TYPES="'board_invite','member_joined','member_removed','card_assigned','card_moved','card_due','card_comment'"

q N1 "SELECT CONCAT('type=', IF(type IN ($TYPES), type, 'inconnu'), ' n=', COUNT(*), ' non_lues=', SUM(is_read=0), ' sans_tableau=', SUM(board_id IS NULL), ' sans_carte=', SUM(card_id IS NULL), ' sans_acteur=', SUM(actor_id IS NULL), ' message_max=', MAX(CHAR_LENGTH(message))) FROM taskora.notification GROUP BY IF(type IN ($TYPES), type, 'inconnu')"
q N2 "SELECT CONCAT('destinataires=', COUNT(*), ' max_par_destinataire=', COALESCE(MAX(c),0), ' max_non_lues=', COALESCE(MAX(u),0)) FROM (SELECT recipient_id, COUNT(*) c, SUM(is_read=0) u FROM taskora.notification GROUP BY recipient_id) t"
q N3 "SELECT CONCAT('ex_aequo=', COUNT(*)) FROM (SELECT recipient_id, created_at FROM taskora.notification GROUP BY recipient_id, created_at HAVING COUNT(*)>1) t"
q N4 "SELECT CONCAT('type_inconnu=', COALESCE(SUM(n.type NOT IN ($TYPES)),0), ' carte_sans_tableau=', COALESCE(SUM(n.card_id IS NOT NULL AND n.board_id IS NULL),0), ' carte_autre_tableau=', COALESCE(SUM(c.id IS NOT NULL AND c.board_id<>n.board_id),0), ' sans_carte_en1=', COALESCE(SUM(n.card_id IS NULL),0), ' carte_corbeille=', COALESCE(SUM(c.deleted_at IS NOT NULL),0), ' tableau_corbeille=', COALESCE(SUM(b.deleted_at IS NOT NULL),0)) FROM taskora.notification n LEFT JOIN taskora.card c ON c.id=n.card_id LEFT JOIN taskora.board b ON b.id=n.board_id"
q N5 "SELECT CONCAT('kind=', IF(kind REGEXP '^[a-z]{1,20}\$', kind, 'autre'), ' n=', COUNT(*), ' comptes=', COUNT(DISTINCT user_id), ' jamais_reussi=', SUM(last_success_at IS NULL), ' sans_succes_30j=', COALESCE(SUM(last_success_at < NOW() - INTERVAL 30 DAY),0), ' endpoint_max=', MAX(CHAR_LENGTH(endpoint)), ' hachage_faux=', SUM(endpoint_hash<>SHA2(endpoint,256)), ' p256dh_hors_motif=', SUM(p256dh NOT REGEXP '^[A-Za-z0-9_=-]{20,200}\\\\z'), ' auth_hors_motif=', SUM(auth NOT REGEXP '^[A-Za-z0-9_=-]{8,100}\\\\z')) FROM taskora.push_subscription GROUP BY IF(kind REGEXP '^[a-z]{1,20}\$', kind, 'autre')"
q N6 "SELECT CONCAT('famille=', famille, ' n=', COUNT(*)) FROM (SELECT CASE WHEN endpoint LIKE 'https://fcm.googleapis.com/%' OR endpoint LIKE 'https://android.googleapis.com/%' THEN 'google' WHEN endpoint LIKE 'https://updates.push.services.mozilla.com/%' OR endpoint LIKE 'https://push.services.mozilla.com/%' THEN 'mozilla' WHEN endpoint REGEXP '^https://[a-z0-9.-]*\\\\.push\\\\.apple\\\\.com/' THEN 'apple' WHEN endpoint REGEXP '^https://[a-z0-9-]+\\\\.notify\\\\.windows\\\\.com/' THEN 'windows' ELSE 'autre' END famille FROM taskora.push_subscription) t GROUP BY famille"
q N7 "SELECT CONCAT('recus type=', IF(type REGEXP '^[A-Za-z0-9._-]{1,64}\$', type, 'autre'), ' n=', COUNT(*)) FROM taskora.internal_event_receipt GROUP BY IF(type REGEXP '^[A-Za-z0-9._-]{1,64}\$', type, 'autre')"
q N7 "SELECT CONCAT('heure_ambigue=', COUNT(*)) FROM taskora.notification WHERE created_at >= '2026-10-25 02:00:00' AND created_at < '2026-10-25 03:00:00'"

N4=$(grep '^N4 ' "$OUT")
case "$N4" in
  *'type_inconnu=0 carte_sans_tableau=0 carte_autre_tableau=0 '*) echo "VERDICT_T1=OK" | tee -a "$OUT" ;;
  *) echo "VERDICT_T1=ROUGE (V-N1 ou V-N2 non nul : pas de bascule T1)" | tee -a "$OUT"; exit 1 ;;
esac
echo "Relevé : $OUT"
