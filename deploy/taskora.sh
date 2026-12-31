#!/usr/bin/env bash
# Déploiement, retour et restauration, SUR LE SERVEUR (docs/production.md). Aucun workflow ne l'appelle
# sur un serveur.
# Usage : deploy/taskora.sh deploy <sha complet>
#         deploy/taskora.sh rollback [sha]        sans argument : la dernière version qui marchait
#         deploy/taskora.sh backup
#         deploy/taskora.sh restore <fichier.sql.gz> --oui
#         deploy/taskora.sh status
#         deploy/taskora.sh compose <arguments de docker compose>
# État (version en service et précédente, journal, sauvegardes) : var/ (TASKORA_STATE_DIR).
# Le corps est lu en entier avant de s'exécuter (dernière ligne) : « git checkout » remplace ce fichier.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
STATE="${TASKORA_STATE_DIR:-$ROOT/var}"
ACTION=""
TARGET=""
STEP=""
RESTORE_HEAD=""
LOCKED=""

say() { echo "taskora: $*"; }
die() {
  echo "taskora: ERREUR : $*" >&2
  exit 1
}
read_state() { if [ -f "$STATE/$1" ]; then cat "$STATE/$1"; fi; }
write_state() {
  printf '%s\n' "$2" > "$STATE/$1.tmp"
  mv -f "$STATE/$1.tmp" "$STATE/$1"
}
journal() { # résultat
  printf '%s %s %s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$ACTION" "${TARGET:--}" "$1" >> "$STATE/deploiements.log"
}

# Toute sortie en échec : journal, commande de retour, version du dépôt remise si rien n'a changé.
on_exit() {
  local code=$?
  if [ "$code" -ne 0 ] && [ -n "$ACTION" ]; then
    journal "echec:${STEP:-controle}" || true
    echo "taskora: ÉCHEC de « $ACTION » à l'étape « ${STEP:-controle} »." >&2
    if [ -n "$RESTORE_HEAD" ]; then
      git -C "$ROOT" checkout -q "$RESTORE_HEAD" || echo "taskora: version du dépôt non remise." >&2
      echo "taskora: aucun conteneur n'a été modifié." >&2
    fi
    echo "taskora: pour revenir à la dernière version qui marchait : deploy/taskora.sh rollback" >&2
  fi
  [ -z "$LOCKED" ] || rmdir "$STATE/verrou" 2> /dev/null || true
}

begin() { # action cible
  ACTION="$1"
  TARGET="$2"
  mkdir "$STATE/verrou" 2> /dev/null \
    || { ACTION=""; die "une autre opération est en cours (sinon, supprimer $STATE/verrou)"; }
  LOCKED=oui
}

prerequisites() {
  local tool version
  for tool in docker git jq curl gzip; do
    command -v "$tool" > /dev/null || die "$tool est nécessaire"
  done
  version="$(docker compose version --short)" || die "docker compose absent"
  version="${version#v}"
  [ "$(printf '%s\n' 2.24.4 "$version" | sort -V | head -n 1)" = 2.24.4 ] \
    || die "docker compose $version : 2.24.4 au moins"
  [ -f "$ROOT/.env" ] || die ".env absent (.env.production.example)"
}

# Place le dépôt sur le SHA demandé ; la version quittée est remise en cas d'échec avant tout changement.
checkout() { # sha
  [[ "$1" =~ ^[0-9a-f]{40}$ ]] || die "SHA complet (40 caractères) attendu"
  git diff --quiet HEAD -- || die "des fichiers suivis par git sont modifiés sur le serveur"
  local before
  before="$(git rev-parse HEAD)"
  if ! git cat-file -e "$1^{commit}" 2> /dev/null; then
    git fetch -q origin || die "git fetch impossible"
  fi
  git checkout -q --detach "$1" || die "SHA inconnu : $1"
  RESTORE_HEAD="$before"
  [ -f docker-compose.images.yml ] || die "ce SHA précède le déploiement par images"
  export TASKORA_SHA="$1"
}

# Services qui restent en marche, hors base : ceux qu'un retour peut recréer sans toucher aux données.
app_services() {
  docker compose config --format json \
    | jq -r '.services | to_entries[] | select(.value.restart != "no" and .key != "database") | .key'
}

wait_services() { # services…
  local service id state deadline=$((SECONDS + 600))
  for service in "$@"; do
    while :; do
      id="$(docker compose ps -q "$service")"
      state=""
      [ -z "$id" ] || state="$(docker inspect -f '{{.State.Status}}/{{if .State.Health}}{{.State.Health.Status}}{{else}}healthy{{end}}' "$id")"
      [ "$state" != running/healthy ] || break
      [ "$SECONDS" -lt "$deadline" ] || die "le service $service n'est pas prêt après 10 min (${state:-absent})"
      sleep 3
    done
  done
}

# /api/ par la gateway et limite de connexion active : le fichier d'amonts persiste d'une version à l'autre.
switches() {
  local seen="" try
  for try in 1 2 3 4 5 6; do
    if docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=gateway:8080 GATEWAY_LOGIN_LIMIT=on > /dev/null; then
      seen="$(docker compose exec -T web taskora-upstream show)" || seen=""
      break
    fi
    [ "$try" = 6 ] || sleep 5
  done
  case "$seen" in
    *API_GATEWAY_UPSTREAM=gateway:8080*) ;;
    *) die "impossible de faire passer /api/ par la gateway" ;;
  esac
  case "$seen" in *GATEWAY_LOGIN_LIMIT=on*) ;; *) die "limite de connexion non activée" ;; esac
}

verify() {
  local config domain acme legal served try options
  config="$(docker compose config --format json)"
  domain="$(jq -r '.services.caddy.environment.TASKORA_DOMAIN' <<< "$config")"
  acme="$(jq -r '.services.caddy.environment.TASKORA_ACME_EMAIL' <<< "$config")"
  legal="$(jq -r '.services.web.volumes[] | select(.target == "/usr/share/nginx/html/legal.json") | .source' <<< "$config")"
  options=(-fsS --max-time 10 --resolve "$domain:443:127.0.0.1")
  [ "$acme" != internal ] || options+=(-k)
  served="$(mktemp)"
  for try in $(seq 1 60); do
    if curl "${options[@]}" -o /dev/null "https://$domain/api/health" 2> /dev/null \
      && curl "${options[@]}" -o /dev/null "https://$domain/" 2> /dev/null \
      && curl "${options[@]}" -o "$served" "https://$domain/legal.json" 2> /dev/null \
      && cmp -s "$legal" "$served"; then
      rm -f "$served"
      say "vérifié : site, API et legal.json répondent en HTTPS"
      return 0
    fi
    [ "$try" = 60 ] || sleep 3
  done
  rm -f "$served"
  die "le site ne répond pas correctement en HTTPS (certificat, DNS, legal.json ?)"
}

start_apps() { # services applicatifs…
  # Caddy et web montent des fichiers du dépôt ou du serveur : toujours recréés pour relire leur contenu.
  docker compose up -d --no-deps --force-recreate web caddy
  wait_services database "$@"
  switches
  STEP=verification
  verify
}

success() {
  local current
  current="$(read_state courant)"
  if [ "$TARGET" != "$current" ]; then
    [ -z "$current" ] || write_state precedent "$current"
    write_state courant "$TARGET"
  fi
  rm -f "$STATE/echec"
  journal ok
  say "$ACTION réussi : $TARGET"
}

# Une tâche unique par commande : les migrations jouées sont bien celles de la version demandée.
migrate() {
  STEP=migration
  docker compose run --rm -T db-schema
  docker compose run --rm -T --no-deps db-init
}

DUMP='set -e
export MYSQL_PWD="$MARIADB_ROOT_PASSWORD"
dbs="$(mariadb -uroot -N -B -e "SELECT schema_name FROM information_schema.schemata WHERE schema_name NOT IN (\"information_schema\",\"performance_schema\",\"sys\",\"mysql\")")"
[ -n "$dbs" ]
exec mariadb-dump -uroot --single-transaction --routines --events --triggers --hex-blob --add-drop-database --databases $dbs'

backup() { # étiquette
  local file last
  mkdir -p "$STATE/sauvegardes"
  chmod 700 "$STATE/sauvegardes"
  file="$STATE/sauvegardes/$(date -u +%Y%m%dT%H%M%SZ)-$1.sql.gz"
  # La base porte des données personnelles : fichier lisible par son seul propriétaire.
  (umask 077 && docker compose exec -T database sh -c "$DUMP" | gzip > "$file.part") \
    || die "sauvegarde de la base en échec"
  last="$(gzip -dc "$file.part" | tail -n 1)" || die "sauvegarde illisible"
  case "$last" in "-- Dump completed"*) ;; *) die "sauvegarde incomplète : $file.part" ;; esac
  mv "$file.part" "$file"
  say "base sauvegardée : $file"
}

deploy() { # sha
  local apps
  begin deploy "$1"
  prerequisites
  STEP=version
  checkout "$1"
  STEP=configuration
  deploy/check-config.sh .env
  docker compose config -q
  STEP=images
  docker compose pull -q
  # À partir d'ici, des conteneurs changent.
  RESTORE_HEAD=""
  write_state echec "$1"
  STEP=base
  docker compose up -d --wait --wait-timeout 300 database
  STEP=sauvegarde
  backup "$1"
  # Migrations puis droits avant tout service : un échec laisse les services en place.
  migrate
  STEP=demarrage
  docker compose up -d
  apps="$(app_services)"
  # shellcheck disable=SC2086 # liste de noms de services
  start_apps $apps
  success
}

# Ne touche ni à la base, ni à db-init, ni aux volumes. Les migrations restent compatibles avec la
# version précédente (mise-en-production.md, lot 4).
rollback() { # [sha]
  local target="${1:-}" apps
  if [ -z "$target" ]; then
    if [ -f "$STATE/echec" ]; then target="$(read_state courant)"; else target="$(read_state precedent)"; fi
  fi
  begin rollback "$target"
  [ -n "$target" ] || die "aucune version précédente connue : deploy/taskora.sh rollback <sha>"
  prerequisites
  STEP=version
  checkout "$target"
  STEP=configuration
  docker compose config -q
  apps="$(app_services)"
  STEP=images
  # shellcheck disable=SC2086
  docker compose pull -q --policy missing $apps
  RESTORE_HEAD=""
  write_state echec "$target"
  STEP=demarrage
  # shellcheck disable=SC2086
  docker compose up -d --no-deps $apps
  # shellcheck disable=SC2086
  start_apps $apps
  success
}

in_service() { # pose TASKORA_SHA sur la version en service
  local current
  current="$(read_state courant)"
  [ -n "$current" ] || die "aucun déploiement réussi"
  export TASKORA_SHA="$current"
}

restore() { # fichier --oui
  local file="${1:-}" apps
  [ -f "$file" ] && [ "${2:-}" = --oui ] \
    || die "usage : deploy/taskora.sh restore <fichier.sql.gz> --oui (REMPLACE le contenu de la base)"
  in_service
  begin restore "$TASKORA_SHA"
  prerequisites
  STEP=controle
  gzip -t "$file" || die "fichier illisible"
  apps="$(app_services)"
  STEP=arret
  # shellcheck disable=SC2086
  docker compose stop $apps
  write_state echec "$TASKORA_SHA"
  STEP=base
  docker compose up -d --wait --wait-timeout 300 database
  # shellcheck disable=SC2016 # développée dans le conteneur
  gzip -dc "$file" | docker compose exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot'
  migrate
  STEP=demarrage
  docker compose up -d
  # shellcheck disable=SC2086
  start_apps $apps
  success
}

main() {
  local command="${1:-}"
  [ "$#" -eq 0 ] || shift
  cd "$ROOT"
  umask 077
  mkdir -p "$STATE"
  # Les fichiers du dépôt écrits par « git checkout » sont montés dans des conteneurs : lisibles par tous.
  umask 022
  trap on_exit EXIT
  trap 'exit 130' INT TERM HUP
  case "$command" in
    deploy) [ "$#" -eq 1 ] || die "usage : deploy/taskora.sh deploy <sha>"; deploy "$1" ;;
    rollback) [ "$#" -le 1 ] || die "usage : deploy/taskora.sh rollback [sha]"; rollback "${1:-}" ;;
    backup)
      in_service
      begin backup "$TASKORA_SHA"
      STEP=sauvegarde
      prerequisites
      backup "$TASKORA_SHA"
      journal ok
      ;;
    restore) restore "$@" ;;
    status)
      echo "en service : $(read_state courant)"
      echo "précédente : $(read_state precedent)"
      [ ! -f "$STATE/echec" ] || echo "dernier essai en échec : $(read_state echec)"
      [ ! -f "$STATE/deploiements.log" ] || tail -n 5 "$STATE/deploiements.log"
      ;;
    compose)
      in_service
      exec docker compose "$@"
      ;;
    *) die "usage : deploy/taskora.sh deploy|rollback|backup|restore|status|compose" ;;
  esac
}

main "$@"; exit
