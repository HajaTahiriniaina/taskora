#!/usr/bin/env bash
# Copies hors site de la base, chiffrées sur le serveur avant l'envoi (restic), SUR LE SERVEUR
# (docs/production.md). Dépôt S3 ou compatible, hors du serveur : BACKUP_* du .env.
# Usage : deploy/sauvegarde.sh initialiser        une seule fois : crée le dépôt chiffré
#         deploy/sauvegarde.sh envoyer            copie, puis nettoyage selon la rétention
#         deploy/sauvegarde.sh lister
#         deploy/sauvegarde.sh recuperer [copie]  sans argument : la dernière ; rien n'est restauré
#         deploy/sauvegarde.sh verifier           restaure la dernière copie dans une base jetable
#         deploy/sauvegarde.sh restaurer-fichiers [copie]   STORAGE_DRIVER=local : remet les fichiers joints
#                                                 manquants, n'en efface aucun
# Une copie contient la base, legal.json, la version déployée et, avec STORAGE_DRIVER=local, les fichiers
# joints (avec s3, ils sont protégés par les versions de leur bucket). JAMAIS le .env : à garder hors du serveur,
# avec BACKUP_PASSWORD, sans lequel aucune copie n'est lisible.
set -euo pipefail

# Lues par commun.sh.
# shellcheck disable=SC2034
TOOL=sauvegarde JOURNAL=sauvegardes.log
# shellcheck source=deploy/commun.sh
. "$(dirname "$0")/commun.sh"

RESTIC_IMAGE=restic/restic:0.20.0@sha256:93999df80d4ac6cb148e82d2ef1fe6a81996f17ff535e772723538211b31555a
STEP=controle
WORK=""
CONTAINER=""
SIGNAL=""
# Compte et montages de restic : celui de l'appelant, sauf pour le volume des fichiers joints.
RUN_AS=(--user "$(id -u):$(id -g)")

on_exit() {
  local code=$?
  # Un second Ctrl-C n'interrompt pas l'effacement des fichiers en clair.
  trap '' INT TERM HUP
  [ -z "$CONTAINER" ] || docker rm -f -v "$CONTAINER" > /dev/null 2>&1 || true
  [ -z "$WORK" ] || rm -rf "${WORK:?}" || true
  if [ "$code" -ne 0 ] && [ -n "$ACTION" ]; then
    echo "sauvegarde: ÉCHEC de « $ACTION » à l'étape « $STEP »." >&2
    if [ -n "$SIGNAL" ]; then
      journal "echec:$STEP" || true
      signal echec "$ACTION : échec à l'étape $STEP" || true
    fi
  fi
  exit "$code"
}

signal() { # ok | echec, texte
  local url
  url="$(get BACKUP_PING_URL)"
  if [ -z "$url" ]; then
    echo "sauvegarde: ATTENTION : BACKUP_PING_URL vide, personne n'est prévenu." >&2
  elif ! ping_url_valid "$url"; then
    echo "sauvegarde: BACKUP_PING_URL invalide, signal non envoyé." >&2
    return 1
  elif ! ping_url "$url" "$1" "$2"; then
    echo "sauvegarde: signal non reçu par le service d'alerte." >&2
    return 1
  fi
}

# Dossier de travail (700) : secrets du dépôt et données en clair, effacé à toute sortie. Un reste ne vient
# que d'une coupure de courant.
prepare() {
  local name missing=""
  need_tools docker jq curl gzip flock
  [ -f "$ROOT/.env" ] || die ".env absent"
  load_env "$ROOT/.env"
  for name in BACKUP_S3_REPOSITORY BACKUP_S3_ACCESS_KEY_ID BACKUP_S3_SECRET_ACCESS_KEY BACKUP_PASSWORD; do
    [ -n "$(get "$name")" ] || missing="$missing $name"
  done
  [ -z "$missing" ] || die "sauvegarde hors site non configurée, absent du .env :$missing"
  find "$STATE" -maxdepth 1 -type d -name 'temporaire.??????' -mmin +1440 -exec rm -rf {} +
  WORK="$(mktemp -d "$STATE/temporaire.XXXXXX")"
  mkdir "$WORK/secrets" "$WORK/donnees"
  # Par fichiers : ni ligne de commande, ni « docker inspect ».
  get BACKUP_S3_REPOSITORY > "$WORK/secrets/depot"
  get BACKUP_PASSWORD > "$WORK/secrets/mot-de-passe"
  printf '[default]\naws_access_key_id = %s\naws_secret_access_key = %s\n' \
    "$(get BACKUP_S3_ACCESS_KEY_ID)" "$(get BACKUP_S3_SECRET_ACCESS_KEY)" > "$WORK/secrets/aws"
}

# Sans journal Docker : « dump » écrit la base en clair sur sa sortie.
restic() {
  local code=0
  docker run --rm "${RUN_AS[@]}" --read-only --tmpfs /tmp --cap-drop ALL \
    --security-opt no-new-privileges --memory 1g --log-driver none --hostname taskora \
    -v "$WORK/secrets:/secrets:ro" -v "$WORK/donnees:/donnees:ro" \
    -e RESTIC_REPOSITORY_FILE=/secrets/depot -e RESTIC_PASSWORD_FILE=/secrets/mot-de-passe \
    -e AWS_SHARED_CREDENTIALS_FILE=/secrets/aws -e "AWS_DEFAULT_REGION=$(get BACKUP_S3_REGION)" \
    "$RESTIC_IMAGE" --no-cache "$@" || code=$?
  case "$code" in
    0) ;;
    10) die "dépôt absent : deploy/sauvegarde.sh initialiser (ou BACKUP_S3_REPOSITORY à corriger)" ;;
    11) die "dépôt verrouillé par une autre opération" ;;
    12) die "mot de passe du dépôt refusé (BACKUP_PASSWORD)" ;;
    *) die "dépôt hors site injoignable, refusé ou abîmé (restic, code $code)" ;;
  esac
}

# Tables de toutes les bases, et nombre de lignes des principales. Lancé dans la base réelle, puis dans la
# base jetable.
# shellcheck disable=SC2016 # développé dans le conteneur
RELEVE='set -e
export MYSQL_PWD="$MARIADB_ROOT_PASSWORD"
q() { mariadb -uroot -N -B -e "$1"; }
sys="\"information_schema\",\"performance_schema\",\"sys\",\"mysql\""
q "SELECT CONCAT(\"table \", table_schema, \".\", table_name) FROM information_schema.tables WHERE table_schema NOT IN ($sys) ORDER BY 1"
main="$(q "SELECT CONCAT(table_schema, \".\", table_name) FROM information_schema.tables WHERE table_schema NOT IN ($sys) AND table_name IN (\"user_account\",\"user\",\"board\",\"board_list\",\"card\",\"comment\",\"attachment\") ORDER BY 1")"
[ -n "$main" ]
for t in $main; do n="$(q "SELECT COUNT(*) FROM $t")"; echo "lignes $t $n"; done'

legal_file() {
  local legal
  legal="$(get TASKORA_LEGAL_FILE)"
  case "$legal" in /*) ;; *) legal="$ROOT/$legal" ;; esac
  printf '%s' "$legal"
}

# Volume des fichiers joints (STORAGE_DRIVER=local). Ils appartiennent au compte du service : root, avec les
# seuls droits de lire, ou de remettre des fichiers.
mount_files() { # ro | rw
  local volume
  volume="$(docker compose config --format json | jq -r '.volumes.uploads.name // empty')"
  if [ -z "$volume" ] || ! docker volume inspect "$volume" > /dev/null 2>&1; then
    die "volume des fichiers joints introuvable (déployer d'abord)"
  fi
  if [ "$1" = ro ]; then
    RUN_AS=(--user 0:0 --cap-add DAC_READ_SEARCH -v "$volume:/fichiers:ro")
  else
    RUN_AS=(--user 0:0 --cap-add DAC_READ_SEARCH --cap-add DAC_OVERRIDE --cap-add CHOWN --cap-add FOWNER
      -v "$volume:/fichiers")
  fi
}
local_files() { [ "$(get STORAGE_DRIVER)" = local ]; }
snapshot() { # copie voulue ; rend sa description JSON
  [[ "$1" =~ ^(latest|[0-9a-f]{8,64})$ ]] || die "identifiant de copie invalide (deploy/sauvegarde.sh lister)"
  restic snapshots --json --host taskora --tag taskora "$1" | jq -c '.[-1] // empty'
}
with_files() { jq -e '(.paths // []) | index("/fichiers") != null' <<< "$1" > /dev/null; }

begin() { # action
  SIGNAL=oui
  in_service
  TARGET="$TASKORA_SHA"
  STEP=verrou
  lock "${TASKORA_LOCK_WAIT:-900}" || die "une autre opération est en cours ($(read_state operation))"
}

initialiser() {
  STEP=depot
  restic init
  say "dépôt créé. Garder BACKUP_PASSWORD et le .env HORS du serveur : sans eux, aucune copie n'est lisible."
}

envoyer() {
  local daily weekly monthly paths=(/donnees)
  begin
  daily="$(number BACKUP_KEEP_DAILY 7)"
  weekly="$(number BACKUP_KEEP_WEEKLY 4)"
  monthly="$(number BACKUP_KEEP_MONTHLY 3)"
  STEP=base
  docker compose exec -T database sh -c "$RELEVE" > "$WORK/donnees/releve-avant" || die "base illisible"
  dump_database > "$WORK/donnees/base.sql" || die "copie de la base en échec (base arrêtée, disque plein ?)"
  complete_dump < "$WORK/donnees/base.sql" || die "copie de la base incomplète : rien n'est envoyé"
  docker compose exec -T database sh -c "$RELEVE" > "$WORK/donnees/releve-apres" || die "base illisible"
  cat "$(legal_file)" > "$WORK/donnees/legal.json" || die "legal.json illisible"
  printf '%s\n' "$TARGET" > "$WORK/donnees/version"
  STEP=envoi
  if local_files; then
    mount_files ro
    paths+=(/fichiers)
  fi
  restic backup --quiet --host taskora --tag taskora --tag "$TARGET" "${paths[@]}"
  write_state derniere-copie "$(date +%s)"
  say "copie envoyée"
  # Seulement après un envoi réussi : une panne n'efface jamais les bonnes copies.
  STEP=nettoyage
  restic unlock --quiet
  restic forget --quiet --host taskora --tag taskora --group-by host \
    --keep-last 4 --keep-daily "$daily" --keep-weekly "$weekly" --keep-monthly "$monthly" --prune
  rotate_local
  STEP=signal
  journal ok
  signal ok "copie envoyée" || exit 1
}

lister() {
  STEP=depot
  restic snapshots --host taskora --tag taskora
}

recuperer() { # [identifiant]
  local copy id out file
  STEP=depot
  copy="$(snapshot "${1:-latest}")"
  [ -n "$copy" ] || die "copie introuvable (deploy/sauvegarde.sh lister)"
  id="$(jq -r .short_id <<< "$copy")"
  STEP=recuperation
  out="$STATE/recuperation-$id"
  mkdir -p "$out"
  rm -f "$out/base.sql.gz"
  for file in legal.json version; do restic dump "$id" "/donnees/$file" > "$out/$file"; done
  restic dump "$id" /donnees/base.sql | gzip > "$out/base.sql.gz.part"
  gzip -dc "$out/base.sql.gz.part" | complete_dump \
    || { rm -f "$out/base.sql.gz.part"; die "copie $id incomplète : en choisir une autre"; }
  mv "$out/base.sql.gz.part" "$out/base.sql.gz"
  say "copie $id récupérée dans $out (données personnelles, à effacer après usage)"
  echo "Serveur neuf seulement : remettre legal.json en place, puis deploy/taskora.sh deploy $(cat "$out/version")"
  echo "Restaurer (REMPLACE le contenu de la base) : deploy/taskora.sh restore $out/base.sql.gz --oui"
  if with_files "$copy"; then echo "Puis remettre les fichiers joints : deploy/sauvegarde.sh restaurer-fichiers $id"; fi
}

restaurer_fichiers() { # [identifiant]
  local copy id
  local_files || die "fichiers joints sur S3 : ils ne sont pas dans les copies, voir deploy/s3/retablir.sh"
  in_service
  STEP=verrou
  lock "${TASKORA_LOCK_WAIT:-900}" || die "une autre opération est en cours ($(read_state operation))"
  STEP=depot
  copy="$(snapshot "${1:-latest}")"
  [ -n "$copy" ] || die "copie introuvable (deploy/sauvegarde.sh lister)"
  id="$(jq -r .short_id <<< "$copy")"
  with_files "$copy" || die "la copie $id ne contient pas les fichiers joints"
  STEP=fichiers
  mount_files rw
  restic restore "$id:/fichiers" --target /fichiers --overwrite if-changed
  say "fichiers joints de la copie $id remis en place"
}

# Tables identiques ; chaque nombre de lignes entre ceux relevés juste avant et juste après la copie.
compare() { # dossier contenant releve-avant, releve-apres et releve-restaure
  [ -s "$1/releve-avant" ] && [ -s "$1/releve-restaure" ] || die "relevé vide"
  cmp -s <(grep '^table ' "$1/releve-avant") <(grep '^table ' "$1/releve-restaure") \
    || die "les tables restaurées diffèrent de celles copiées"
  awk '
    $1 != "lignes" { next }
    FILENAME == ARGV[1] { before[$2] = $3; next }
    FILENAME == ARGV[2] { after[$2] = $3; next }
    { seen[$2] = $3 }
    END {
      for (t in before) {
        n++
        min = before[t]; max = after[t]
        if (min + 0 > max + 0) { min = after[t]; max = before[t] }
        if (!(t in seen) || !(t in after) || seen[t] + 0 < min + 0 || seen[t] + 0 > max + 0) {
          print "sauvegarde: " t " : " seen[t] " lignes restaurées, attendu de " min " à " max; bad = 1
        }
      }
      exit (bad || !n)
    }' "$1/releve-avant" "$1/releve-apres" "$1/releve-restaure" >&2 \
    || die "le nombre de lignes restaurées ne correspond pas"
}

verifier() {
  local dir="$WORK/verification" image file url try
  begin
  STEP=depot
  restic check --read-data --quiet
  if local_files; then
    with_files "$(snapshot latest)" || die "la dernière copie ne contient pas les fichiers joints"
  fi
  STEP=recuperation
  mkdir "$dir"
  for file in base.sql releve-avant releve-apres; do
    restic dump --host taskora --tag taskora latest "/donnees/$file" > "$dir/$file"
  done
  complete_dump < "$dir/base.sql" || die "dernière copie incomplète"
  STEP=base-jetable
  image="$(docker compose config --format json | jq -r '.services.database.image')"
  CONTAINER="taskora-verification-$$"
  # Ni réseau, ni port, ni secret : jointe par « docker exec », détruite avec son volume à toute sortie.
  docker run -d --name "$CONTAINER" --network none --memory 1g -e MARIADB_ROOT_PASSWORD=jetable "$image" \
    --character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci > /dev/null
  for try in $(seq 1 60); do
    if docker exec "$CONTAINER" healthcheck.sh --connect --innodb_initialized > /dev/null 2>&1; then break; fi
    [ "$try" != 60 ] || die "la base jetable ne démarre pas"
    sleep 2
  done
  # shellcheck disable=SC2016 # développée dans le conteneur
  docker exec -i "$CONTAINER" sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot' < "$dir/base.sql" \
    || die "la dernière copie ne se restaure pas"
  docker exec "$CONTAINER" sh -c "$RELEVE" > "$dir/releve-restaure" || die "base restaurée illisible"
  STEP=comparaison
  compare "$dir"
  url="$(get BACKUP_CHECK_FILE_URL)"
  if [ -n "$url" ]; then
    STEP=fichier
    printf 'url = "%s"\n' "$url" | curl -fsSL --max-time 30 --retry 2 -o /dev/null --config - 2> /dev/null \
      || die "fichier joint de contrôle illisible (BACKUP_CHECK_FILE_URL)"
  fi
  write_state derniere-verification "$(date +%s)"
  journal ok
  # Aucun signal : un succès ici masquerait un envoi en panne. L'âge de la vérification est surveillé.
  say "dernière copie restaurée et comparée : $(grep -c '^table ' "$dir/releve-restaure") tables"
}

main() {
  local command="${1:-}" usage="usage : deploy/sauvegarde.sh initialiser|envoyer|lister|recuperer [copie]|verifier|restaurer-fichiers [copie]"
  [ "$#" -eq 0 ] || shift
  case "$command" in
    initialiser | envoyer | lister | verifier) [ "$#" -eq 0 ] || die "$usage" ;;
    recuperer | restaurer-fichiers) [ "$#" -le 1 ] || die "$usage" ;;
    *) die "$usage" ;;
  esac
  cd "$ROOT"
  umask 077
  mkdir -p "$STATE"
  trap on_exit EXIT
  trap 'exit 130' INT TERM HUP
  ACTION="$command"
  prepare
  "${command//-/_}" "$@"
}

main "$@"; exit
