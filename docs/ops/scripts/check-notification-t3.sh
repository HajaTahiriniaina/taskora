#!/bin/bash
# Contrôle de notification-service après la bascule de T3 (plan-deploiement-notification-T3.md §5).
# LECTURE SEULE sur la base ; lit la pile de production (docker, journaux) : fait partie d'un go.
# Nombres et états seulement : aucune adresse, aucun message, aucun point d'accès push, aucune clé.
# Usage : check-notification-t3.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques seuls (appelé par go-notification-t3.sh)
#   essai : à lancer APRES l'essai réel ; exige en plus la trace des trois gestes (assigner, commenter,
#           déplacer), leurs notifications créées par notification-service et une bannière acceptée par un
#           service push. T0 par défaut : celui de la dernière bascule ($D/nt3-T0.txt).
# Code de sortie : 0 = conforme, 1 = au moins un critère rouge (ou usage), 2 = seul l'essai est incomplet.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
MODE="${1:-}"
case "$MODE" in chaud | essai) ;; *) echo "usage : check-notification-t3.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/nt3-T0.txt" 2> /dev/null)}"
[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
[ -f "$D/verify-nt3/baseline.json" ] || { echo "référence absente : $D/verify-nt3/baseline.json"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
ko=0
incomplet=0
doublons=""
bad() { echo "ROUGE : $*"; ko=1; }

echo "contrôle notification T3 ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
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
  for k in 1 2 3; do
    grep -qx "NOTIFICATION_T${k}_UPSTREAM=notification:8080" <<< "$A" || bad "T$k n'est pas servie par notification"
  done
else bad "amonts illisibles"; fi
if reseaux=$(docker inspect "$PROJET-notification-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' 2> /dev/null) &&
  [[ " $reseaux" == *" ${PROJET}_push_egress "* ]]; then echo "sortie réseau : attachée"
else bad "réseau de sortie non attaché à notification"; fi

W=$(docker logs --since "$T0" "$PROJET-web-1" 2>&1) || { bad "journal de web illisible (docker logs)"; W=""; }
n() { printf '%s\n' "$W" | grep -cE "$1"; }
occ=$(import_occupe <<< "$W")
x=$(($(n '" 5[0-9]{2} ') - occ))
q=$(n '" [0-9]{3} ')
[ "$q" -ge 1 ] || bad "aucune requête dans le journal de web depuis T0 : rien n'est contrôlé"
i200=$(n '"POST /internal/notifications HTTP/1\.1" 200 [0-9]+ upstream=[0-9.]+:8080/200')
irefus=$(n '"POST /internal/notifications HTTP/1\.1" (401|403|404|413) ')
echo "requêtes web : $q ; 5xx : $x ; appels de board servis par notification : $i200 ; refusés : $irefus"
echo "503 « import en cours » (à part) : $occ"
! import_bloque <<< "$W" || bad "import bloqué : plus de 3 réponses 503 « import en cours », ou aucun 201 ni 400 de l'import après la dernière"
[ "$x" = 0 ] || bad "$x réponses 5xx"
[ "$irefus" = 0 ] || bad "appel interne refusé : le message de board est perdu (outbox FAILED)"

# compte SERVICE MOTIF : « illisible » (donc rouge) si docker logs échoue ; un journal vide est normal ici.
compte() {
  l=$(docker logs --since "$T0" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  # Dans le journal d'api seulement : une sonde {} refusée en 400 par InternalNotificationController
  # (déploiement commun, portes) n'est pas une erreur.
  if [ "$1" = api ]; then l=$(grep -vE 'Uncaught PHP Exception [^ ]*BadRequestHttpException: \\"Le champ \\"eventId\\" est obligatoire\.\\" at InternalNotificationController\.php line ' <<< "$l"); fi
  if [ "$1" = api ]; then l=$(sans_4xx <<< "$l") || { echo illisible; return; }; fi
  grep -cE "$2" <<< "$l"
}
en=$(compte notification ' ERROR ')
eb=$(compte board ' ERROR ')
ei=$(compte identity ' ERROR ')
ea=$(compte api 'Uncaught|CRITICAL')
echo "ERROR : notification $en board $eb identity $ei ; api (Uncaught, CRITICAL) $ea"
[ "$en $eb $ei $ea" = "0 0 0 0" ] || bad "erreurs dans les journaux"

o=$(dbq 'select concat((select count(*) from board.outbox_message where status="PENDING" and timestampdiff(second,available_at,utc_timestamp())>60),"/",(select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED"))')
echo "outbox (en retard / en échec) : $o"
[ "$o" = "0/0" ] || bad "messages en retard ou en échec (ou base illisible)"

# Bannières (D-NOTIF-T3-7) : un refus d'un service push seul n'impose pas le retour. Rouge si 401 ou 403 (clé
# VAPID), ou échecs sur plusieurs hôtes. last_error ne contient qu'un code et un hôte.
vk=$(compte notification 'push refusé status=40[13] ')
hotes=$(dbq 'select count(distinct substring_index(last_error," ",-1)) from notification.push_delivery where status="FAILED" and last_error<>"abandoned"')
f=$(dbq 'select count(*) from notification.push_delivery where status="FAILED"')
echo "file push : FAILED $f, hôtes en échec $hotes ; refus 401/403 : $vk"
[ "$vk" = 0 ] || bad "refus 401/403 d'un service push (clé VAPID suspecte), ou journal illisible"
if [[ "$hotes" =~ ^[0-9]+$ ]]; then [ "$hotes" -le 1 ] || bad "échecs d'envoi sur plusieurs hôtes"
else bad "file push illisible"; fi

chmod 777 "$D/verify-nt3" 2> /dev/null
OUT="$D/verify-check-nt3-$(date -u +%m%d-%H%M%S).log"
docker compose --profile notification run --rm --no-deps -T -v "$D/verify-nt3:/verify" notification \
  --notification.verify=check --notification.verify.baseline-file=/verify/baseline.json > "$OUT" 2>&1
rc=$?
grep -E '^V-N' "$OUT" | tr '\n' ' '
echo
echo "verify=check exit=$rc"
case "$rc" in
  0) ;;
  2)
    # Compteurs en hausse : V-N6.echecs est jugé ci-dessus ; V-N5 (mêmes notifications à moins de 5 s) peut
    # monter avec l'usage (refaire deux fois le même geste), accepté seulement au contrôle d'après essai.
    ref=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-nt3:/verify" --entrypoint cat notification \
      /verify/baseline.json 2> /dev/null) || ref=""
    [ -n "$ref" ] || bad "référence illisible"
    vues=0
    while IFS='=' read -r k v; do
      b=$(grep -oE "\"$k\":[0-9]+" <<< "$ref" | cut -d: -f2)
      [ "$v" -le "${b:-0}" ] && continue
      vues=$((vues + 1))
      echo "en hausse : $k ${b:-0} -> $v"
      case "$k" in
        V-N6.echecs) ;;
        V-N5.*)
          if [ "$MODE" = essai ]; then doublons="${b:-0} -> $v"
          else bad "doublons de notifications en hausse (V-N5)"; fi
          ;;
        *) bad "compteur en hausse : $k" ;;
      esac
    done <<< "$(grep -E '^V-N[0-9]\.[a-z0-9_]+=[0-9]+$' "$OUT")"
    [ "$vues" -ge 1 ] || bad "verify signale une hausse introuvable (détail : $OUT)"
    ;;
  *) bad "verify en erreur (détail : $OUT)" ;;
esac

if [ "$MODE" = essai ]; then
  a=$(n '"POST /api/cards/[0-9]+/assignees HTTP/[^"]*" 200 ')
  c=$(n '"POST /api/cards/[0-9]+/comments HTTP/[^"]*" 201 ')
  m=$(n '"POST /api/cards/[0-9]+/move HTTP/[^"]*" 200 ')
  echo "essai, gestes réussis depuis T0 : assigner $a ; commenter $c ; déplacer $m"
  # notification.created_at et push_subscription.last_success_at sont en heure de Paris, la file en UTC.
  paris=$(perl -MPOSIX=strftime,tzset -MTime::Local=timegm -e '@t = $ARGV[0] =~ /^(\d+)-(\d+)-(\d+)T(\d+):(\d+):(\d+)/ or die; $e = timegm($t[5], $t[4], $t[3], $t[2], $t[1] - 1, $t[0]); $ENV{TZ} = "Europe/Paris"; tzset(); print strftime("%Y-%m-%d %H:%M:%S", localtime($e))' "$T0") || paris=""
  [ -n "$paris" ] || bad "conversion de T0 impossible"
  utc="${T0%Z}"
  utc="${utc/T/ }"
  lignes=""
  for t in card_assigned card_comment card_moved; do
    v=$(dbq "select count(*) from taskora.notification where type='$t' and created_at >= '$paris'")
    lignes="$lignes $t=$v"
    [[ "$v" =~ ^[0-9]+$ ]] && [ "$v" -ge 1 ] || incomplet=1
  done
  echo "notifications créées depuis T0 :$lignes"
  done_=$(dbq "select count(*) from notification.push_delivery where status='DONE' and created_at >= '$utc'")
  recu=$(dbq "select count(*) from taskora.push_subscription where last_success_at >= '$paris'")
  echo "bannières : envois terminés depuis T0 $done_ ; appareils servis depuis T0 $recu"
  [ "$a" -ge 1 ] && [ "$c" -ge 1 ] && [ "$m" -ge 1 ] || incomplet=1
  [ "$i200" -ge 3 ] || incomplet=1
  [[ "$done_" =~ ^[0-9]+$ ]] && [ "$done_" -ge 1 ] || incomplet=1
  [[ "$recu" =~ ^[0-9]+$ ]] && [ "$recu" -ge 1 ] || incomplet=1
  [ "$incomplet" = 0 ] || echo "essai incomplet : sans essai, la tranche n'est pas conforme (D-SURV-ESSAI)"
fi
# Affiché juste avant le verdict : un geste répété à moins de 5 s l'explique, sinon c'est un doublon.
if [ -n "$doublons" ]; then
  echo "ATTENTION : doublons de notifications en hausse (V-N5 $doublons). A examiner avant de déclarer la tranche conforme :"
  echo "  avez-vous fait deux fois le même geste en moins de 5 s ? Sinon (notification reçue en double) : retour arrière."
  echo "  Retour arrière : cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80"
fi
if [ "$ko" = 0 ] && [ "$incomplet" = 1 ]; then
  echo "ESSAI INCOMPLET : finis l'essai et relance"
  exit 2
elif [ "$ko" = 0 ]; then echo "CONTROLE $MODE : CONFORME"
else
  echo "CONTROLE $MODE : NON CONFORME"
  echo "Retour arrière : cd $CHECKOUT && docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80"
fi
exit "$ko"
