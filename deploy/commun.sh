#!/bin/bash
# Commun à taskora.sh, sauvegarde.sh, surveillance.sh et check-config.sh : se charge (source), ne se lance pas.
# Compatible bash 3.2.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STATE="${TASKORA_STATE_DIR:-$ROOT/var}"
TOOL="${TOOL:-taskora}"
JOURNAL="${JOURNAL:-deploiements.log}"
ACTION=""
TARGET=""

say() { echo "$TOOL: $*"; }
die() {
  echo "$TOOL: ERREUR : $*" >&2
  exit 1
}
read_state() { if [ -f "$STATE/$1" ]; then cat "$STATE/$1"; fi; }
write_state() {
  printf '%s\n' "$2" > "$STATE/$1.tmp"
  mv -f "$STATE/$1.tmp" "$STATE/$1"
}
journal() { # résultat
  printf '%s %s %s %s\n' "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$ACTION" "${TARGET:--}" "$1" >> "$STATE/$JOURNAL"
}

need_tools() { # outils…
  local tool
  for tool in "$@"; do
    command -v "$tool" > /dev/null || die "$tool est nécessaire"
  done
}

# Fichier .env lu une fois : F_<nom> = valeur telle que docker compose la recevra (dernière définition,
# guillemets retirés, commentaire de fin de ligne retiré hors guillemets). Rien n'est exporté.
load_env() { # fichier
  local line name value
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    line="${line#"${line%%[![:space:]]*}"}"
    [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]] || continue
    name="${BASH_REMATCH[1]}"
    value="${BASH_REMATCH[2]}"
    case "$value" in
      \"*\") value="${value#\"}" value="${value%\"}" ;;
      \'*\') value="${value#\'}" value="${value%\'}" ;;
      *)
        value="${value%%[[:space:]]#*}"
        value="${value%"${value##*[![:space:]]}"}"
        ;;
    esac
    printf -v "F_$name" '%s' "$value"
  done < "$1"
}
# Comme docker compose, l'environnement du shell prime sur le fichier.
get() { # nom
  local file="F_$1"
  if [ -n "${!1+x}" ]; then
    printf '%s' "${!1}"
  else
    printf '%s' "${!file-}"
  fi
}
number() { # nom, défaut
  local value
  value="$(get "$1")"
  value="${value:-$2}"
  [[ "$value" =~ ^[1-9][0-9]{0,5}$ ]] || die "$1 doit être un entier positif"
  printf '%s' "$value"
}

# Verrou commun aux déploiements et aux copies, rendu par le système même si le processus est tué.
lock() { # secondes d'attente
  exec 9>> "$STATE/operation.lock"
  flock -w "$1" 9 || return 1
  write_state operation "$ACTION"
}

# Pose TASKORA_SHA sur la version en service ; à défaut (premier déploiement non abouti), sur celle en échec.
in_service() {
  local current
  current="$(read_state courant)"
  [ -n "$current" ] || current="$(read_state echec)"
  [ -n "$current" ] || die "aucun déploiement : commencer par deploy/taskora.sh deploy <sha>"
  export TASKORA_SHA="$current"
}

DUMP='set -e
export MYSQL_PWD="$MARIADB_ROOT_PASSWORD"
dbs="$(mariadb -uroot -N -B -e "SELECT schema_name FROM information_schema.schemata WHERE schema_name NOT IN (\"information_schema\",\"performance_schema\",\"sys\",\"mysql\")")"
[ -n "$dbs" ]
exec mariadb-dump -uroot --single-transaction --routines --events --triggers --hex-blob --add-drop-database --databases $dbs'
dump_database() { docker compose exec -T database sh -c "$DUMP"; }
# Lit un dump sur l'entrée : vrai seulement s'il va jusqu'au bout.
complete_dump() {
  local last
  last="$(tail -n 1)" || return 1
  case "$last" in "-- Dump completed"*) ;; *) return 1 ;; esac
}

# Sauvegardes locales : les BACKUP_LOCAL_KEEP dernières, et aucune de plus de BACKUP_LOCAL_MAX_DAYS jours.
# Jamais la dernière, jamais celle d'un déploiement non abouti, jamais un fichier d'un autre nom que ceux de
# l'outil. À appeler sous le verrou : un « .part » y est forcément un reste.
rotate_local() {
  local dir="$STATE/sauvegardes" keep days protected file rank=0
  local name='^[0-9]{8}T[0-9]{6}Z-[0-9a-f]{40}\.sql\.gz$'
  [ -d "$dir" ] || return 0
  keep="$(number BACKUP_LOCAL_KEEP 10)" || return 1
  days="$(number BACKUP_LOCAL_MAX_DAYS 90)" || return 1
  protected="$(read_state sauvegarde-protegee)"
  # L'ordre des noms est celui des dates.
  while IFS= read -r file; do
    if [[ "${file%.part}" =~ $name ]] && [ "$file" != "${file%.part}" ]; then
      rm -f "${dir:?}/$file"
      continue
    fi
    [[ "$file" =~ $name ]] || continue
    rank=$((rank + 1))
    if [ "$rank" -eq 1 ] || [ "$file" = "$protected" ]; then continue; fi
    if [ "$rank" -gt "$keep" ] || [ -n "$(find "$dir/$file" -mtime "+$days")" ]; then
      rm -f "${dir:?}/$file"
      say "ancienne sauvegarde locale effacée : $file"
    fi
  done < <(find "$dir" -maxdepth 1 -type f | sed 's#.*/##' | sort -r)
}

# Signal de type « battement » : succès sur l'URL, échec sur URL/fail. L'URL est un secret : elle passe par
# l'entrée de curl, et les erreurs de curl, qui la citent, ne sont pas montrées.
ping_url_valid() {
  [[ "$1" =~ ^(https://[A-Za-z0-9.-]+(:[0-9]+)?|http://(127\.0\.0\.1|localhost)(:[0-9]+)?)/[A-Za-z0-9/._~%:@+-]+$ ]]
}
ping_url() { # URL, ok | echec, texte sans donnée personnelle ni secret
  local url="$1"
  [ "$2" = ok ] || url="${url%/}/fail"
  printf 'url = "%s"\n' "$url" \
    | curl -fsS --max-time 15 --retry 3 --retry-delay 5 -o /dev/null --data-raw "$3" --config - 2> /dev/null
}
