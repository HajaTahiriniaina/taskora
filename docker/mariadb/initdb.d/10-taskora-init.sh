#!/bin/sh
# Taskora — initialisation idempotente de MariaDB, exécutée en root.
#
#   * schéma `identity` + compte `identity` avec EXACTEMENT les droits de
#     docs/architecture/identity-migration.md §2 (jamais DELETE sur taskora.user) ;
#   * schéma `board` + compte `board` avec EXACTEMENT les droits de
#     docs/architecture/board-migration.md §3 (DML sur les tables du tableau, jamais de DDL
#     sur taskora, SELECT par colonne sur taskora.user sans password) — seulement si
#     BOARD_DB_PASSWORD est défini (profil board) ;
#   * schéma `attachment` + compte `attachment` avec EXACTEMENT les droits de
#     docs/architecture/attachment-migration.md §4.4 (DML sur taskora.attachment sauf UPDATE limité à
#     name, thumb_key, preview_key ; INSERT par colonne sur activity ; SELECT par colonne sur card,
#     board_list, board, board_member, user ; jamais de DDL sur taskora) — seulement si
#     ATTACHMENT_DB_PASSWORD est défini (profil attachment) ;
#   * schéma `notification` + compte `notification` avec EXACTEMENT les droits de
#     docs/architecture/notification-migration.md §3 (notification : SELECT, INSERT, DELETE et
#     UPDATE (is_read) ; push_subscription sans UPDATE d'endpoint ; internal_event_receipt : SELECT,
#     INSERT ; SELECT par colonne sur board, card, user ; jamais de DDL sur taskora) — seulement si
#     NOTIFICATION_DB_PASSWORD est défini (profil notification) ;
#   * schéma `import` + compte `import` avec EXACTEMENT les droits d'I-ADR-2
#     (services/import-service/src/test/resources/db/import-grants.sql : trello_import_file SELECT,
#     DELETE, UPDATE (status, error, attachment_id) ; SELECT par colonne sur board, board_member,
#     user ; jamais de DDL sur taskora) — seulement si IMPORT_DB_PASSWORD est défini (profil import) ;
#   * base `<DB_NAME>_test` pour PHPUnit (doctrine.yaml when@test ajoute « _test »)
#     et droits du compte applicatif dessus.
#
# Trois façons de l'exécuter (même script, ré-exécutable sans effet de bord) :
#   1. volume vide : automatiquement par /docker-entrypoint-initdb.d (socket local) ;
#   2. volume existant : docker compose exec database /docker-entrypoint-initdb.d/10-taskora-init.sh
#   3. service `db-init` (profils identity, board, attachment, notification et import) : client MariaDB en TCP (DB_HOST=database),
#      après les migrations Symfony, pour accorder les droits sur les tables de taskora.
#   (4. tests d'intégration de board-service : copié dans /docker-entrypoint-initdb.d/ d'un
#      conteneur Testcontainers APRÈS le schéma taskora généré, voir docs/ci/requests/backend.md §B6 ;
#      de même pour attachment-service, AttachmentDbPrivilegesIT, voir §AT4, et pour
#      notification-service, NotificationDbPrivilegesIT, voir §NT4.)
#
# Entrées (variables d'environnement, jamais affichées) :
#   MARIADB_ROOT_PASSWORD, MARIADB_DATABASE (défaut taskora), MARIADB_USER (défaut taskora),
#   IDENTITY_DB_PASSWORD (obligatoire), DB_HOST (facultatif : TCP au lieu du socket),
#   BOARD_DB_PASSWORD (facultatif : vide = compte board non créé ni modifié),
#   BOARD_GRANT_COMMENT_FILES (on | off, défaut off : INSERT sur taskora.attachment, T4 seulement),
#   ATTACHMENT_DB_PASSWORD (facultatif : vide = schéma et compte attachment ni créés ni modifiés),
#   NOTIFICATION_DB_PASSWORD (facultatif : vide = schéma et compte notification ni créés ni modifiés),
#   IMPORT_DB_PASSWORD (facultatif : vide = schéma et compte import ni créés ni modifiés),
#   BOARD_GRANT_TRELLO_IMPORT (on | off, défaut off : INSERT sur taskora.trello_import_file pour board,
#   import T1 ; tout rejeu sans « on » retire ce droit, comme BOARD_GRANT_COMMENT_FILES),
#   ATTACHMENT_GRANT_TRELLO_FILES (on | off, défaut off : droits par colonne sur taskora.card et
#   taskora.comment pour attachment, import T2 ; même règle de rejeu).
set -eu

: "${MARIADB_ROOT_PASSWORD:?MARIADB_ROOT_PASSWORD manquant}"
: "${IDENTITY_DB_PASSWORD:?IDENTITY_DB_PASSWORD manquant}"
APP_DB="${MARIADB_DATABASE:-taskora}"
APP_USER="${MARIADB_USER:-taskora}"
TEST_DB="${APP_DB}_test"

case "$APP_DB$APP_USER" in
  *[!a-zA-Z0-9_]*) echo "taskora-init: nom de base ou d'utilisateur invalide" >&2; exit 1 ;;
esac

# Mot de passe via MYSQL_PWD : jamais sur la ligne de commande (ps) ni dans la sortie.
export MYSQL_PWD="$MARIADB_ROOT_PASSWORD"
if [ -n "${DB_HOST:-}" ]; then
  set -- --host="$DB_HOST" --port="${DB_PORT:-3306}" --protocol=tcp
else
  set -- --protocol=socket
fi
CLIENT=mariadb
command -v "$CLIENT" >/dev/null 2>&1 || CLIENT=mysql

sql() { "$CLIENT" --no-defaults --skip-ssl -uroot "$@" ; }

# Attente du serveur (cas TCP / exec ; immédiat en initdb).
i=0
until echo 'SELECT 1' | sql "$@" >/dev/null 2>&1; do
  i=$((i + 1))
  [ "$i" -ge 60 ] && { echo "taskora-init: MariaDB injoignable" >&2; exit 1; }
  sleep 1
done

# Échappement SQL d'un mot de passe (\ et ').
sql_escape() { printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"; }
pw=$(sql_escape "$IDENTITY_DB_PASSWORD")
# Dans GRANT, « _ » est un joker : on l'échappe pour viser exactement la base de test.
test_db_grant=$(printf '%s' "$TEST_DB" | sed 's/_/\\_/g')

has_user_table=$(echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${APP_DB}' AND TABLE_NAME='user';" \
  | sql "$@" --batch --skip-column-names)
# Compte applicatif absent (conteneur lancé sans MARIADB_USER, ex. Testcontainers) : le GRANT sur
# la base de test échouerait (1133) ; il est alors sauté, le reste de l'init s'applique.
has_app_user=$(echo "SELECT COUNT(*) FROM mysql.user WHERE User='${APP_USER}' AND Host='%';" \
  | sql "$@" --batch --skip-column-names)

# board-migration.md §3 : DML sur les tables du tableau, lecture seule sur les autres.
BOARD_DML_TABLES="board board_list board_member invitation card card_assignee card_label label custom_field custom_field_value checklist_item comment activity"
BOARD_READ_TABLES="attachment trello_import_file"
BOARD_GRANT_COMMENT_FILES="${BOARD_GRANT_COMMENT_FILES:-off}"
case "$BOARD_GRANT_COMMENT_FILES" in
  on|off) ;;
  *) echo "taskora-init: BOARD_GRANT_COMMENT_FILES doit valoir on ou off" >&2; exit 1 ;;
esac
BOARD_GRANT_TRELLO_IMPORT="${BOARD_GRANT_TRELLO_IMPORT:-off}"
case "$BOARD_GRANT_TRELLO_IMPORT" in
  on|off) ;;
  *) echo "taskora-init: BOARD_GRANT_TRELLO_IMPORT doit valoir on ou off" >&2; exit 1 ;;
esac
board_tables_expected=0
board_tables_in=""
for t in user $BOARD_DML_TABLES $BOARD_READ_TABLES; do
  board_tables_expected=$((board_tables_expected + 1))
  board_tables_in="${board_tables_in:+$board_tables_in,}'$t'"
done
ATTACHMENT_GRANT_TRELLO_FILES="${ATTACHMENT_GRANT_TRELLO_FILES:-off}"
case "$ATTACHMENT_GRANT_TRELLO_FILES" in
  on|off) ;;
  *) echo "taskora-init: ATTACHMENT_GRANT_TRELLO_FILES doit valoir on ou off" >&2; exit 1 ;;
esac
has_board_tables=$(echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${APP_DB}' AND TABLE_NAME IN (${board_tables_in});" \
  | sql "$@" --batch --skip-column-names)

# attachment-migration.md §4.4 : les droits sur taskora ne sont émis que si les 7 tables ET toutes les
# colonnes visées existent. Un GRANT par colonne sur une colonne absente (1054) arrêterait la session
# SQL après le REVOKE : on contrôle donc avant d'émettre (sinon « OK partiel »).
ATTACHMENT_TABLES="attachment activity card board_list board board_member user"
ATTACHMENT_COLUMNS="attachment.name attachment.thumb_key attachment.preview_key
activity.card_id activity.actor_id activity.type activity.data activity.created_at
card.id card.board_id card.list_id card.deleted_at
board_list.id board_list.board_id board_list.deleted_at
board.id board.deleted_at
board_member.board_id board_member.user_id board_member.role
user.id user.email user.name user.avatar_color"
attachment_tables_expected=0
attachment_tables_in=""
for t in $ATTACHMENT_TABLES; do
  attachment_tables_expected=$((attachment_tables_expected + 1))
  attachment_tables_in="${attachment_tables_in:+$attachment_tables_in,}'$t'"
done
attachment_columns_expected=0
attachment_columns_in=""
for tc in $ATTACHMENT_COLUMNS; do
  attachment_columns_expected=$((attachment_columns_expected + 1))
  attachment_columns_in="${attachment_columns_in:+$attachment_columns_in,}('${tc%%.*}','${tc#*.}')"
done
has_attachment_tables=$(echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${APP_DB}' AND TABLE_NAME IN (${attachment_tables_in});" \
  | sql "$@" --batch --skip-column-names)
has_attachment_columns=$(echo "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='${APP_DB}' AND (TABLE_NAME, COLUMN_NAME) IN (${attachment_columns_in});" \
  | sql "$@" --batch --skip-column-names)
attachment_taskora_ready=0
if [ "$has_attachment_tables" = "$attachment_tables_expected" ] && [ "$has_attachment_columns" = "$attachment_columns_expected" ]; then
  attachment_taskora_ready=1
fi

# Import T2 (ordre de travail §4) : 6 colonnes de card et comment contrôlées avant d'émettre, à part : une
# colonne absente ne doit pas priver attachment de ses droits du §4.4.
attachment_trello_ready=0
has_trello_columns=$(echo "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='${APP_DB}' AND (TABLE_NAME, COLUMN_NAME) IN (('card','description'),('card','cover_attachment_id'),('card','cover'),('comment','id'),('comment','card_id'),('comment','content'));" \
  | sql "$@" --batch --skip-column-names)
if [ "$attachment_taskora_ready" = "1" ] && [ "$has_trello_columns" = "6" ]; then
  attachment_trello_ready=1
fi

# notification-migration.md §3 : mêmes règles, 6 tables et 14 colonnes contrôlées avant d'émettre.
NOTIFICATION_TABLES="notification push_subscription internal_event_receipt board card user"
NOTIFICATION_COLUMNS="notification.is_read
push_subscription.user_id push_subscription.p256dh push_subscription.auth push_subscription.device
push_subscription.last_success_at
board.id board.title
card.id card.board_id
user.id user.email user.name user.avatar_color"
notification_tables_expected=0
notification_tables_in=""
for t in $NOTIFICATION_TABLES; do
  notification_tables_expected=$((notification_tables_expected + 1))
  notification_tables_in="${notification_tables_in:+$notification_tables_in,}'$t'"
done
notification_columns_expected=0
notification_columns_in=""
for tc in $NOTIFICATION_COLUMNS; do
  notification_columns_expected=$((notification_columns_expected + 1))
  notification_columns_in="${notification_columns_in:+$notification_columns_in,}('${tc%%.*}','${tc#*.}')"
done
has_notification_tables=$(echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${APP_DB}' AND TABLE_NAME IN (${notification_tables_in});" \
  | sql "$@" --batch --skip-column-names)
has_notification_columns=$(echo "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='${APP_DB}' AND (TABLE_NAME, COLUMN_NAME) IN (${notification_columns_in});" \
  | sql "$@" --batch --skip-column-names)
notification_taskora_ready=0
if [ "$has_notification_tables" = "$notification_tables_expected" ] && [ "$has_notification_columns" = "$notification_columns_expected" ]; then
  notification_taskora_ready=1
fi

# I-ADR-2 (import-service) : mêmes règles, 4 tables et 12 colonnes contrôlées avant d'émettre.
IMPORT_TABLES="trello_import_file board board_member user"
IMPORT_COLUMNS="trello_import_file.status trello_import_file.error trello_import_file.attachment_id
board.id board.deleted_at
board_member.board_id board_member.user_id board_member.role
user.id user.name user.email"
import_tables_expected=0
import_tables_in=""
for t in $IMPORT_TABLES; do
  import_tables_expected=$((import_tables_expected + 1))
  import_tables_in="${import_tables_in:+$import_tables_in,}'$t'"
done
import_columns_expected=0
import_columns_in=""
for tc in $IMPORT_COLUMNS; do
  import_columns_expected=$((import_columns_expected + 1))
  import_columns_in="${import_columns_in:+$import_columns_in,}('${tc%%.*}','${tc#*.}')"
done
has_import_tables=$(echo "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='${APP_DB}' AND TABLE_NAME IN (${import_tables_in});" \
  | sql "$@" --batch --skip-column-names)
has_import_columns=$(echo "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='${APP_DB}' AND (TABLE_NAME, COLUMN_NAME) IN (${import_columns_in});" \
  | sql "$@" --batch --skip-column-names)
import_taskora_ready=0
if [ "$has_import_tables" = "$import_tables_expected" ] && [ "$has_import_columns" = "$import_columns_expected" ]; then
  import_taskora_ready=1
fi

{
  cat <<SQL
CREATE DATABASE IF NOT EXISTS identity CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'identity'@'%' IDENTIFIED BY '${pw}';
ALTER USER 'identity'@'%' IDENTIFIED BY '${pw}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'identity'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON identity.* TO 'identity'@'%';
CREATE DATABASE IF NOT EXISTS \`${TEST_DB}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
SQL
  if [ "$has_app_user" = "1" ]; then
    echo "GRANT ALL PRIVILEGES ON \`${test_db_grant}\`.* TO '${APP_USER}'@'%';"
  fi
  if [ "$has_user_table" = "1" ]; then
    # Projection U1-B + lecture pour la reprise. Jamais DELETE (cascades).
    echo "GRANT SELECT, INSERT, UPDATE ON \`${APP_DB}\`.\`user\` TO 'identity'@'%';"
  fi
  if [ -n "${BOARD_DB_PASSWORD:-}" ]; then
    bpw=$(sql_escape "$BOARD_DB_PASSWORD")
    cat <<SQL
CREATE DATABASE IF NOT EXISTS board CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'board'@'%' IDENTIFIED BY '${bpw}';
ALTER USER 'board'@'%' IDENTIFIED BY '${bpw}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'board'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON board.* TO 'board'@'%';
SQL
    # Droits sur taskora seulement quand toutes les tables existent (migrations Symfony passées).
    if [ "$has_board_tables" = "$board_tables_expected" ]; then
      for t in $BOARD_DML_TABLES; do
        echo "GRANT SELECT, INSERT, UPDATE, DELETE ON \`${APP_DB}\`.\`${t}\` TO 'board'@'%';"
      done
      # Jamais la colonne password (FA10).
      echo "GRANT SELECT (id, email, name, avatar_color, created_at) ON \`${APP_DB}\`.\`user\` TO 'board'@'%';"
      for t in $BOARD_READ_TABLES; do
        echo "GRANT SELECT ON \`${APP_DB}\`.\`${t}\` TO 'board'@'%';"
      done
      if [ "$BOARD_GRANT_COMMENT_FILES" = "on" ]; then
        # T4 seulement (B-ADR-6) : fichiers de commentaire.
        echo "GRANT INSERT ON \`${APP_DB}\`.\`attachment\` TO 'board'@'%';"
      fi
      if [ "$BOARD_GRANT_TRELLO_IMPORT" = "on" ]; then
        # Import T1 seulement (I-ADR-10) : fichiers « pending » d'un tableau importé.
        echo "GRANT INSERT ON \`${APP_DB}\`.\`trello_import_file\` TO 'board'@'%';"
      fi
    fi
  fi
  if [ -n "${ATTACHMENT_DB_PASSWORD:-}" ]; then
    apw=$(sql_escape "$ATTACHMENT_DB_PASSWORD")
    # REVOKE retire aussi les droits par colonne : une ré-exécution redonne exactement l'ensemble §4.4.
    cat <<SQL
CREATE DATABASE IF NOT EXISTS attachment CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'attachment'@'%' IDENTIFIED BY '${apw}';
ALTER USER 'attachment'@'%' IDENTIFIED BY '${apw}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'attachment'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON attachment.* TO 'attachment'@'%';
SQL
    if [ "$attachment_taskora_ready" = "1" ]; then
      cat <<SQL
GRANT SELECT, INSERT, DELETE ON \`${APP_DB}\`.\`attachment\` TO 'attachment'@'%';
GRANT UPDATE (name, thumb_key, preview_key) ON \`${APP_DB}\`.\`attachment\` TO 'attachment'@'%';
GRANT INSERT (card_id, actor_id, type, data, created_at) ON \`${APP_DB}\`.\`activity\` TO 'attachment'@'%';
GRANT SELECT (id, board_id, list_id, deleted_at) ON \`${APP_DB}\`.\`card\` TO 'attachment'@'%';
GRANT SELECT (id, board_id, deleted_at) ON \`${APP_DB}\`.\`board_list\` TO 'attachment'@'%';
GRANT SELECT (id, deleted_at) ON \`${APP_DB}\`.\`board\` TO 'attachment'@'%';
GRANT SELECT (board_id, user_id, role) ON \`${APP_DB}\`.\`board_member\` TO 'attachment'@'%';
GRANT SELECT (id, email, name, avatar_color) ON \`${APP_DB}\`.\`user\` TO 'attachment'@'%';
SQL
    fi
    if [ "$ATTACHMENT_GRANT_TRELLO_FILES" = "on" ] && [ "$attachment_trello_ready" = "1" ]; then
      # Import T2 seulement (I-ADR-15) : réécriture des liens et couverture pendant la copie.
      cat <<SQL
GRANT SELECT (description, cover_attachment_id), UPDATE (description, cover_attachment_id, cover) ON \`${APP_DB}\`.\`card\` TO 'attachment'@'%';
GRANT SELECT (id, card_id, content), UPDATE (content) ON \`${APP_DB}\`.\`comment\` TO 'attachment'@'%';
SQL
    fi
  fi
  if [ -n "${NOTIFICATION_DB_PASSWORD:-}" ]; then
    npw=$(sql_escape "$NOTIFICATION_DB_PASSWORD")
    # REVOKE retire aussi les droits par colonne : une ré-exécution redonne exactement l'ensemble §3.
    cat <<SQL
CREATE DATABASE IF NOT EXISTS notification CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'notification'@'%' IDENTIFIED BY '${npw}';
ALTER USER 'notification'@'%' IDENTIFIED BY '${npw}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'notification'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON notification.* TO 'notification'@'%';
SQL
    if [ "$notification_taskora_ready" = "1" ]; then
      cat <<SQL
GRANT SELECT, INSERT, DELETE ON \`${APP_DB}\`.\`notification\` TO 'notification'@'%';
GRANT UPDATE (is_read) ON \`${APP_DB}\`.\`notification\` TO 'notification'@'%';
GRANT SELECT, INSERT, DELETE ON \`${APP_DB}\`.\`push_subscription\` TO 'notification'@'%';
GRANT UPDATE (user_id, p256dh, auth, device, last_success_at) ON \`${APP_DB}\`.\`push_subscription\` TO 'notification'@'%';
GRANT SELECT, INSERT ON \`${APP_DB}\`.\`internal_event_receipt\` TO 'notification'@'%';
GRANT SELECT (id, title) ON \`${APP_DB}\`.\`board\` TO 'notification'@'%';
GRANT SELECT (id, board_id) ON \`${APP_DB}\`.\`card\` TO 'notification'@'%';
GRANT SELECT (id, email, name, avatar_color) ON \`${APP_DB}\`.\`user\` TO 'notification'@'%';
SQL
    fi
  fi
  if [ -n "${IMPORT_DB_PASSWORD:-}" ]; then
    impw=$(sql_escape "$IMPORT_DB_PASSWORD")
    # « import » est un mot réservé SQL : schéma toujours entre accents graves. REVOKE retire aussi les
    # droits par colonne : une ré-exécution redonne exactement l'ensemble d'I-ADR-2.
    cat <<SQL
CREATE DATABASE IF NOT EXISTS \`import\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'import'@'%' IDENTIFIED BY '${impw}';
ALTER USER 'import'@'%' IDENTIFIED BY '${impw}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'import'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON \`import\`.* TO 'import'@'%';
SQL
    if [ "$import_taskora_ready" = "1" ]; then
      cat <<SQL
GRANT SELECT, DELETE ON \`${APP_DB}\`.\`trello_import_file\` TO 'import'@'%';
GRANT UPDATE (status, error, attachment_id) ON \`${APP_DB}\`.\`trello_import_file\` TO 'import'@'%';
GRANT SELECT (id, deleted_at) ON \`${APP_DB}\`.\`board\` TO 'import'@'%';
GRANT SELECT (board_id, user_id, role) ON \`${APP_DB}\`.\`board_member\` TO 'import'@'%';
GRANT SELECT (id, name, email) ON \`${APP_DB}\`.\`user\` TO 'import'@'%';
SQL
    fi
  fi
  echo "FLUSH PRIVILEGES;"
} | sql "$@"

if [ "$has_user_table" = "1" ]; then
  echo "taskora-init: OK (schéma identity, compte identity, droits sur ${APP_DB}.user, base ${TEST_DB})"
else
  echo "taskora-init: OK partiel — ${APP_DB}.user n'existe pas encore (migrations Symfony) :"
  echo "taskora-init: droits sur ${APP_DB}.user à accorder en relançant ce script (service db-init)."
fi
if [ "$has_app_user" != "1" ]; then
  echo "taskora-init: compte ${APP_USER}@% absent (MARIADB_USER non défini ?) : droits sur ${TEST_DB} non accordés."
fi
if [ -z "${BOARD_DB_PASSWORD:-}" ]; then
  echo "taskora-init: BOARD_DB_PASSWORD absent : schéma et compte board ni créés ni modifiés."
elif [ "$has_board_tables" = "$board_tables_expected" ]; then
  echo "taskora-init: OK (schéma board, compte board, droits sur ${APP_DB} selon board-migration.md §3, fichiers de commentaire : ${BOARD_GRANT_COMMENT_FILES}, import Trello : ${BOARD_GRANT_TRELLO_IMPORT})"
else
  echo "taskora-init: OK partiel — tables de ${APP_DB} absentes (migrations Symfony) :"
  echo "taskora-init: droits du compte board sur ${APP_DB} à accorder en relançant ce script (service db-init)."
fi
if [ -z "${ATTACHMENT_DB_PASSWORD:-}" ]; then
  echo "taskora-init: ATTACHMENT_DB_PASSWORD absent : schéma et compte attachment ni créés ni modifiés."
elif [ "$attachment_taskora_ready" = "1" ] && [ "$ATTACHMENT_GRANT_TRELLO_FILES" = "on" ] && [ "$attachment_trello_ready" != "1" ]; then
  echo "taskora-init: OK partiel — colonnes de card ou comment absentes (${has_trello_columns}/6) : droits des fichiers Trello non accordés."
elif [ "$attachment_taskora_ready" = "1" ]; then
  echo "taskora-init: OK (schéma attachment, compte attachment, droits sur ${APP_DB} selon attachment-migration.md §4.4, fichiers Trello : ${ATTACHMENT_GRANT_TRELLO_FILES})"
else
  echo "taskora-init: OK partiel — tables ou colonnes de ${APP_DB} absentes (${has_attachment_tables}/${attachment_tables_expected} tables, ${has_attachment_columns}/${attachment_columns_expected} colonnes) :"
  echo "taskora-init: droits du compte attachment sur ${APP_DB} à accorder en relançant ce script (service db-init)."
fi
if [ -z "${NOTIFICATION_DB_PASSWORD:-}" ]; then
  echo "taskora-init: NOTIFICATION_DB_PASSWORD absent : schéma et compte notification ni créés ni modifiés."
elif [ "$notification_taskora_ready" = "1" ]; then
  echo "taskora-init: OK (schéma notification, compte notification, droits sur ${APP_DB} selon notification-migration.md §3)"
else
  echo "taskora-init: OK partiel — tables ou colonnes de ${APP_DB} absentes (${has_notification_tables}/${notification_tables_expected} tables, ${has_notification_columns}/${notification_columns_expected} colonnes) :"
  echo "taskora-init: droits du compte notification sur ${APP_DB} à accorder en relançant ce script (service db-init)."
fi
if [ -z "${IMPORT_DB_PASSWORD:-}" ]; then
  echo "taskora-init: IMPORT_DB_PASSWORD absent : schéma et compte import ni créés ni modifiés."
elif [ "$import_taskora_ready" = "1" ]; then
  echo "taskora-init: OK (schéma import, compte import, droits sur ${APP_DB} selon I-ADR-2)"
else
  echo "taskora-init: OK partiel — tables ou colonnes de ${APP_DB} absentes (${has_import_tables}/${import_tables_expected} tables, ${has_import_columns}/${import_columns_expected} colonnes) :"
  echo "taskora-init: droits du compte import sur ${APP_DB} à accorder en relançant ce script (service db-init)."
fi
