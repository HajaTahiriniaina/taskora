#!/bin/bash
# Pré-contrôle de stabilité avant un go (runbook §2.2, critère Q7 décidé par Paul : 24 h sans redémarrage du démon).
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

now=$(date +%s)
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
  [ "$age_h" -ge "$MIN_H" ] || fail "moins de ${MIN_H} h sans redémarrage du démon (Q7)"
fi
[ $(( (now - boot) / 3600 )) -ge "$MIN_H" ] || fail "machine redémarrée il y a moins de ${MIN_H} h (Q7)"

avail=$(df -g /System/Volumes/Data | awk 'NR==2{print $4}')
say "disque libre: ${avail} Gio"
[ "${avail:-0}" -ge 5 ] || fail "moins de 5 Gio libres"

say "--- conteneurs du projet $PROJET (hors sonarqube, db-init et jwt-public, éteints par conception)"
for s in web board identity api database converter notification; do
  line=$(docker inspect "$PROJET-$s-1" --format '{{.Name}} started={{.State.StartedAt}} running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || { fail "$PROJET-$s-1 absent"; continue; }
  say "$line"
  case "$line" in *running=true*) ;; *) fail "$s arrêté" ;; esac
  case "$line" in *restarts=0*) ;; *) fail "$s a redémarré" ;; esac
  case "$line" in *health=starting* | *health=unhealthy*) fail "$s non sain" ;; esac
done
say "santé publique: $(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")"

if [ "${SHOW:-0}" = 1 ]; then
  say "--- amonts"; docker compose exec -T web taskora-upstream show || fail "amonts illisibles"
fi
[ "$ko" = 0 ] && say "PRE-CONTROLE VERT" || say "PRE-CONTROLE ROUGE : ne pas lancer le go"
exit "$ko"
