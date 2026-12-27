#!/bin/bash
# Fonctions communes aux scripts du déploiement commun (dc-*.sh, plan-deploiement-commun.md). A SOURCER après
# session.sh, avec D exporté avant session.sh et une fonction « stop » définie. bash 3.2, aucun tube vers
# « grep -q ». Aucun secret n'est lu ni affiché ; les valeurs comparées restent dans des variables.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2034 # variables lues par les appelants
ETAT="$D/dc-etat.txt"
# Services remplacés, dans l'ordre du déploiement ; le retour commence toujours par board.
DC_REMPLACES="notification api web identity board"
# Toutes les images construites ; uploads-acl et jwt-public partagent le même contexte.
DC_IMAGES="api web identity board notification attachment import jwt-public uploads-acl"
ADRESSE_INTERNE=http://web:8088

dc_arguments() { # dc_arguments COMMIT STOCKAGE IMPORT : pose COMMIT, COURT, STOCKAGE, IMPORT
  [ "$#" = 3 ] || stop "usage : <commit> <s3|local> <avec-import|sans-import>"
  case "$2" in s3 | local) ;; *) stop "stockage : s3 ou local" ;; esac
  case "$3" in avec-import | sans-import) ;; *) stop "import : avec-import ou sans-import" ;; esac
  COMMIT=$(git -C "$CHECKOUT" rev-parse --verify -q "$1^{commit}") ||
    stop "commit « $1 » inconnu de $CHECKOUT : git -C $CHECKOUT fetch origin"
  COURT=${COMMIT:0:12}
  STOCKAGE=$2
  IMPORT=$3
}

etat_lit() { sed -n "s/^$1=//p" "$ETAT" 2> /dev/null | tail -n 1; }
etat_pose() { (umask 077; printf '%s=%s\n' "$1" "$2" >> "$ETAT"); }

cont() { echo "$PROJET-$1-1"; }
image_de() { hors docker inspect "$(cont "$1")" --format '{{.Image}}' 2> /dev/null; }
cree_de() { hors docker inspect "$(cont "$1")" --format '{{.Created}}' 2> /dev/null; }
sante_de() { hors docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$(cont "$1")" 2> /dev/null; }
attendre_sain() { # attendre_sain SERVICE [SECONDES] : healthy, ou running s'il n'a pas de contrôle de santé
  local fin=$((SECONDS + ${2:-300})) e
  while :; do
    e=$(sante_de "$1")
    case "$e" in healthy | running) return 0 ;; esac
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 : « ${e:-absent} » après ${2:-300} s"; return 1; }
    sleep 2
  done
}
# attendre_route CHEMIN CODE : cinq réponses CODE de suite par web (nginx relit les adresses en 10 s).
attendre_route() {
  local fin=$((SECONDS + 180)) bon=0 c=000
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 : $c au lieu de $2"; return 1; }
    c=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$1")
    if [ "$c" = "$2" ]; then bon=$((bon + 1)); else bon=0; fi
    sleep 0.5
  done
  echo "$1 : $2 par web"
}

# docker compose hors du groupe du terminal (session.sh, hors), tous profils.
dcc() { hors docker compose --profile identity --profile board --profile notification --profile attachment --profile import "$@"; }

# Fichiers compose qui ont créé le conteneur en service (jamais supposés d'après le shell ou le .env).
fichiers_de() {
  local f
  f=$(docker inspect "$(cont "$1")" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) && [ -n "$f" ] || return 1
  echo "${f//,/:}"
}
# Liste d'après le déploiement : celle d'avant, plus les surcouches de stockage et de sortie d'import.
fichiers_apres() { # fichiers_apres LISTE_AVANT
  local l=$1 f
  local ajouts="docker-compose.attachment-$STOCKAGE.yml"
  [ "$IMPORT" != avec-import ] || ajouts="$ajouts docker-compose.import-egress.yml"
  for f in $ajouts; do
    case ":$l:" in *"/$f:"*) ;; *) l="$l:$CHECKOUT/$f" ;; esac
  done
  echo "$l"
}

# Amonts sans les clés d'import, qui n'existent qu'après la nouvelle image de web.
sans_import() { grep -v '^IMPORT_' <<< "$1"; }

# Configuration compose du commit à déployer, résolue avec le .env racine ; jamais affichée. Pose CONF.
dc_configuration() {
  local rep="$D/conf-$COURT" f
  local fichiers="docker-compose.yml docker-compose.notification-egress.yml docker-compose.attachment-$STOCKAGE.yml"
  [ "$IMPORT" != avec-import ] || fichiers="$fichiers docker-compose.import-egress.yml"
  mkdir -p "$rep" && chmod 700 "$D" "$rep" || return 1
  local args=()
  for f in $fichiers; do
    git -C "$CHECKOUT" show "$COMMIT:$f" > "$rep/$f" || return 1
    args[${#args[@]}]=-f
    args[${#args[@]}]="$rep/$f"
  done
  CONF=$(env -u COMPOSE_FILE docker compose --env-file "$CHECKOUT/.env" --project-directory "$rep" "${args[@]}" \
    --profile identity --profile board --profile notification --profile attachment --profile import config --format json 2> /dev/null) &&
    [ -n "$CONF" ]
}
conf_env() { jq -r --arg s "$1" --arg k "$2" '.services[$s].environment[$k] // ""' <<< "$CONF"; }

valeur_conteneur() { docker exec "$(cont "$1")" sh -c 'printenv "$0" || :' "$2" < /dev/null; }
normalise() { # normalise NOM VALEUR : comme StorageFactory et ConfigurationGuard
  local v=$2
  v="${v#"${v%%[![:space:]]*}"}"
  v="${v%"${v##*[![:space:]]}"}"
  case "$1" in
    STORAGE_DRIVER) v=$(printf '%s' "$v" | tr 'A-Z' 'a-z'); [ "$v" = s3 ] || v=local ;;
    AWS_S3_PREFIX)
      while [[ "$v" == /* ]]; do v=${v#/}; done
      while [[ "$v" == */ ]]; do v=${v%/}; done
      ;;
    AWS_S3_PUBLIC_URL) while [[ "$v" == */ ]]; do v=${v%/}; done ;;
  esac
  printf '%s' "$v"
}
