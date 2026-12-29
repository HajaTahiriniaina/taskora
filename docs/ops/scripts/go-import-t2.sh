#!/bin/bash
# Bascule de T2 d'import-service (transfert des fichiers Trello), une seule clé : IMPORT_T2_UPSTREAM.
# Plan : docs/ops/plan-deploiement-import-T2.md §4. A lancer par l'utilisateur, après la vérification Q-T2-3 :
#   TRELLO_REDIRECTION=verifiee bash go-import-t2.sh
# DRY=1 : portes seulement (lecture, aucune sauvegarde, référence ni commutation).
# S'arrête avant toute commutation si une porte est rouge. Après la commutation, un contrôle rouge ou une
# interruption remet T2 sur api:80.
# SANS_REPETITION=1 : dispense explicite de la répétition de T2.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
BOARD_D=$HOME/taskora-backups/bascule-board-2026-12
D_ATTACH="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
export D="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
stop() { echo "ARRET : $* (rien n'a été commuté)"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || stop "session.sh"
# shellcheck source=commun-import-t2.sh
. "$OPS/commun-import-t2.sh" || stop "commun-import-t2.sh"
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80"
command -v jq > /dev/null || stop "outil absent : jq"
ROUTE=/api/boards/999999/trello-files

# Identifiants des conteneurs, attachment et import compris. Code 1 si l'un est illisible.
ids_t2() {
  local s l r=0
  ids || r=1
  for s in attachment import; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}') || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}
# Valeur non secrète lue dans la configuration compose résolue ; la configuration entière n'est jamais affichée.
config_jq() { docker compose --profile import --profile attachment config --format json 2> /dev/null | jq -r "$1"; }
REP_CHEMINS="services/board-service services/import-service services/attachment-service services/pom.xml frontend backend docker-compose.yml"
# Code 0 si les chemins $2 du checkout déployé sont ceux du commit $1. Commit inconnu ou git en échec : code 1.
meme_code() {
  local s
  # shellcheck disable=SC2086 # liste de chemins sans espace
  git -C "$CHECKOUT" diff --quiet "$1" -- $2 2> /dev/null || return 1
  # shellcheck disable=SC2086
  s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=all -- $2 2> /dev/null) || return 1
  [ -z "$s" ]
}
BESOIN_MIO=9472

echo "== 0. Vérification Q-T2-3 (redirection des téléchargements de Trello)"
[ "${TRELLO_REDIRECTION:-}" = verifiee ] ||
  stop "Q-T2-3 non attestée : jouer le bloc du plan §2, puis TRELLO_REDIRECTION=verifiee si aucun hôte hors trello.com et api.trello.com n'est apparu"
m=$(docker info --format '{{.MemTotal}}' 2> /dev/null) || m=""
case "$m" in '' | *[!0-9]*) stop "mémoire allouée à Docker illisible" ;; esac
[ "$m" -ge $((BESOIN_MIO * 1048576)) ] || stop "mémoire allouée à Docker insuffisante : $((m / 1048576)) Mio, requis $BESOIN_MIO"

echo "== 1. Pré-contrôle (services, redémarrages, disque)"
SHOW=1 bash "$OPS/precontrole.sh" || stop "pré-contrôle rouge"
for s in import attachment board; do
  l=$(docker inspect "$PROJET-$s-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{.State.Health.Status}}' 2> /dev/null) || l=absent
  echo "$s: $l"
  [ "$l" = "running=true restarts=0 health=healthy" ] || stop "$s absent ou non sain ($l)"
done

echo "== 2. Amonts attendus"
A=$(amonts) && [ -n "$A" ] || stop "amonts illisibles"
for k in IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080 \
  IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=api:80; do
  grep -qx "$k" <<< "$A" || stop "amont attendu absent : $k"
done
echo "amonts conformes"

echo "== 3. Marques des tranches précédentes"
for n in 2 4; do
  t=$(cat "$D_ATTACH/at$n-T0.txt" 2> /dev/null)
  [ -n "$t" ] && [ "$(cat "$D_ATTACH/at$n-conforme.txt" 2> /dev/null)" = "$t" ] ||
    stop "attachment T$n non conforme : marque at$n-conforme.txt absente ou d'une autre bascule"
done
t=$(cat "$D/i1-T0.txt" 2> /dev/null)
[ -n "$t" ] && awk -v p="CONFORME import-T1 T0=$t " 'index($0, p) == 1 && length($0) > length(p) { v = 1 } END { exit !v }' "$OPS/../conformite-tranches.md" 2> /dev/null ||
  stop "import T1 non conforme : T0 absent, ou ligne « CONFORME import-T1 T0=$t » absente de docs/ops/conformite-tranches.md"
echo "import T1, attachment T2 et T4 : conformes"

echo "== 4. Commit : répétition et images en service"
reussie=0
couvre=""
for f in "$OPS"/../../reviews/*repetition-import-t2*.md; do
  [ -f "$f" ] && grep -qx 'REPETITION_IMPORT_T2=REUSSIE' "$f" || continue
  reussie=1
  for c in $(sed -n 's/^REPETITION_IMPORT_T2_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
    if meme_code "$c" "$REP_CHEMINS"; then couvre=$c; fi
  done
done
if [ -n "$couvre" ]; then echo "répétition : réussie sur $couvre, même code que le checkout déployé"
elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition : DISPENSEE (SANS_REPETITION=1)"
elif [ "$reussie" = 1 ]; then stop "la répétition réussie ne porte pas sur le commit déployé ($REP_CHEMINS)"
else stop "aucun compte rendu de répétition d'import T2 réussie (dispense explicite : SANS_REPETITION=1)"; fi
for s in import attachment board; do
  img=$(docker inspect "$PROJET-$s-1" --format '{{.Image}}') || stop "$s illisible"
  rev=$(docker image inspect "$img" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}') || stop "image de $s illisible"
  [[ "$rev" =~ ^[0-9a-f]{40}$ ]] || stop "image de $s sans étiquette de révision"
  meme_code "$rev" "services/$s-service services/pom.xml" || stop "l'image de $s ($rev) ne porte pas le code du checkout déployé"
  echo "$s : image au commit $rev"
done
# web et api : la porte vaut si l'image porte l'étiquette (dc-construire.sh la pose) ; sinon, le dire.
for s in web:frontend api:backend; do
  chemins=${s#*:}
  s=${s%:*}
  img=$(docker inspect "$PROJET-$s-1" --format '{{.Image}}') || stop "$s illisible"
  rev=$(docker image inspect "$img" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}') || stop "image de $s illisible"
  if [[ "$rev" =~ ^[0-9a-f]{40}$ ]]; then
    meme_code "$rev" "$chemins" || stop "l'image de $s ($rev) ne porte pas le code du checkout déployé"
    echo "$s : image au commit $rev"
  else
    echo "$s : image sans étiquette de révision : son code en service n'est PAS prouvé"
  fi
done

echo "== 5. Droits, secret et relais"
g=$(dbq "select group_concat(concat(TABLE_NAME,'.',COLUMN_NAME,':',PRIVILEGE_TYPE) order by TABLE_NAME,COLUMN_NAME,PRIVILEGE_TYPE) from information_schema.COLUMN_PRIVILEGES where GRANTEE=\"'attachment'@'%'\" and TABLE_NAME in ('card','comment')")
for c in card.cover:UPDATE card.cover_attachment_id:SELECT card.cover_attachment_id:UPDATE card.description:SELECT \
  card.description:UPDATE comment.card_id:SELECT comment.content:SELECT comment.content:UPDATE comment.id:SELECT; do
  [[ ",$g," == *",$c,"* ]] || stop "droit manquant pour attachment : $c"
done
v=$(config_jq '.services["db-init"].environment.ATTACHMENT_GRANT_TRELLO_FILES')
[ "$v" = on ] || stop "ATTACHMENT_GRANT_TRELLO_FILES n'est pas « on » dans le .env racine : le prochain db-init retirerait les droits"
echo "droits en place et persistants"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' "http://import:8080$ROUTE")
[ "$c" = 401 ] || stop "import-service répond $c au lieu de 401 sans jeton"
c=$(docker compose exec -T web curl -s -m 5 -o /dev/null -w '%{http_code}' -X POST http://web:8088/internal/imports/files)
[ "$c" = 401 ] || stop "relais 8088 vers attachment : $c au lieu de 401 sans secret"
# Même secret des deux côtés : requête sans clé d'idempotence, refusée en 400 APRES le contrôle du secret, sans
# rien écrire. Le secret reste dans le conteneur d'import.
c=$(docker compose exec -T import bash -c 'exec 3<> /dev/tcp/web/8088 && printf "POST /internal/imports/files HTTP/1.0\r\nHost: web\r\nX-Internal-Secret: %s\r\nContent-Length: 0\r\n\r\n" "$INTERNAL_SECRET_IMPORT_TO_ATTACHMENT" >&3 && head -n 1 <&3' 2> /dev/null)
case "$c" in
  *" 400 "*) echo "secret d'import accepté par attachment" ;;
  *) stop "attachment refuse le secret d'import (ou relais en échec) : « ${c:-aucune réponse} »" ;;
esac

echo "== 6. Sortie réseau vers Trello"
r=$(docker inspect "$PROJET-import-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}') || stop "réseaux d'import illisibles"
[[ " $r" == *" ${PROJET}_import-egress "* ]] || stop "réseau de sortie non attaché à import"
hors docker compose exec -T import timeout 8 bash -c 'exec 3<> /dev/tcp/trello.com/443' > /dev/null 2>&1 || stop "aucune sortie vers trello.com:443"
echo "sortie ouverte"

echo "== 7. Etat présent des tranches en service (dernière heure au plus, jamais avant la dernière recréation)"
DEPUIS=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
for s in web board attachment import; do
  x=$(docker inspect "$PROJET-$s-1" --format '{{.State.StartedAt}}') || stop "$s illisible"
  x="${x:0:19}Z"
  if [[ "$x" > "$DEPUIS" ]]; then DEPUIS=$x; fi
done
echo "depuis $DEPUIS"
# Le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente, puis on attend sa ligne.
curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable"
fin=$((SECONDS + 30))
until l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) && [[ "$l" == *'/api/health'* ]]; do
  [ "$SECONDS" -lt "$fin" ] || stop "journal de web illisible ou sans la requête de santé"
  sleep 0.5
done
import_attendre "$DEPUIS"
occupes_web() {
  local l
  l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || { echo illisible; return; }
  import_occupe <<< "$l"
}
o1=$(occupes_web)
R=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$DEPUIS")
echo "$R"
o2=$(occupes_web)
porte() { grep -qE -- "$1" <<< "$R" || stop "état non conforme depuis $DEPUIS : $2 (relevé ci-dessus)"; }
echo "503 d'import en cours (à part) : $o2"
[ "$o1" = "$o2" ] && [ "$o1" != illisible ] || stop "journal de web illisible, ou en mouvement : relancer"
l=$(docker logs --since "$DEPUIS" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
! import_bloque <<< "$l" || stop "$IMPORT_BLOQUE_DIT (depuis $DEPUIS)"
porte '^5xx hors EN1 des notifications: 0$' "réponses 5xx, ou journal de web illisible"
porte '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification"
porte '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
porte '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
porte 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
for s in import attachment; do
  l=$(docker logs --since "$DEPUIS" "$PROJET-$s-1" 2>&1) || stop "journal de $s illisible"
  [ "$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l")" = 0 ] || stop "erreurs dans le journal de $s depuis $DEPUIS"
done
[ "${DRY:-0}" = 1 ] && { echo "DRY : portes vertes, arrêt avant sauvegarde"; exit 0; }

echo "== 8. Sauvegarde, relevés, références"
S=$(dump "avant-i2-$(date -u +%Y%m%d-%H%M%S)")
echo "$S"
case "$S" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
ids_t2 > "$D/i2-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
amonts > "$D/i2-amonts-avant.txt" || stop "amonts illisibles"
outbox
for s in import board attachment; do
  dir="$D/verify-i2-$s"
  mkdir -p "$dir" && chmod 700 "$D" && chmod 777 "$dir" || stop "dossiers des références" # parent en 0700
  rm -f "$dir/baseline.json"
  B=$(docker compose --profile "$s" run --rm --no-deps -T -v "$dir:/verify" "$s" \
    "--$s.verify=baseline" "--$s.verify.baseline-file=/verify/baseline.json" < /dev/null 2>&1)
  rc=$?
  [ "$rc" = 0 ] && [ -s "$dir/baseline.json" ] || stop "référence de $s en échec (code $rc)"
  if [ "$s" = import ]; then
    for v in V-I3.statut_inconnu V-I4.url_hors_motif V-I7.prises_expirees; do
      grep -qx "$v=0" <<< "$B" || stop "invariant non nul : $v"
    done
  fi
  echo "référence de $s prise"
done

echo "== 9. Bascule T2 d'import"
sonde_start i2 "$ROUTE" /api/boards /api/me /api/health
COMMUTE=0
# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal.
revenir() {
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"
  sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=api:80 2>&1)
  echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $RETOUR_CMD"
  elif grep -x 'IMPORT_T2_UPSTREAM=api:80' <<< "$a"; then echo "T2 d'import de nouveau servie par Symfony."
  else echo "RETOUR NON CONFIRME. Lancer à la main : $RETOUR_CMD"; fi
  echo "$CONSIGNE_RETOUR_I2"
}
sortie() {
  trap '' INT TERM HUP PIPE
  sonde_stop
  [ "$COMMUTE" = 0 ] || revenir
}
trap sortie EXIT
trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
# lignes N : attend que la sonde de la route de T2 ait N relevés (30 s au plus) ; aucune attente fixe.
lignes() {
  local fin=$((SECONDS + 30))
  until [ "$(grep -c . "$D/sonde-i2-1.log" 2> /dev/null)" -ge "$1" ]; do
    [ "$SECONDS" -lt "$fin" ] || return 1
    sleep 0.2
  done
}
lignes 20 || stop "sondes muettes"
T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
echo "$T0" > "$D/i2-T0.txt" || stop "T0 non enregistré"
echo "T0=$T0"
COMMUTE=1
docker compose exec -T web taskora-upstream set IMPORT_T2_UPSTREAM=import:8080
rc=$?
n=$(grep -c . "$D/sonde-i2-1.log" 2> /dev/null)
ko=0
bad() { echo "ROUGE : $*"; ko=1; }
# 100 relevés après la commutation : environ 10 à 20 s de trafic sur la nouvelle route.
lignes $((n + 100)) || bad "sondes arrêtées après la commutation"
sonde_stop

echo "== 10. Contrôles à chaud"
[ "$rc" = 0 ] || bad "commande de bascule, code $rc"
if amonts > "$D/i2-amonts-apres.txt"; then
  sed 's#^IMPORT_T2_UPSTREAM=import:8080$#IMPORT_T2_UPSTREAM=api:80#' "$D/i2-amonts-apres.txt" | diff "$D/i2-amonts-avant.txt" - || bad "un autre amont a changé"
else bad "amonts illisibles"; fi
if ids_t2 > "$D/i2-ids-apres.txt"; then diff "$D/i2-ids-avant.txt" "$D/i2-ids-apres.txt" || bad "un conteneur a changé"
else bad "identifiants des conteneurs illisibles"; fi
P=$(sonde_bilan i2)
echo "$P"
echo "$P" | awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' || bad "sondes"
[ "$ko" = 0 ] || export IMPORT_ATTENTE_S=0 # rouge acquis : le retour arrière n'attend pas la fin d'un import
bash "$OPS/check-import-t2.sh" chaud "$T0" || bad "contrôle à chaud"
[ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
COMMUTE=0

echo
echo "T2 D'IMPORT BASCULEE, contrôles à chaud verts. T0=$T0."
echo "1. Aligner .env (vous seul) : IMPORT_T2_UPSTREAM=import:8080"
echo "2. Faire l'essai réel à l'écran (plan §5)."
echo "3. Puis le contrôle complet : bash $OPS/check-import-t2.sh essai"
echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme."
echo "Retour arrière : $RETOUR_CMD"
echo "$CONSIGNE_RETOUR_I2"
echo "Après un retour arrière, remettre IMPORT_T2_UPSTREAM=api:80 dans le .env (vous seul)."
