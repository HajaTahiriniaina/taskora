#!/bin/bash
# Contrôle après la bascule de T2 d'import-service (plan-deploiement-import-T2.md §5).
# LECTURE SEULE sur la base ; fait partie d'un go. Nombres et états seulement : aucun nom, aucune adresse.
# Usage : check-import-t2.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques seuls (appelé par go-import-t2.sh)
#   essai : APRES l'essai réel à l'écran ; exige en plus sa trace (un transfert, un fichier copié PAR
#           import-service (reçu), « Laisser sur Trello »). T0 par défaut : $D/i2-T0.txt.
# Code de sortie : 0 conforme, 1 au moins un critère rouge (ou usage), 2 seul l'essai est incomplet.
# shellcheck disable=SC2016 # motifs littéraux
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
MODE="${1:-}"
case "$MODE" in chaud | essai) ;; *) echo "usage : check-import-t2.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/i2-T0.txt" 2> /dev/null)}"
[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
for s in import board attachment; do
  [ -f "$D/verify-i2-$s/baseline.json" ] || { echo "référence absente : $D/verify-i2-$s"; exit 1; }
done
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
# shellcheck source=commun-import-t2.sh
. "$OPS/commun-import-t2.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; }

echo "contrôle import T2 ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
for s in web api board identity database converter notification attachment import; do
  l=$(docker inspect "$PROJET-$s-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || l=absent
  echo "$s: $l"
  case "$l" in "running=true restarts=0 health=healthy" | "running=true restarts=0 health=-") ;; *) bad "$s : $l" ;; esac
done
h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
echo "santé publique : $h"
[ "$h" = 200 ] || bad "santé publique $h"
gw=""
if A=$(amonts) && [ -n "$A" ]; then
  grep IMPORT <<< "$A"
  grep -qx 'IMPORT_T2_UPSTREAM=import:8080' <<< "$A" || bad "T2 d'import n'est pas servie par import-service"
  grep -qx 'IMPORT_T1_UPSTREAM=import:8080' <<< "$A" || bad "T1 d'import n'est plus servie par import-service"
  grep -qx 'ATTACHMENT_T2_UPSTREAM=attachment:8080' <<< "$A" || bad "attachment T2 n'est plus basculée"
  grep -qx 'ATTACHMENT_T4_UPSTREAM=attachment:8080' <<< "$A" || bad "attachment T4 n'est plus basculée"
  gw=$(sed -n 's/^API_GATEWAY_UPSTREAM=//p' <<< "$A")
else bad "amonts illisibles"; fi
# Qui répond : sans jeton, seul import-service (Spring Security) ajoute X-Frame-Options. Derrière la gateway,
# l'en-tête ne prouve plus rien : la preuve est alors le reçu de copie de l'essai.
if ! r=$(curl -s -m 5 -D - -o /dev/null "$BASE/api/boards/999999/trello-files"); then bad "répondant illisible (curl en échec)"
else
  case "$(head -n 1 <<< "$r")" in *" 401"*) ;; *) bad "401 attendu sans jeton" ;; esac
  if [ "$gw" = gateway:8080 ]; then echo "répondant : derrière la gateway, prouvé par l'essai seulement"
  elif [ "$(grep -ci '^x-frame-options: DENY' <<< "$r")" -ge 1 ]; then echo "répondant : import-service"
  else bad "la réponse ne vient pas d'import-service"; fi
fi

import_attendre "$T0"
W=$(docker logs --since "$T0" "$PROJET-web-1" 2>&1) || { bad "journal de web illisible (docker logs)"; W=""; }
n() { printf '%s\n' "$W" | grep -cE "$1"; }
occ=$(import_occupe <<< "$W") || occ=0
x=$(($(n '" 5[0-9]{2} ') - occ))
q=$(n '" [0-9]{3} ')
[ "$q" -ge 1 ] || bad "aucune requête dans le journal de web depuis T0 : rien n'est contrôlé"
! import_bloque <<< "$W" || bad "$IMPORT_BLOQUE_DIT"
echo "requêtes web : $q ; 503 « import en cours » (à part) : $occ ; 5xx : $x ; sur trello-files : $(n ' /api/boards/[0-9]+/trello-files[^"]*" [0-9]{3} ')"
[ "$x" = 0 ] || bad "$x réponses 5xx"

# compte SERVICE MOTIF : « illisible » (donc rouge) si docker logs échoue.
compte() {
  local l
  l=$(docker logs --since "$T0" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  if [ "$1" = api ]; then l=$(sans_4xx <<< "$l") || { echo illisible; return; }; fi
  printf '%s\n' "$l" | grep -cE "$2"
}
for s in import attachment board identity notification api; do
  motif=' ERROR '
  [ "$s" != api ] || motif='Uncaught|CRITICAL'
  e=$(compte "$s" "$motif")
  o=$(compte "$s" 'java\.lang\.OutOfMemoryError')
  echo "$s : ERROR $e, OutOfMemoryError $o"
  [ "$e $o" = "0 0" ] || bad "erreurs dans le journal de $s, ou journal illisible"
done
f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")')
echo "FAILED : outbox $f"
[ "$f" = 0 ] || bad "envois en échec (ou base illisible)"

for s in import board attachment; do
  chmod 777 "$D/verify-i2-$s" 2> /dev/null
  OUT="$D/verify-check-i2-$s-$(date -u +%m%d-%H%M%S).log"
  docker compose --profile "$s" run --rm --no-deps -T -v "$D/verify-i2-$s:/verify" "$s" \
    "--$s.verify=check" "--$s.verify.baseline-file=/verify/baseline.json" < /dev/null > "$OUT" 2>&1
  rc=$?
  echo "verify=check de $s : code $rc"
  [ "$rc" = 0 ] || bad "verify de $s (détail : $OUT)"
done

if [ "$MODE" = essai ]; then
  t=${T0%Z}
  # Reçus de copie : seul import-service en provoque (Symfony n'écrit pas dans attachment).
  g=$(dbq "select count(*) from attachment.import_file_receipt where created_at >= '${t/T/ }'")
  case "$g" in '' | *[!0-9]*) bad "reçus de copie illisibles"; g=0 ;; esac
  tr=$(n '"POST /api/boards/[0-9]+/trello-files/transfer HTTP/[^"]*" 200 ')
  ab=$(n '"DELETE /api/boards/[0-9]+/trello-files HTTP/[^"]*" 200 ')
  echo "essai (depuis T0) : transferts $tr, fichiers copiés par import-service $g, « Laisser sur Trello » $ab"
  [ "$tr" -ge 1 ] && [ "$g" -ge 1 ] && [ "$ab" -ge 1 ] || {
    echo "essai incomplet : sans essai, la tranche n'est pas conforme (D-SURV-ESSAI)"
    incomplet=1
  }
fi
if [ "$ko" = 0 ] && [ "$incomplet" = 1 ]; then
  echo "ESSAI INCOMPLET : finis l'essai et relance"
  exit 2
elif [ "$ko" = 0 ]; then
  echo "CONTROLE $MODE : CONFORME"
  [ "$MODE" != essai ] || echo "Inscrire dans docs/ops/conformite-tranches.md : CONFORME import-T2 T0=$T0 <référence>"
else
  echo "CONTROLE $MODE : NON CONFORME"
  echo "Retour arrière : cd $CHECKOUT && docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80"
  echo "$CONSIGNE_RETOUR_I2"
fi
exit "$ko"
