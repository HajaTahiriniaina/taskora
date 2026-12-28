#!/bin/bash
# Contrôle d'attachment-service après la bascule de T1 (plan-deploiement-attachment-P3-T0-T1.md §3).
# LECTURE SEULE sur la base ; lit la pile de production (docker, journaux) : fait partie d'un go.
# Nombres et états seulement : aucune clé de stockage, aucun nom de fichier, aucun secret.
# Usage : check-attachment-t1.sh chaud|essai [T0_UTC]
#   chaud : contrôles techniques seuls (appelé par go-attachment-t1.sh)
#   essai : à lancer APRES l'essai ; exige en plus, dans le journal de web depuis T0 et hors requêtes des
#           scripts (curl), les quatre gestes : image affichée, aperçu d'un fichier texte, téléchargement,
#           et contenu d'une pièce jointe refusé (404) à un compte non membre du tableau.
#           Conforme : pose la marque $D/at1-conforme.txt (bascule), effacée par tout contrôle rouge relancé, et
#           $D/at1-acquitte.txt (instant contrôlé, depuis lequel la porte de T2 relit T1) ; les 5xx écartés
#           vont dans $D/at1-ecartes.txt.
#           T0 par défaut : celui de la dernière bascule ($D/at1-T0.txt). Après un 5xx consigné qui a effacé
#           la marque : refaire les gestes, puis « essai <instant UTC après ce 5xx> ».
# Code de sortie : 0 = conforme, 1 = au moins un critère rouge (ou usage), 2 = seul l'essai est incomplet.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
MODE="${1:-}"
case "$MODE" in chaud | essai) ;; *) echo "usage : check-attachment-t1.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
T0="${2:-$(cat "$D/at1-T0.txt" 2> /dev/null)}"
[ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
[ -f "$D/verify-at1/baseline.json" ] || { echo "référence absente : $D/verify-at1/baseline.json"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
# shellcheck source=commun-attachment.sh
. "$OPS/commun-attachment.sh" || exit 1
ko=0
incomplet=0
bad() { echo "ROUGE : $*"; ko=1; rm -f "$D/at1-conforme.txt"; }

echo "contrôle attachment T1 ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
# shellcheck disable=SC2086 # un service par mot
att_sains $ATT_SERVICES || bad "un service n'est pas sain"
h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
echo "santé publique : $h"
[ "$h" = 200 ] || bad "santé publique $h"
a=$(att_amont ATTACHMENT_T1_UPSTREAM) || a=illisible
echo "ATTACHMENT_T1_UPSTREAM=$a"
[ "$a" = attachment:8080 ] || bad "T1 n'est pas servie par attachment"

import_attendre "$T0"
W=$(docker logs --since "$T0" "$PROJET-web-1" 2>&1) || { bad "journal de web illisible (docker logs)"; W=""; }
n() { grep -cE "$1" <<< "$W"; }
q=$(n '" [0-9]{3} ')
occ=$(import_occupe <<< "$W")
x=$(($(n '" 5[0-9]{2} ') - occ))
echo "503 « import en cours » (à part) : $occ"
! import_bloque <<< "$W" || bad "$IMPORT_BLOQUE_DIT"
[ "$q" -ge 1 ] || bad "aucune requête dans le journal de web depuis T0 : rien n'est contrôlé"
echo "requêtes web : $q ; 5xx : $x ; sur /uploads/ : $(n ' /uploads/[^"]*" [0-9]{3} ') requêtes, 403 : $(n ' /uploads/[^"]*" 403 '), 404 : $(n ' /uploads/[^"]*" 404 ') (sondes comprises)"
[ "$x" = 0 ] || {
  bad "$x réponses 5xx"
  grep -E '" 5[0-9]{2} ' <<< "$W" | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | att_masque | sort | uniq -c | head
}
ea=$(att_compte attachment "$T0" ' ERROR ')
eb=$(att_compte board "$T0" ' ERROR ')
ei=$(att_compte identity "$T0" ' ERROR ')
en=$(att_compte notification "$T0" ' ERROR ')
ep=$(att_compte api "$T0" 'Uncaught|CRITICAL')
echo "ERROR : attachment $ea board $eb identity $ei notification $en ; api (Uncaught, CRITICAL) $ep"
[ "$ea $eb $ei $en $ep" = "0 0 0 0 0" ] || bad "erreurs dans les journaux"
s=$(att_compte attachment "$T0" 'X-Amz-(Signature|Credential)')
[ "$s" = 0 ] || bad "URL signée dans le journal d'attachment (ou journal illisible) : $s ligne(s)"

OUT="$D/verify-check-at1-$(date -u +%m%d-%H%M%S).log"
att_verify check "$D/verify-at1" "$OUT"
rc=$?
grep -E '^V-ATT' "$OUT" | tr '\n' ' '
echo
echo "verify=check exit=$rc"
[ "$rc" = 0 ] || bad "verify (détail : $OUT)"

if [ "$MODE" = essai ]; then
  nav=$(grep -v '"curl/' <<< "$W")
  g() { grep -cE "$1" <<< "$nav"; }
  i=$(g '"GET /uploads/[^" ?]+ HTTP/[^"]*" (200|206|301|302|304) ')
  p=$(g '"GET /api/attachments/[0-9]+/content HTTP/[^"]*" 200 ')
  t=$(g '"GET /uploads/[^" ?]+\?download=1 HTTP/[^"]*" (200|206|301|302|304) ')
  echo "essai (réussites depuis T0) : image affichée $i ; aperçu d'un fichier $p ; téléchargement $t"
  # Refus à un non-membre : la même pièce jointe servie (200) à un compte et refusée (404) à un autre. Un 404
  # qui suit une suppression (pièce, carte, liste, tableau, commentaire, corbeille) ne prouve rien, sauf si la
  # pièce est de nouveau servie ensuite.
  refus=0
  for id in $(sed -nE 's#.*"GET /api/attachments/([0-9]+)/content HTTP/[^"]*" 404 .*#\1#p' <<< "$nav" | sort -u); do
    awk -v id="$id" '
      $0 ~ "\"DELETE /api/(attachments/" id "|(cards|lists|boards|comments)/[0-9]+|[^\" ?]*trash[^\" ?]*)([?][^\" ]*)? HTTP/[^\"]*\" 2" { supprime = 1 }
      /"curl\// { next }
      $0 ~ "\"GET /api/attachments/" id "/content HTTP/[^\"]*\" 200 " { vu = 1; if (attente) prouve = 1 }
      $0 ~ "\"GET /api/attachments/" id "/content HTTP/[^\"]*\" 404 " { if (supprime) attente = 1; else refuse = 1 }
      END { exit !(vu && (refuse || prouve)) }' <<< "$W" && refus=$((refus + 1))
  done
  echo "essai : contenu refusé à un compte non membre $refus"
  if [ "$refus" = 0 ]; then
    incomplet=1
    id=$(sed -nE 's#.*"GET /api/attachments/([0-9]+)/content HTTP/[^"]*" 200 .*#\1#p' <<< "$nav" | tail -n 1)
    echo "essai incomplet : connecté avec un compte non membre du tableau, console du navigateur, coller :"
    echo "  fetch('/api/attachments/${id:-<identifiant après le geste b>}/content',{headers:{Authorization:'Bearer '+localStorage.getItem('taskora.token')}}).then(r=>console.log(r.status))"
    echo "  attendu : 404"
    echo "  après une suppression dans l'application, rouvrir ensuite l'aperçu de cette pièce avec un compte membre"
  fi
  [ "$i" -ge 1 ] && [ "$p" -ge 1 ] && [ "$t" -ge 1 ] || {
    echo "essai incomplet : sans essai, la tranche n'est pas conforme (D-SURV-ESSAI)"
    incomplet=1
  }
fi
if [ "$ko" = 0 ] && [ "$incomplet" = 1 ]; then
  echo "ESSAI INCOMPLET : finis l'essai et relance"
  exit 2
elif [ "$ko" = 0 ]; then
  [ "$MODE" != essai ] || att_marque 1 "$T0" || bad "marques de T1 non posées (journal de web ou $D illisible)"
  [ "$ko" != 0 ] || echo "CONTROLE $MODE : CONFORME"
fi
if [ "$ko" != 0 ]; then
  echo "CONTROLE $MODE : NON CONFORME"
  att_retour_ordre 1
fi
exit "$ko"
