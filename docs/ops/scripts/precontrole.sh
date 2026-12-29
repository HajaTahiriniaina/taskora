#!/bin/bash
# Pré-contrôle de stabilité avant un go (runbook §2.2, critère Q7 décidé par Paul : 24 h sans redémarrage du démon).
# Les 24 h ne valent que pour un redémarrage sans cause connue (Paul, 28/12/2026). Après un redémarrage voulu :
#   REDEMARRAGE_VOULU="AAAA-MM-JJ HH:MM" (heure du Mac ; deux au plus, séparées par une virgule : Mac, puis Docker)
# Chaque heure doit tomber à 30 min près du dernier démarrage du démon ou de la machine ; le dernier démarrage
# du démon, et celui de la machine s'il a moins de 24 h, doivent être déclarés. Aucune attente, mais
# /api/health à 200, /api/boards à 401 et tous les services présents sains. Aucune valeur par défaut.
# LECTURE SEULE : docker ps, docker inspect (métadonnées, jamais l'environnement), sysctl, df, uptime.
# `taskora-upstream show` (un docker compose exec sur la pile de production) n'est lancé qu'avec SHOW=1 : il fait partie du go.
# Usage : precontrole.sh [HEURES_MIN]   (défaut 24)   ;  SHOW=1 precontrole.sh
# Code de sortie : 0 = go possible, 1 = au moins un critère en échec. Aucun secret affiché.
set -u -o pipefail
MIN_H="${1:-24}"
PROJET="${TASKORA_PROJECT:-taskora}"
if [ "$PROJET" = taskora ]; then
  CHECKOUT=/Users/macos/Sites/TrelloScoplan
  BASE=http://127.0.0.1:8080
else
  # Pile jetable seulement : le délai de 24 h (Q7) n'a pas de sens sur une pile neuve.
  CHECKOUT="${TASKORA_CHECKOUT:?}"
  BASE="${TASKORA_URL:?}"
  export COMPOSE_PROJECT_NAME="$PROJET"
  MIN_H="${1:-${PRECONTROLE_MIN_H:-24}}"
fi
cd "$CHECKOUT" || exit 1
ko=0
say() { printf '%s\n' "$*"; }
fail() { say "ECHEC: $*"; ko=1; }

timeout 20 docker version > /dev/null 2>&1 && say "docker-ok" || { fail "docker muet"; exit 1; }

# « AAAA-MM-JJ HH:MM » (heure du Mac) -> secondes. Code 1 si la forme ou la date n'est pas exacte.
epoque() {
  local t re='^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}$'
  [[ "$1" =~ $re ]] || return 1
  t=$(date -j -f '%Y-%m-%d %H:%M:%S' "$1:00" +%s 2> /dev/null) || return 1
  [ "$(date -r "$t" '+%Y-%m-%d %H:%M')" = "$1" ] || return 1 # 31 février : date le reporte en mars
  echo "$t"
}
proche() { local e=$(($1 - $2)); [ "${e#-}" -le 1800 ]; }
# declare INSTANT : code 0 si une heure déclarée tombe à 30 min près.
declare_a() { local e; for e in $declarees; do proche "$e" "$1" && return 0; done; return 1; }

VOULU="${REDEMARRAGE_VOULU:-}"
declarees=""
if [ -n "$VOULU" ]; then
  say "redémarrage voulu déclaré : $VOULU (heure du Mac)"
  lisible=1
  case "$VOULU" in *$'\n'* | *, | *,*,*) lisible=0 ;; esac
  IFS=, read -r v1 v2 <<< "$VOULU"
  for v in "$v1" ${v2:+"${v2# }"}; do
    e=$(epoque "$v") && declarees="$declarees $e" || lisible=0
  done
  [ "$lisible" = 1 ] || { fail "REDEMARRAGE_VOULU illisible (« AAAA-MM-JJ HH:MM », deux au plus, séparées par une virgule)"; declarees=""; }
fi

now=$(date +%s)
w=""
# Une date illisible vaudrait 0, soit « démarrée depuis des années » : faux vert. Elle est donc un échec.
boot=$(sysctl -n kern.boottime | sed -nE 's/^\{ sec = ([0-9]+),.*/\1/p') || boot=""
if [ -z "$boot" ]; then fail "date de démarrage de la machine illisible"; boot=$now
else say "machine: démarrée il y a $(( (now - boot) / 3600 )) h ($(date -r "$boot" '+%Y-%m-%d %H:%M %Z'))"; fi

# Témoin du démon : converter n'est jamais recréé par les go ; son StartedAt = dernier démarrage du démon.
witness=$(docker inspect "$PROJET-converter-1" --format '{{.State.StartedAt}}' 2> /dev/null)
if [ -z "$witness" ]; then fail "$PROJET-converter-1 introuvable"; else
  # StartedAt est en UTC (RFC 3339 avec fractions) ; on garde les 19 premiers caractères.
  w=$(date -j -u -f '%Y-%m-%dT%H:%M:%S' "${witness:0:19}" +%s 2> /dev/null) || { fail "StartedAt de converter illisible"; w=$now; }
  age_h=$(( (now - w) / 3600 ))
  say "démon (converter StartedAt)=$witness ; il y a ${age_h} h"
  [ -n "$VOULU" ] || [ "$age_h" -ge "$MIN_H" ] || fail "moins de ${MIN_H} h sans redémarrage du démon (Q7)"
fi
if [ -z "$VOULU" ]; then
  [ $(( (now - boot) / 3600 )) -ge "$MIN_H" ] || fail "machine redémarrée il y a moins de ${MIN_H} h (Q7)"
elif [ -n "$declarees" ] && [ -n "$w" ]; then
  declare_a "$w" || fail "dernier démarrage du démon non déclaré ($(date -r "$w" '+%Y-%m-%d %H:%M'))"
  [ $(( (now - boot) / 3600 )) -ge "$MIN_H" ] || declare_a "$boot" ||
    fail "dernier démarrage de la machine non déclaré ($(date -r "$boot" '+%Y-%m-%d %H:%M'))"
  for e in $declarees; do
    proche "$e" "$w" || proche "$e" "$boot" || fail "heure déclarée sans démarrage correspondant ($(date -r "$e" '+%Y-%m-%d %H:%M'))"
  done
fi

avail=$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')
say "disque libre: ${avail} Gio"
[ "${avail:-0}" -ge 5 ] || fail "moins de 5 Gio libres"

say "--- conteneurs du projet $PROJET (hors sonarqube, db-init et jwt-public, éteints par conception)"
SERVICES="web board identity database converter notification"
# api (Symfony) : contrôlé tant qu'il tourne. Arrêté (retrait, geste 4) ou supprimé (geste 5), il ne bloque pas.
if ! api_tous=$(docker ps -aq --filter "name=^$PROJET-api-1\$") || ! api_actif=$(docker ps -q --filter "name=^$PROJET-api-1\$"); then
  fail "liste des conteneurs illisible (api)"
  SERVICES="$SERVICES api"
elif [ -n "$api_actif" ]; then SERVICES="$SERVICES api"
elif [ -n "$api_tous" ]; then say "$PROJET-api-1 arrêté (retrait de Symfony)"; fi
# Après un redémarrage, les services ajoutés par le déploiement commun doivent aussi être revenus.
if [ -n "$VOULU" ]; then
  for s in attachment import gateway; do
    if ! c=$(docker ps -aq --filter "name=^$PROJET-$s-1\$"); then fail "liste des conteneurs illisible ($s)"
    elif [ -n "$c" ]; then SERVICES="$SERVICES $s"; fi
  done
fi
for s in $SERVICES; do
  line=$(docker inspect "$PROJET-$s-1" --format '{{.Name}} started={{.State.StartedAt}} running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || { fail "$PROJET-$s-1 absent"; continue; }
  say "$line"
  case "$line" in *running=true*) ;; *) fail "$s arrêté" ;; esac
  case "$line" in *restarts=0*) ;; *) fail "$s a redémarré" ;; esac
  case "$line" in *health=starting* | *health=unhealthy*) fail "$s non sain" ;; esac
done
h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
say "santé publique: $h"
if [ -n "$VOULU" ]; then
  [ "$h" = 200 ] || fail "/api/health à $h, attendu 200"
  h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/boards")
  say "/api/boards: $h"
  [ "$h" = 401 ] || fail "/api/boards à $h, attendu 401"
fi

if [ "${SHOW:-0}" = 1 ]; then
  say "--- amonts"; docker compose exec -T web taskora-upstream show || fail "amonts illisibles"
fi
[ "$ko" = 0 ] && say "PRE-CONTROLE VERT" || say "PRE-CONTROLE ROUGE : ne pas lancer le go"
exit "$ko"
