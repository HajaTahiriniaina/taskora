#!/bin/bash
# GO-A2 : bascule de T1 d'attachment (diffusion /uploads/ et contenu d'une pièce jointe, lecture seule), une
# seule clé : ATTACHMENT_T1_UPSTREAM. Plan : docs/ops/plan-deploiement-attachment-P3-T0-T1.md §3.
# Après le déploiement commun (image, base, volumes, variables d'attachment) et mesures-attachment-t1.sh.
# A lancer par l'utilisateur : bash go-attachment-t1.sh
# DRY=1 : portes seulement (lecture), sans écriture sur le stockage, sauvegarde, référence ni commutation.
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge (ou une
# interruption du script) remet T1 sur api:80.
# Dérogations explicites : SANS_REPETITION=1 (répétition de T1), CLE_PARTAGEE=1 (clé d'accès d'api).
# Mesures de moins de 24 h exigées.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
# shellcheck disable=SC2034 # lu par commun-attachment.sh (att_tranches_precedentes)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
export D="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-attachment.sh
. "$OPS/commun-attachment.sh" || stop "commun-attachment.sh"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"

echo "== 2. Amonts attendus"
att_exige_amonts IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=api:80 ATTACHMENT_T2_UPSTREAM=api:80 \
  ATTACHMENT_T3_UPSTREAM=api:80 ATTACHMENT_T4_UPSTREAM=api:80

echo "== 3. Mesures et répétition"
M="$D/mesures-attachment-t1.txt"
grep -qx 'VERDICT_T1=OK' "$M" 2> /dev/null || stop "mesures absentes ou rouges : lancer mesures-attachment-t1.sh"
e=$(sed -n 's/^MESURES_EPOCH=//p' "$M")
case "$e" in '' | *[!0-9]*) stop "mesures sans date : relancer mesures-attachment-t1.sh" ;; esac
age=$(($(date +%s) - e))
[ "$age" -ge 0 ] && [ "$age" -le 86400 ] || stop "mesures de plus de 24 h : relancer mesures-attachment-t1.sh"
echo "mesures : OK (il y a $((age / 60)) min)"
ref=$(sed -n 's/^DEROGATION_M3_M6=//p' "$M")
[ -z "$ref" ] || echo "dérogation M3/M6 : $ref (docs/specs/decisions.md)"
# Le compte rendu doit porter la ligne « REPETITION_ATTACHMENT_T1=REUSSIE » : sa présence ne suffit pas.
if grep -qx 'REPETITION_ATTACHMENT_T1=REUSSIE' "$OPS"/../../reviews/*repetition-attachment-t1*.md 2> /dev/null; then echo "répétition T1 : réussie (compte rendu)"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T1 : DISPENSEE (SANS_REPETITION=1)"
else stop "aucun compte rendu de répétition de T1 réussie (dispense explicite : SANS_REPETITION=1)"; fi

echo "== 4. attachment déployé non routé, même stockage qu'api, droits"
# Une surcouche d'attachment posée à la place de celle de notification (COMPOSE_FILE) retirerait la sortie
# push à la recréation suivante. La configuration résolue contient des secrets : jamais affichée ni écrite.
command -v jq > /dev/null || stop "outil absent : jq"
r=$(docker inspect "$PROJET-notification-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}') || stop "réseaux de notification illisibles"
t2=$(att_amont NOTIFICATION_T2_UPSTREAM) || stop "amonts illisibles"
if [[ " $r" == *" ${PROJET}_push_egress "* ]] || [ "$t2" = notification:8080 ]; then
  r=$(docker compose --profile notification --profile attachment config --format json 2> /dev/null | jq -r '.services.notification.networks | keys[]') ||
    stop "configuration compose illisible"
  grep -qx push_egress <<< "$r" || stop "la configuration résolue retire push_egress à notification : docker-compose.notification-egress.yml absent de COMPOSE_FILE"
  echo "notification : push_egress gardé par la configuration résolue"
else echo "notification : pas de sortie push en service (T2 non préparée)"; fi
att_stockage_identique
att_service_pret
if [ "$ATT_PILOTE" = local ]; then
  n=$(att_illisibles) || stop "volume uploads illisible depuis attachment"
  [ "$n" = 0 ] || stop "$n entrées du volume uploads illisibles par attachment (ACL : service uploads-acl)"
  echo "volume uploads : tout est lisible par attachment"
fi
interne() { docker compose exec -T web curl -s -m 5 "$@" < /dev/null; }
c=$(interne -o /dev/null -w '%{http_code}' http://attachment:8080/api/attachments/0/content)
[ "$c" = 401 ] || stop "attachment répond $c au lieu de 401 sur /api/attachments/0/content : image sans T1"
g=$(dbq "select count(*) from information_schema.TABLE_PRIVILEGES where GRANTEE=\"'attachment'@'%'\" and TABLE_SCHEMA='taskora' and TABLE_NAME='attachment' and PRIVILEGE_TYPE='SELECT'")
[ "$g" = 1 ] || stop "droit SELECT du compte attachment sur taskora.attachment absent (db-init du déploiement commun)"
CLE=$(att_cles_images 1) || stop "base illisible"
ANCIENNE=$(att_cles_images 1 ASC) || stop "base illisible"
[ -n "$CLE" ] && [ -n "$ANCIENNE" ] || stop "aucune image en base : accès à un objet réel impossible à éprouver"
# Avant toute commutation : attachment donne accès à un objet réel récent et au plus ancien (forme de clé,
# droits du volume, préfixe).
c=$(att_suivre attachment:8080 "$CLE")
case "$c" in 200 | 206) echo "objet réel servi par attachment, non routé : $c" ;; *) stop "attachment ne donne pas accès à un objet réel (code $c)" ;; esac
c=$(att_suivre attachment:8080 "$ANCIENNE")
case "$c" in 200 | 206) echo "image ancienne servie par attachment, non routé : $c" ;; *) stop "attachment ne donne pas accès à l'image la plus ancienne (code $c)" ;; esac
echo "image T1 en service, droits en place"

echo "== 5. Tranches précédentes (board, notification)"
DEPUIS=$(att_depuis "$(cat "$D/at1-T0.txt" 2> /dev/null)") || stop "fenêtre illisible"
echo "depuis $DEPUIS"
att_tranches_precedentes "$DEPUIS"
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant le contrôle du stockage (écriture) et la sauvegarde"; exit 0; }

echo "== 6. Contrôle du stockage (1 objet écrit, relu, supprimé), sauvegarde, relevés, référence"
att_storage_check "$D/storage-check-t1.log" || stop "storage-check en échec (journal : $D/storage-check-t1.log)"
echo "storage-check : OK"
S=$(dump "avant-at1-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
att_ids > "$D/at1-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/at1-amonts-avant.txt" || stop "amonts illisibles"
outbox
rm -f "$D/verify-at1/baseline.json"
att_verify baseline "$D/verify-at1" "$D/verify-at1-baseline.log" || stop "référence verify en échec (journal : $D/verify-at1-baseline.log)"
[ -s "$D/verify-at1/baseline.json" ] || stop "référence verify absente"
grep -E '^V-ATT' "$D/verify-at1-baseline.log" | tr '\n' ' '
echo
REF=$(att_latence 200) || stop "mesure de latence de référence impossible"
echo "latence /uploads/ avec Symfony (ms) : $REF"

echo "== 7. Bascule T1"
att_proteger ATTACHMENT_T1_UPSTREAM
sonde_start at1 /api/boards /api/me /api/health /uploads/2000/01/00000000000000000000000000000000/sonde.txt /api/attachments/0/content
sleep 5
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "$T0" > "$D/at1-T0.txt"
echo "T0=$T0"
att_commuter
rc=$?
sleep 60
NOUV=$(att_latence 200)
rl=$?
sonde_stop

echo "== 8. Contrôles à chaud"
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/at1-amonts-apres.txt"; then
  att_amont_seul_change "$D/at1-amonts-avant.txt" "$D/at1-amonts-apres.txt" ATTACHMENT_T1_UPSTREAM attachment:8080 || bad "amonts inattendus"
else bad "amonts illisibles"; fi
if att_ids > "$D/at1-ids-apres.txt"; then diff "$D/at1-ids-avant.txt" "$D/at1-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
for k in "$CLE" "$ANCIENNE"; do
  c=$(att_suivre web "$k")
  echo "objet réel par web : $c"
  case "$c" in 200 | 206) ;; *) bad "objet réel non servi par web (code $c)" ;; esac
done
n=$(att_connexions) || n=illisible
echo "connexions de web vers attachment (60 s) : $n"
case "$n" in illisible | 0) bad "aucune requête de web n'arrive à attachment" ;; esac
echo "latence /uploads/ avec attachment (ms) : $NOUV"
if [ "$rl" != 0 ]; then bad "mesure de latence après bascule"
else
  # D-T1-1 = b : bloquant si p95 d'attachment dépasse celui de Symfony de plus de 20 ms.
  awk -v a="${REF##*p95=}" -v b="${NOUV##*p95=}" 'BEGIN{exit !(b + 0 <= a + 20)}' || bad "latence p95 : plus de 20 ms au-dessus de Symfony"
fi
att_sondes_ok at1 || bad "sondes"
bash "$OPS/check-attachment-t1.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
att_valider

echo
echo "T1 BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : ATTACHMENT_T1_UPSTREAM=attachment:8080"
echo "2. Essai, dans une fenêtre privée du navigateur (le cache masquerait les images) :"
echo "   a. ouvrir un tableau et une carte qui montre une image ;"
echo "   b. ouvrir en aperçu une pièce jointe texte, CSV ou JSON ;"
echo "   c. télécharger une pièce jointe avec le bouton « Télécharger » ;"
echo "   d. avec un second compte, NON membre du tableau : vérifier le refus (404) du contenu ; la commande"
echo "      à coller est donnée par le contrôle tant que ce geste manque."
echo "3. Puis le contrôle complet : bash $OPS/check-attachment-t1.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Retour arrière : $(att_retour_cmd)"
echo "Après un retour arrière, remettre ATTACHMENT_T1_UPSTREAM=api:80 dans le .env (vous seul)."
