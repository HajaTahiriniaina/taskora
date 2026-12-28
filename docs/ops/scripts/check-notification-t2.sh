#!/bin/bash
# Contrôle de notification-service après la bascule de T2 (plan-deploiement-notification-T2.md §5).
# LECTURE SEULE sur la base ; lit la pile de production (docker, journaux) : fait partie d'un go.
# Nombres et états seulement : aucune adresse, aucun message, aucun point d'accès push, aucune clé.
# Usage : check-notification-t2.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques seuls (appelé par go-notification-t2.sh)
#   essai : à lancer APRES l'essai réel ; exige en plus la trace de l'essai (activer, envoyer un test,
#           désactiver, retirer un autre appareil). T0 par défaut : celui de la dernière bascule ($D/nt2-T0.txt).
# Code de sortie : 0 = conforme, 1 = au moins un critère rouge (ou usage), 2 = seul l'essai est incomplet.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
MODE="${1:-}"
case "$MODE" in chaud | essai) ;; *) echo "usage : check-notification-t2.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/nt2-T0.txt" 2> /dev/null)}"
[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
[ -f "$D/verify-nt2/baseline.json" ] || { echo "référence absente : $D/verify-nt2/baseline.json"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; }

echo "contrôle notification T2 ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
for s in web api board identity database converter notification; do
  l=$(docker inspect "$PROJET-$s-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || l=absent
  echo "$s: $l"
  case "$l" in "running=true restarts=0 health=healthy" | "running=true restarts=0 health=-") ;; *) bad "$s : $l" ;; esac
done
h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
echo "santé publique : $h"
[ "$h" = 200 ] || bad "santé publique $h"
# Jamais de tube vers « grep -q » (SIGPIPE et pipefail, check-tubes.sh) : la sortie passe par une variable.
if A=$(amonts) && [ -n "$A" ]; then
  grep NOTIFICATION <<< "$A"
  grep -qx 'NOTIFICATION_T1_UPSTREAM=notification:8080' <<< "$A" || bad "T1 n'est pas servie par notification"
  grep -qx 'NOTIFICATION_T2_UPSTREAM=notification:8080' <<< "$A" || bad "T2 n'est pas servie par notification"
else bad "amonts illisibles"; fi
# Qui répond : sur un chemin inconnu et sans jeton, notification-service dit « Ressource introuvable. »,
# Symfony « No route found ».
if ! r=$(curl -s -m 5 "$BASE/api/push/sonde/amont"); then bad "répondant illisible (curl en échec)"
elif grep -q 'Ressource introuvable\.' <<< "$r"; then echo "répondant : notification"
else bad "la réponse ne vient pas de notification-service"; fi
if reseaux=$(docker inspect "$PROJET-notification-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' 2> /dev/null) &&
  [[ " $reseaux" == *" ${PROJET}_push_egress "* ]]; then echo "sortie réseau : attachée"
else bad "réseau de sortie non attaché à notification (la rendre : plan T2 §6)"; fi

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
echo "requêtes web : $q ; 5xx : $x ; sur /api/push : $(n ' /api/push[^"]*" [0-9]{3} ') requêtes, 400 : $(n ' /api/push[^"]*" 400 '), 404 : $(n ' /api/push[^"]*" 404 ')"
echo "503 « import en cours » (à part) : $occ"
! import_bloque <<< "$W" || bad "$IMPORT_BLOQUE_DIT"
[ "$x" = 0 ] || { bad "$x réponses 5xx"; printf '%s\n' "$W" | grep -E '" 5[0-9]{2} ' | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | masque | sort | uniq -c | head; }

# compte SERVICE MOTIF : « illisible » (donc rouge) si docker logs échoue ; un journal vide est normal ici.
compte() {
  l=$(docker logs --since "$T0" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  if [ "$1" = api ]; then l=$(sans_4xx <<< "$l") || { echo illisible; return; }; fi
  printf '%s\n' "$l" | grep -cE "$2"
}
en=$(compte notification ' ERROR ')
eb=$(compte board ' ERROR ')
ei=$(compte identity ' ERROR ')
ea=$(compte api 'Uncaught|CRITICAL')
echo "ERROR : notification $en board $eb identity $ei ; api (Uncaught, CRITICAL) $ea"
[ "$en $eb $ei $ea" = "0 0 0 0" ] || bad "erreurs dans les journaux"
# Envois push : un 401 ou 403 du service push désigne la clé VAPID (arrêt, cadrage §8). Les autres échecs
# (abonnement expiré, service indisponible) sont comptés pour lecture.
vk=$(compte notification 'push refusé status=40[13] ')
pe=$(compte notification 'push (refusé|en échec) ')
echo "envois push en échec : $pe, dont refus 401/403 : $vk"
[ "$vk" = 0 ] || bad "refus 401/403 d'un service push (clé VAPID suspecte), ou journal illisible"

f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")')
p=$(dbq 'select count(*) from notification.push_delivery where status="FAILED"')
echo "FAILED : outbox $f ; file push $p"
[ "$f" = 0 ] && [ "$p" = 0 ] || bad "envois en échec (ou base illisible)"

chmod 777 "$D/verify-nt2" 2> /dev/null
OUT="$D/verify-check-nt2-$(date -u +%m%d-%H%M%S).log"
docker compose --profile notification run --rm --no-deps -T -v "$D/verify-nt2:/verify" notification \
  --notification.verify=check --notification.verify.baseline-file=/verify/baseline.json > "$OUT" 2>&1
rc=$?
grep -E '^V-N' "$OUT" | tr '\n' ' '
echo
echo "verify=check exit=$rc"
[ "$rc" = 0 ] || bad "verify (détail : $OUT)"
hausse=$(grep -E '^V-N[0-9]\.[a-z0-9_]+=[0-9]+$' "$OUT" | while IFS='=' read -r k v; do
  b=$(grep -oE "\"$k\":[0-9]+" "$D/verify-nt2/baseline.json" | cut -d: -f2)
  [ "$v" -le "${b:-0}" ] || echo "en hausse : $k ${b:-0} -> $v"
done)
if [ -n "$hausse" ]; then
  echo "$hausse"
  case "$hausse" in *V-N5.*) echo "V-N5 : l'usage normal peut la faire monter (notifications créées par Symfony) ; lecture : plan §5." ;; esac
fi

if [ "$MODE" = essai ]; then
  a=$(n '"POST /api/push/subscriptions HTTP/[^"]*" 201 ')
  t=$(n '"POST /api/push/test HTTP/[^"]*" 200 ')
  c=$(n '"DELETE /api/push/subscriptions HTTP/[^"]*" 204 ')
  s=$(n '"DELETE /api/push/devices/[0-9]+ HTTP/[^"]*" 204 ')
  echo "essai (réussites depuis T0) : activer $a ; envoyer un test $t ; désactiver $c ; retirer un autre appareil $s"
  [ "$a" -ge 1 ] && [ "$t" -ge 1 ] && [ "$c" -ge 1 ] && [ "$s" -ge 1 ] || {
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
  echo "Retour arrière : cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=api:80"
fi
exit "$ko"
