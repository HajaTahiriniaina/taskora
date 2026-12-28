#!/bin/bash
# Fonctions de session des go de production (runbook-bascule-board-T2-T5.md §2.2).
# À SOURCER dans le shell du go : `source docs/ops/scripts/session.sh` (depuis le checkout de production).
# Aucun secret : les mots de passe et secrets restent dans les conteneurs ; aucune valeur n'est affichée.
# Chaque fonction agit sur la pile de production `taskora` : elles ne servent QU'APRES le go de l'utilisateur.

# Production par défaut. TASKORA_PROJECT différent de « taskora » (répétition sur pile jetable) exige
# TASKORA_CHECKOUT et TASKORA_URL ; sans lui, ces deux variables sont ignorées.
PROJET="${TASKORA_PROJECT:-taskora}"
if [ "$PROJET" = taskora ]; then
  CHECKOUT=/Users/macos/Sites/TrelloScoplan
  BASE=http://127.0.0.1:8080
else
  CHECKOUT="${TASKORA_CHECKOUT:-}"
  BASE="${TASKORA_URL:-}"
  [ -n "$CHECKOUT" ] && [ -n "$BASE" ] || { echo "TASKORA_CHECKOUT et TASKORA_URL requis pour le projet $PROJET"; return 1; }
  export COMPOSE_PROJECT_NAME="$PROJET"
fi
cd "$CHECKOUT" || return 1
export D="${D:-$HOME/taskora-backups/bascule-board-2026-12}"
mkdir -p -m 700 "$D"

dbq() { docker compose exec -T database sh -c 'exec mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" -N -e "$0"' "$1"; }
amonts() { docker compose exec -T web taskora-upstream show; }
# Nombre de 503 « un autre import est en cours » dans un journal de web lu sur l'entrée. Signature
# d'ImportSlotFilter seul : route exacte, 503, corps de 69 octets (ce message), rendu après 20 s d'attente.
# Tout autre 503 (autre route, autre corps, réponse immédiate) n'est pas compté ici et reste un 5xx.
import_releve() { # « nombre suivi rafale » : suivi = 1 si un 201 ou un 400 de la route vient après le dernier de
  # ces 503 ; rafale = le plus grand nombre de ces 503 en moins d'une heure (heure du journal de web).
  awk 'function instant(   d, a, m) { # secondes ; 0 si la ligne ne porte pas de date (elles comptent ensemble)
      if (!match($0, /\[[0-9]+\/[A-Za-z]+\/[0-9]+:[0-9]+:[0-9]+:[0-9]+/)) return 0
      split(substr($0, RSTART + 1, RLENGTH - 1), d, /[\/:]/)
      m = (index("JanFebMarAprMayJunJulAugSepOctNovDec", d[2]) + 2) / 3
      a = d[3] - (m <= 2); m += (m <= 2 ? 9 : -3)
      return (a * 365 + int(a / 4) - int(a / 100) + int(a / 400) + int((153 * m + 2) / 5) + d[1]) * 86400 + d[4] * 3600 + d[5] * 60 + d[6]
    }
    /^[^"]*\] "POST \/api\/import\/trello HTTP\/[0-9.]+" 503 69 "/ && match($0, / rt=[0-9]+\.[0-9]+$/) &&
    substr($0, RSTART + 4) + 0 >= 20 { t[++k] = instant(); suivi = 0; next }
    /^[^"]*\] "POST \/api\/import\/trello HTTP\/[0-9.]+" (201|400) / { suivi = 1 }
    END { for (i = 1; i <= k; i++) { c = 0
        for (j = 1; j <= k; j++) if (t[j] >= t[i] && t[j] - t[i] < 3600) c++
        if (c > r) r = c }
      print k + 0, suivi + 0, r + 0 }'
}
import_occupe() { local r; r=$(import_releve) || return 1; echo "${r%% *}"; }
# Un import bloqué tient la place et donne à tous les suivants ce même 503, écarté des 5xx. Code 0 (bloqué) si
# le journal de web en porte plus de 3 en une heure, ou si aucun 201 ni 400 de l'import ne suit le dernier, ou
# s'il est illisible.
IMPORT_BLOQUE_DIT="import bloqué : plus de 3 réponses 503 « import en cours » en une heure, ou aucun 201 ni 400 de l'import après la dernière"
import_bloque() {
  local r n suivi rafale
  r=$(import_releve) || return 0
  read -r n suivi rafale <<< "$r"
  [ "$rafale" -gt 3 ] || [[ "$n" -gt 0 && "$suivi" = 0 ]]
}
# A chaud, un refus que ne suit encore aucun 201 ni 400 peut venir d'un import toujours en cours : avant que
# l'appelant ne juge, le journal de web depuis $1 est relu toutes les 5 s, IMPORT_ATTENTE_S au plus (300, le
# délai de lecture de web sur cette route). Journal illisible : rien n'est attendu, l'appelant le relit et rougit.
# Un autre rouge déjà acquis (ko ou KO de l'appelant) : aucune attente, le retour arrière ne doit pas tarder.
import_attendre() { # DEPUIS
  [ "${ko:-0}" = 0 ] && [ "${KO:-0}" = 0 ] || return 0
  local fin w r n suivi rafale
  fin=$((SECONDS + ${IMPORT_ATTENTE_S:-300}))
  while [ "$SECONDS" -lt "$fin" ]; do
    w=$(docker logs --since "$1" "$PROJET-web-1" 2>&1) || return 0
    r=$(import_releve <<< "$w") || return 0
    read -r n suivi rafale <<< "$r"
    [ "$n" -gt 0 ] && [ "$suivi" = 0 ] && [ "$rafale" -le 3 ] || return 0
    echo "import peut-être encore en cours : attente de sa fin ($((fin - SECONDS)) s au plus)" >&2
    sleep 5
  done
}
# Journal d'api (entrée) sans les refus d'un utilisateur (400, 409, 422) que Symfony journalise en « Uncaught PHP
# Exception » de niveau 400 (ERROR de Monolog). Un 500 est CRITICAL : il reste.
sans_4xx() {
  awk '!(index($0, "\"message\":\"Uncaught PHP Exception ") && index($0, "\"level\":400,\"level_name\":\"ERROR\",\"channel\":\"request\","))'
}
# hors COMMANDE... : exécutée hors du groupe de processus du terminal, sans entrée. Un Ctrl-C ou la fermeture
# du terminal pendant un retour arrière ne l'atteint pas (docker compose réarme SIGINT même ignoré par le shell).
hors() { perl -e 'setpgrp(0,0); exec @ARGV or die "exec: $!\n"' "$@" < /dev/null; }
# Code 1 si un conteneur est illisible : deux relevés vides ne doivent pas passer pour identiques.
ids() {
  local s l r=0
  for s in web board identity api database converter notification; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}') || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}

outbox() {
  dbq 'select concat("outbox board ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from board.outbox_message where status<>"DELIVERED" group by destination,status'
  dbq 'select concat("outbox identity ",destination," ",status,"=",count(*)," plus_ancien_s=",coalesce(max(timestampdiff(second,available_at,utc_timestamp())),0)) from identity.outbox_message where status<>"DELIVERED" group by destination,status'
  dbq 'select concat("FAILED total=",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))'
}
attente_outbox() { # attente_outbox SECONDES_MAX ; code 0 si board PENDING=0, FAILED=0 et claims identity PENDING=0
  n=0; while [ "$n" -lt "$1" ]; do
    p=$(dbq 'select count(*) from board.outbox_message where status="PENDING"'); f=$(dbq 'select count(*) from board.outbox_message where status="FAILED"')
    c=$(dbq 'select count(*) from identity.outbox_message where status="PENDING" and destination="symfony-invitations"')
    echo "$(date -u +%H:%M:%S) board PENDING=$p FAILED=$f ; claims identity PENDING=$c"
    [ "$p" = 0 ] && [ "$f" = 0 ] && [ "$c" = 0 ] && return 0; n=$((n + 5)); sleep 5; done; return 1; }
claim() { # claim sans effet (userId inconnu) : l'amont de T1 se lit dans le journal de l'écoute 8088
  EID=$(uuidgen | tr 'A-Z' 'a-z')
  docker compose exec -T -e EID="$EID" api sh -c 'printf "X-Internal-Secret: %s\n" "$INTERNAL_SECRET_IDENTITY_TO_BOARD" | curl -s -w " %{http_code}\n" -X POST -H "Content-Type: application/json" -H @- -d "{\"eventId\":\"$EID\",\"userId\":2147483000,\"email\":\"sonde@exemple.test\"}" http://web:8088/internal/invitations/claim'
  docker compose logs --no-color --tail 20 web | grep 'upstream=' | tail -1; }

SONDES=""
sonde_start() { # sonde_start ETIQUETTE chemin... : 10 requêtes/s par route, tout code HTTP est une réponse, 000 = sans réponse
  e=$1; shift; k=0
  for u in "$@"; do k=$((k + 1))
    ( while :; do echo "$(date -u +%H:%M:%S) $(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$u")"; sleep 0.1; done > "$D/sonde-$e-$k.log" ) &
    SONDES="$SONDES $!"; echo "sonde $k : $u"
  done; }
sonde_stop() { kill $SONDES 2> /dev/null; SONDES=""; }
sonde_bilan() { # nombres seulement, par route
  for f in "$D"/sonde-"$1"-*.log; do awk -v f="$(basename "$f")" '$2=="000"{z++} $2 ~ /^5/{e++} END{print f, "total="NR, "sans_reponse="z+0, "5xx="e+0}' "$f"; done; }

dump() { # dump ETAPE : sauvegarde complète (E/S seulement), taille en octets, présence de la ligne finale
  ( umask 077; docker compose exec -T database sh -c 'exec mariadb-dump -uroot -p"$MARIADB_ROOT_PASSWORD" --all-databases --single-transaction --quick --routines --triggers --events' > "$D/dump-$1.sql" )
  echo "dump-$1.sql : $(wc -c < "$D/dump-$1.sql") octets ; Dump completed=$(tail -c 200 "$D/dump-$1.sql" | grep -c 'Dump completed')"; }

verify_baseline() { # verify_baseline ETIQUETTE
  mkdir -p -m 700 "$D/verify-$1"; chmod 777 "$D/verify-$1" 2> /dev/null # conteneur en uid 10001 ; dossier dédié seulement
  docker compose --profile board run --rm --no-deps -T -v "$D/verify-$1:/verify" board --board.verify=baseline --board.verify.baseline-file=/verify/baseline.json; echo "exit=$?"; }
verify_check() { # verify_check ETIQUETTE
  docker compose --profile board run --rm --no-deps -T -v "$D/verify-$1:/verify" board --board.verify=check --board.verify.baseline-file=/verify/baseline.json; echo "exit=$?"; }

# Verrou Docker partagé (build, dump lourd, verify) : chemin de la session en cours, à reprendre le jour J.
verrou() { # verrou CHEMIN ; à appeler avant un build, puis `rmdir CHEMIN`
  timeout 30 docker version > /dev/null || { echo "docker muet"; return 1; }
  until mkdir "$1" 2> /dev/null; do sleep 15; done; echo "verrou pris : $1"; }
