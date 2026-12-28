#!/bin/bash
# Contrôle après la bascule de T1 d'import-service (plan-deploiement-import-T1.md §5).
# LECTURE SEULE sur la base ; lit la pile de production (docker, journaux) : fait partie d'un go.
# Nombres et états seulement : aucune adresse, aucun titre, aucun contenu d'export, aucun identifiant Trello.
# Usage : check-import-t1.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques seuls (appelé par go-import-t1.sh)
#   essai : à lancer APRES l'essai réel ; exige en plus sa trace (un export importé, CE tableau ouvert, un
#           export refusé, « Vérifier » avec de faux identifiants refusé). T0 par défaut : celui de la
#           dernière bascule ($D/i1-T0.txt).
# Les 503 « un autre import est en cours » (import_occupe, session.sh) sont affichés à part, sans rougir, sauf import
# bloqué (import_bloque) : plus de 3 en une heure, ou aucun 201 ni 400 de l'import après le dernier, une fois
# attendue la fin d'un import en cours (import_attendre, 300 s au plus).
# Code de sortie : 0 = conforme, 1 = au moins un critère rouge (ou usage), 2 = seul l'essai est incomplet.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
MODE="${1:-}"
case "$MODE" in chaud | essai) ;; *) echo "usage : check-import-t1.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/i1-T0.txt" 2> /dev/null)}"
[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
for f in "$D/verify-i1/baseline.json" "$D/verify-board-i1/baseline.json"; do
  [ -f "$f" ] || { echo "référence absente : $f"; exit 1; }
done
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; }

echo "contrôle import T1 ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
for s in web api board identity database converter notification import; do
  l=$(docker inspect "$PROJET-$s-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || l=absent
  echo "$s: $l"
  case "$l" in "running=true restarts=0 health=healthy" | "running=true restarts=0 health=-") ;; *) bad "$s : $l" ;; esac
done
h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
echo "santé publique : $h"
[ "$h" = 200 ] || bad "santé publique $h"
# Jamais de tube vers « grep -q » (SIGPIPE et pipefail, check-tubes.sh) : la sortie passe par une variable.
if A=$(amonts) && [ -n "$A" ]; then
  grep IMPORT <<< "$A"
  grep -qx 'IMPORT_T1_UPSTREAM=import:8080' <<< "$A" || bad "T1 d'import n'est pas servie par import-service"
  grep -qx 'IMPORT_T2_UPSTREAM=api:80' <<< "$A" || bad "T2 d'import (fichiers) doit rester sur Symfony"
else bad "amonts illisibles"; fi
# Qui répond : sans jeton, les deux services rendent le même 401 ; seul import-service (Spring Security)
# ajoute l'en-tête X-Frame-Options.
if ! r=$(curl -s -m 5 -D - -o /dev/null -X POST "$BASE/api/import/trello/check"); then bad "répondant illisible (curl en échec)"
else
  case "$(head -n 1 <<< "$r")" in *" 401"*) ;; *) bad "401 attendu sans jeton" ;; esac
  if [ "$(grep -ci '^x-frame-options: DENY' <<< "$r")" -ge 1 ]; then echo "répondant : import-service"
  else bad "la réponse ne vient pas d'import-service"; fi
fi
if reseaux=$(docker inspect "$PROJET-import-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' 2> /dev/null) &&
  [[ " $reseaux" == *" ${PROJET}_import-egress "* ]]; then echo "sortie réseau : attachée"
else bad "réseau de sortie non attaché à import (« Vérifier » répond 502)"; fi

import_attendre "$T0"
W=$(docker logs --since "$T0" "$PROJET-web-1" 2>&1) || { bad "journal de web illisible (docker logs)"; W=""; }
n() { printf '%s\n' "$W" | grep -cE "$1"; }
masque() {
  awk 'BEGIN { split("api auth register login me boards lists cards labels comments checklist custom-fields members invitations attachments content preview uploads notifications unread-count read read-all push subscriptions devices test sonde amont health trash import trello check trello-files transfer retry archive archived archived-lists restore favorite move assignees activity reorder", w, " "); for (i in w) ok[w[i]] = 1 }
    { m = split($2, s, "/"); p = ""
      for (i = 2; i <= m; i++) { x = s[i]; if (x ~ /^[0-9]+$/) x = "N"; else if (x != "" && !(x in ok)) x = "X"; p = p "/" x }
      print $1, p, $3 }'
}
occ=$(import_occupe <<< "$W")
x=$(($(n '" 5[0-9]{2} ') - occ))
q=$(n '" [0-9]{3} ')
[ "$q" -ge 1 ] || bad "aucune requête dans le journal de web depuis T0 : rien n'est contrôlé"
echo "503 « import en cours » (à part) : $occ"
! import_bloque <<< "$W" || bad "$IMPORT_BLOQUE_DIT"
echo "requêtes web : $q ; 5xx : $x ; sur /api/import : $(n ' /api/import/[^"]*" [0-9]{3} ') requêtes, 201 : $(n ' /api/import/trello[^"]*" 201 '), 400 : $(n ' /api/import/[^"]*" 400 ')"
[ "$x" = 0 ] || { bad "$x réponses 5xx"; printf '%s\n' "$W" | grep -E '" 5[0-9]{2} ' | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | masque | sort | uniq -c | head; }

# compte SERVICE MOTIF : « illisible » (donc rouge) si docker logs échoue ; un journal vide est normal ici.
compte() {
  l=$(docker logs --since "$T0" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  if [ "$1" = api ]; then l=$(sans_4xx <<< "$l") || { echo illisible; return; }; fi
  printf '%s\n' "$l" | grep -cE "$2"
}
em=$(compte import ' ERROR ')
eb=$(compte board ' ERROR ')
ei=$(compte identity ' ERROR ')
en=$(compte notification ' ERROR ')
ea=$(compte api 'Uncaught|CRITICAL')
echo "ERROR : import $em board $eb identity $ei notification $en ; api (Uncaught, CRITICAL) $ea"
[ "$em $eb $ei $en $ea" = "0 0 0 0 0" ] || bad "erreurs dans les journaux"
# Nom complet : la ligne de démarrage « Picked up JAVA_TOOL_OPTIONS » contient « ExitOnOutOfMemoryError ».
oi=$(compte import 'java\.lang\.OutOfMemoryError')
ob=$(compte board 'java\.lang\.OutOfMemoryError')
echo "OutOfMemoryError : import $oi board $ob"
[ "$oi $ob" = "0 0" ] || bad "manque de mémoire, ou journal illisible"

f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")')
echo "FAILED : outbox $f"
[ "$f" = 0 ] || bad "envois en échec (ou base illisible)"

verifie() { # libellé dossier profil service option_de_commande motif_des_compteurs
  chmod 777 "$D/$2" 2> /dev/null
  OUT="$D/verify-check-$1-$(date -u +%m%d-%H%M%S).log"
  docker compose --profile "$3" run --rm --no-deps -T -v "$D/$2:/verify" "$4" \
    "--$5=check" "--$5.baseline-file=/verify/baseline.json" > "$OUT" 2>&1
  rc=$?
  grep -E "$6" "$OUT" | sed -E 's/^.*: //' | tr '\n' ' '
  echo
  echo "verify=check de $1 : code $rc"
  [ "$rc" = 0 ] || bad "verify de $1 (détail : $OUT)"
}
verifie import verify-i1 import import import.verify '^V-I'
verifie board verify-board-i1 board board board.verify 'verify\.regressed'

if [ "$MODE" = essai ]; then
  a=$(n '"POST /api/import/trello HTTP/[^"]*" 201 ')
  r=$(n '"POST /api/import/trello HTTP/[^"]*" 400 ')
  v=$(n '"POST /api/import/trello/check HTTP/[^"]*" 422 ')
  # Reçus d'idempotence : seule la route d'import-service en écrit (un import fait par Symfony n'en laisse pas).
  t=${T0%Z}
  g=$(dbq "select count(*) from board.import_receipt where created_at >= '${t/T/ }'")
  # Le journal de web ne donne pas l'identifiant du tableau créé : ce sont les reçus qui le donnent.
  o=0
  for b in $(dbq "select board_id from board.import_receipt where created_at >= '${t/T/ }' and board_id is not null"); do
    case "$b" in *[!0-9]*) continue ;; esac
    o=$((o + $(n "\"GET /api/boards/$b([?][^ \"]*)? HTTP/[^\"]*\" 200 ")))
  done
  echo "essai (depuis T0) : exports importés $a, dont par import-service $g ; tableaux importés ouverts $o ; exports refusés $r ; « Vérifier » refusé (422) $v"
  [ "$a" -ge 1 ] && [ "${g:-0}" -ge 1 ] && [ "$o" -ge 1 ] && [ "$r" -ge 1 ] && [ "$v" -ge 1 ] || {
    echo "essai incomplet : sans essai, la tranche n'est pas conforme (D-SURV-ESSAI)"
    incomplet=1
  }
fi
if [ "$ko" = 0 ] && [ "$incomplet" = 1 ]; then
  echo "ESSAI INCOMPLET : finis l'essai et relance"
  exit 2
elif [ "$ko" = 0 ]; then echo "CONTROLE $MODE : CONFORME"
else
  echo "CONTROLE $MODE : NON CONFORME"
  echo "Retour arrière : cd $CHECKOUT && docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80"
fi
exit "$ko"
