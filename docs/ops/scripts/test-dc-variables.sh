#!/bin/bash
# Tests de dc-variables.sh sur des fichiers factices, sans Docker. Aucun secret réel : tout est dans un
# dossier temporaire créé ici. Usage : test-dc-variables.sh   ; code 0 si tout est vert.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-dc-variables.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
# GNU (CI) ou BSD (macOS) : « stat -f » a un autre sens sous GNU.
mode() { if stat --version > /dev/null 2>&1; then stat -c '%a' "$1"; else stat -f '%Lp' "$1"; fi; }
valeur() { sed -n "s/^$2=//p" "$1/checkout/.env"; }
nb() { grep -c "^$2=" "$1/checkout/.env"; }

SECRETS="ATTACHMENT_DB_PASSWORD INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION"
SECRETS_IMPORT="IMPORT_DB_PASSWORD INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT"

cas() { # cas NOM CONTENU_INITIAL ARGS... : $C, $R (code), $G (sortie)
  C="$T/$1"
  mkdir -p "$C/checkout" "$C/home"
  printf '%s' "$2" > "$C/checkout/.env"
  chmod 600 "$C/checkout/.env"
  cp "$C/checkout/.env" "$C/avant"
  shift 2
  lance "$@"
}
lance() {
  G=$(HOME="$C/home" TASKORA_PROJECT=taskora-dc-test TASKORA_CHECKOUT="$C/checkout" bash "$OPS/dc-variables.sh" "$@" 2>&1)
  R=$?
}
prefixe_intact() { [ "$(head -c "$(wc -c < "$C/avant")" "$C/checkout/.env" | cksum)" = "$(cksum < "$C/avant")" ]; }
sans_secret_affiche() {
  local n v r=0
  for n in $SECRETS $SECRETS_IMPORT; do
    v=$(valeur "$C" "$n")
    [ -z "$v" ] || case "$G" in *"$v"*) r=1 ;; esac
  done
  [ "$r" = 0 ] && ok "$1 : aucune valeur affichée" || bad "$1 : une valeur est affichée"
}

# Sans saut de ligne final : la dernière ligne existante ne doit pas être collée à la première ajoutée.
cas s3 'DB_PASSWORD=factice
WEB_PORT=8080' s3 avec-import
expect "s3 avec import, code" "$R" 0
prefixe_intact && ok "lignes existantes intactes" || bad "lignes existantes modifiées"
expect "dernière ligne existante non collée" "$(valeur "$C" WEB_PORT)" 8080
for n in $SECRETS $SECRETS_IMPORT; do
  v=$(valeur "$C" "$n")
  expect "$n : une ligne" "$(nb "$C" "$n")" 1
  case "$v" in *[!0-9a-f]*) bad "$n : pas hexadécimal" ;; *) expect "$n : 64 caractères" "${#v}" 64 ;; esac
done
expect "secrets tous distincts" "$(for n in $SECRETS $SECRETS_IMPORT; do valeur "$C" "$n"; done | sort -u | wc -l | tr -d ' ')" 6
expect NOTIFICATION_INTERNAL_URL "$(valeur "$C" NOTIFICATION_INTERNAL_URL)" http://web:8088
expect STORAGE_INTERNAL_URL "$(valeur "$C" STORAGE_INTERNAL_URL)" http://web:8088
expect BOARD_GRANT_COMMENT_FILES "$(valeur "$C" BOARD_GRANT_COMMENT_FILES)" on
expect BOARD_GRANT_TRELLO_IMPORT "$(valeur "$C" BOARD_GRANT_TRELLO_IMPORT)" on
expect ATTACHMENT_GRANT_TRELLO_FILES "$(valeur "$C" ATTACHMENT_GRANT_TRELLO_FILES)" on
expect STORAGE_DRIVER "$(valeur "$C" STORAGE_DRIVER)" s3
expect "COMPOSE_FILE jamais écrit" "$(nb "$C" COMPOSE_FILE)" 0
expect "clé S3 jamais générée" "$(nb "$C" ATTACHMENT_AWS_SECRET_ACCESS_KEY)" 0
case "$G" in *ATTACHMENT_AWS_SECRET_ACCESS_KEY*) ok "variables S3 à poser à la main listées" ;; *) bad "variables S3 non listées" ;; esac
S=$(find "$C/home/taskora-backups/deploiement-commun" -name 'env-avant-*' 2> /dev/null)
expect "une sauvegarde" "$(printf '%s\n' "$S" | grep -c env-avant-)" 1
expect "sauvegarde en 0600" "$(mode "$S")" 600
expect "sauvegarde identique à l'avant" "$(cksum < "$S")" "$(cksum < "$C/avant")"
expect ".env reste en 0600" "$(mode "$C/checkout/.env")" 600
sans_secret_affiche s3

# Second lancement : tout est refusé, rien ne change.
cp "$C/checkout/.env" "$C/apres1"
lance s3 avec-import
expect "second lancement, code" "$R" 3
expect "second lancement : fichier inchangé" "$(cksum < "$C/checkout/.env")" "$(cksum < "$C/apres1")"
case "$G" in *"REFUS ATTACHMENT_DB_PASSWORD"*) ok "refus nommé" ;; *) bad "refus non nommé" ;; esac
sans_secret_affiche "second lancement"

# Production réelle : notification exige déjà ce secret depuis T0. Il est gardé, sans compter comme un refus.
cas t0 'INTERNAL_SECRET_BOARD_TO_NOTIFICATION=0000000000000000000000000000000000000000000000000000000000000000
' s3 avec-import
expect "secret de notification déjà posé, code" "$R" 0
expect "secret de notification non doublé" "$(nb "$C" INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" 1
prefixe_intact && ok "ligne existante intacte" || bad "ligne existante modifiée"
case "$G" in *"INTERNAL_SECRET_BOARD_TO_NOTIFICATION : déjà posé"*) ok "signalé" ;; *) bad "non signalé" ;; esac

cas local 'export INTERNAL_SECRET_BOARD_TO_NOTIFICATION=deja
 ATTACHMENT_DB_PASSWORD=
' local sans-import
expect "local sans import avec clés déjà là, code" "$R" 3
expect "clé « export » non doublée" "$(nb "$C" INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" 0
expect "clé vide indentée non doublée" "$(nb "$C" ATTACHMENT_DB_PASSWORD)" 0
expect "les autres clés ajoutées" "$(nb "$C" INTERNAL_SECRET_BOARD_TO_ATTACHMENT)" 1
expect STORAGE_DRIVER "$(valeur "$C" STORAGE_DRIVER)" local
# Plan d'import du 27/12 : sans import, les deux secrets sont posés quand même (board n'aura pas à être recréé),
# mais ni le mot de passe de base ni le droit.
for n in INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT; do expect "sans import : $n posé" "$(nb "$C" "$n")" 1; done
for n in IMPORT_DB_PASSWORD BOARD_GRANT_TRELLO_IMPORT ATTACHMENT_GRANT_TRELLO_FILES; do expect "sans import : $n absent" "$(nb "$C" "$n")" 0; done
prefixe_intact && ok "lignes existantes intactes" || bad "lignes existantes modifiées"

cas dry 'DB_PASSWORD=factice
' local avec-import
C="$T/dry2"
mkdir -p "$C/checkout" "$C/home"
printf 'DB_PASSWORD=factice\n' > "$C/checkout/.env"
cp "$C/checkout/.env" "$C/avant"
DRY=1 lance local avec-import
expect "DRY, code" "$R" 0
expect "DRY : fichier inchangé" "$(cksum < "$C/checkout/.env")" "$(cksum < "$C/avant")"

cas usage 'DB_PASSWORD=factice
' s3
expect "argument manquant, code" "$R" 2
expect "argument manquant : fichier inchangé" "$(cksum < "$C/checkout/.env")" "$(cksum < "$C/avant")"
C="$T/absent"
mkdir -p "$C/checkout" "$C/home"
lance local sans-import
expect ".env absent, code" "$R" 1
[ ! -e "$C/checkout/.env" ] && ok ".env absent non créé" || bad ".env créé"

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "dc-variables : tout vert" || echo "dc-variables : ROUGE"
exit "$ko"
