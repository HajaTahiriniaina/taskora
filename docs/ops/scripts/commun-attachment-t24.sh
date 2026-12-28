#!/bin/bash
# Parties communes à go-attachment-t2.sh, -t3.sh, -t4.sh et à leurs contrôles. Complète commun-attachment.sh
# (non modifié), à sourcer APRES session.sh et commun-attachment.sh, avec OPS, D, BOARD_D, N (2, 3 ou 4) et
# une fonction « stop » définis. bash 3.2, aucun tube vers « grep -q ». Aucun secret, aucune clé de stockage,
# aucun nom de fichier n'est affiché.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
CLE="ATTACHMENT_T${N}_UPSTREAM"

# Amonts : board et identity basculés ; tranches 1 à N-1 sur attachment ; N et suivantes sur api:80.
att24_amonts_avant() {
  local k t=1
  set -- IDENTITY_UPSTREAM=identity:8080 TRASH_PURGE_OWNER=board
  for k in 1 2 3 4 5; do set -- "$@" "BOARD_T${k}_UPSTREAM=board:8080"; done
  while [ "$t" -le 4 ]; do
    if [ "$t" -lt "$N" ]; then set -- "$@" "ATTACHMENT_T${t}_UPSTREAM=attachment:8080"
    else set -- "$@" "ATTACHMENT_T${t}_UPSTREAM=api:80"; fi
    t=$((t + 1))
  done
  att_exige_amonts "$@"
}

# La tranche précédente a été essayée et contrôlée : marque atN-conforme.txt posée par son contrôle d'essai, qui
# doit porter sur la bascule en cours (un contrôle rouge relancé l'efface). T2 relance en plus le contrôle de T1.
att24_precedente_conforme() {
  local p=$((N - 1)) t d
  t=$(cat "$D/at$p-T0.txt" 2> /dev/null) && [ -n "$t" ] || stop "aucune bascule de T$p enregistrée dans $D (at$p-T0.txt)"
  [ "$(cat "$D/at$p-conforme.txt" 2> /dev/null)" = "$t" ] ||
    stop "T$p non conforme : faire son essai puis « check-attachment-t$p.sh essai » (D-SURV-ESSAI)"
  echo "T$p : contrôle d'essai conforme (bascule du $t)"
  [ "$p" = 1 ] || return 0
  # Relu depuis l'instant jusqu'où l'opérateur a acquitté (essai conforme : la bascule, ou l'instant donné à
  # « essai ») : aucun 5xx ni ERROR postérieur n'échappe, même ancien. Sans cet instant : depuis la bascule.
  # Joué aussi en DRY=1.
  d=$(cat "$D/at1-acquitte.txt" 2> /dev/null) && [[ "$d" > "$t" ]] || d=$t
  echo "contrôle de T1 relancé (depuis $d) :"
  bash "$OPS/check-attachment-t1.sh" chaud "$d" || stop "contrôle de T1 relancé non conforme : T2 ne part pas"
}

# Mineurs 1, 2 et 4 de la revue de T4 (A-ATT-27) : repères de leurs corrections dans le commit $1.
att24_mineurs_presents() {
  local r=$1 src=services/attachment-service/src l
  l=$(git -C "$OPS" ls-tree -r --name-only --full-tree "$r") || return 1
  grep -q '/LocalObjectStorageSymlinkTest\.java$' <<< "$l" &&
    git -C "$OPS" grep -q attenteMax "$r" -- ":/$src/main/java/com/taskora/attachment/application/port/out/ThumbnailGeneratorPort.java" &&
    git -C "$OPS" grep -q ImageHeaderProbe "$r" -- ":/$src/main/java/com/taskora/attachment/application/service/EnsureThumbnailService.java"
}

# L'image « attachment » EN SERVICE contient les mineurs (étiquette org.opencontainers.image.revision posée au
# déploiement commun par SOURCE_REVISION), et la répétition de T4 a été jouée sur ce commit.
att24_revision_t4() {
  local i r
  i=$(docker inspect "$PROJET-attachment-1" --format '{{.Image}}') || stop "conteneur attachment illisible"
  r=$(docker image inspect "$i" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}') ||
    stop "image d'attachment illisible"
  [[ "$r" =~ ^[0-9a-f]{40}$ ]] ||
    stop "image attachment sans révision (${r:-absente}) : construire au déploiement commun avec SOURCE_REVISION=<commit gelé, 40 caractères>"
  git -C "$OPS" cat-file -e "$r^{commit}" 2> /dev/null || stop "révision de l'image inconnue du dépôt : $r (git fetch ?)"
  att24_mineurs_presents "$r" || stop "mineurs 1, 2 et 4 de T4 absents de l'image en service (commit $r) : décision de Paul du 23/12"
  echo "révision de l'image : $r (mineurs 1, 2 et 4 présents)"
  if grep -qx "REPETITION_ATTACHMENT_T4_COMMIT=$r" "$OPS"/../../reviews/*repetition-attachment*.md 2> /dev/null; then
    echo "répétition T4 : jouée sur ce commit"
  elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T4 sur ce commit : DISPENSEE (SANS_REPETITION=1)"
  else stop "répétition de T4 jouée sur un autre commit que $r : la rejouer sur ce commit et le consigner (REPETITION_ATTACHMENT_T4_COMMIT)"; fi
}

# Compte rendu de répétition : une ligne exacte, sinon dispense explicite.
att24_repetition() {
  if grep -qx "REPETITION_ATTACHMENT_T$N=REUSSIE" "$OPS"/../../reviews/*repetition-attachment*.md 2> /dev/null; then
    echo "répétition T$N : réussie (compte rendu)"
  elif [ "${SANS_REPETITION:-0}" = 1 ]; then echo "répétition T$N : DISPENSEE (SANS_REPETITION=1)"
  else stop "aucun compte rendu de répétition de T$N réussie (dispense explicite : SANS_REPETITION=1)"; fi
}

# Depuis le conteneur web (réseaux et noms de la pile), sans jeton ni corps : code HTTP.
att24_code() { # att24_code METHODE CHEMIN
  docker compose exec -T web curl -s -m 10 -o /dev/null -w '%{http_code}' -X "$1" "http://attachment:8080$2" < /dev/null
}
att24_sonde() { # att24_sonde METHODE CHEMIN ATTENDU
  local c
  c=$(att24_code "$1" "$2") || stop "sonde sans réponse : $1 $2 sur attachment"
  echo "sonde $1 $2 : $c"
  [ "$c" = "$3" ] || stop "sonde $1 $2 sur attachment : $c, attendu $3"
}

# Attachment sain, board et notification sans erreur sur la fenêtre, attachment sans ERROR.
att24_etat_present() {
  local e
  att_sains $ATT_SERVICES || stop "un service n'est pas sain"
  att_stockage_identique
  att_service_pret
  DEPUIS=$(att_depuis "$(cat "$D/at$((N - 1))-T0.txt" 2> /dev/null)")
  echo "depuis $DEPUIS"
  att_tranches_precedentes "$DEPUIS"
  e=$(att_compte attachment "$DEPUIS" ' ERROR ')
  [ "$e" = 0 ] || stop "lignes ERROR d'attachment depuis $DEPUIS : $e"
}

# Sauvegarde, référence, sondes, une seule clé, contrôles à chaud. Arguments : routes sondées (sans jeton).
att24_basculer() {
  local s rc ko=0 T0 dos="$D/verify-at$N"
  echo "== Sauvegarde, relevés, référence"
  s=$(dump "avant-at$N-$(date -u +%Y%m%d-%H%M%S)")
  echo "$s"
  case "$s" in *'Dump completed=1') ;; *) stop "sauvegarde incomplète" ;; esac
  att_ids > "$D/at$N-ids-avant.txt" || stop "identifiants des conteneurs illisibles"
  amonts > "$D/at$N-amonts-avant.txt" || stop "amonts illisibles"
  chmod 700 "$D" || stop "dossier de travail"
  rm -f "$dos/baseline.json" "$D/at$N-conforme.txt"
  att_verify baseline "$dos" "$D/at$N-verify-baseline.log"
  rc=$?
  grep -E '^(V-ATT|attachment\.verify)' "$D/at$N-verify-baseline.log" | tr '\n' ' '
  echo
  [ "$rc" = 0 ] && [ -s "$dos/baseline.json" ] || stop "référence d'attachment en échec (code $rc)"

  echo "== Bascule T$N"
  att_proteger "$CLE"
  sonde_start "at$N" "$@"
  sleep 5
  T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
  echo "$T0" > "$D/at$N-T0.txt"
  echo "T0=$T0"
  att_commuter
  rc=$?
  sleep "${ATT24_CHAUD_S:-60}"
  sonde_stop

  echo "== Contrôles à chaud"
  [ "$rc" = 0 ] || { echo "ROUGE : commande de bascule, code $rc"; ko=1; }
  if amonts > "$D/at$N-amonts-apres.txt"; then
    att_amont_seul_change "$D/at$N-amonts-avant.txt" "$D/at$N-amonts-apres.txt" "$CLE" attachment:8080 ||
      { echo "ROUGE : amonts inattendus"; ko=1; }
  else echo "ROUGE : amonts illisibles"; ko=1; fi
  if att_ids > "$D/at$N-ids-apres.txt"; then diff "$D/at$N-ids-avant.txt" "$D/at$N-ids-apres.txt" || { echo "ROUGE : un conteneur a changé"; ko=1; }
  else echo "ROUGE : identifiants des conteneurs illisibles"; ko=1; fi
  att_sondes_ok "at$N" || { echo "ROUGE : sondes"; ko=1; }
  bash "$OPS/check-attachment-t$N.sh" chaud "$T0" || { echo "ROUGE : contrôle à chaud"; ko=1; }
  [ "$ko" = 0 ] || exit 1 # le retour arrière est fait par le trap
  att_valider
  echo
  echo "T$N BASCULEE, contrôles à chaud verts. T0=$T0."
  echo "1. Aligner .env (vous seul) : $CLE=attachment:8080"
  echo "2. Faire l'essai réel dans l'application (plan de déploiement de T$N §5)."
  echo "3. Puis : bash $OPS/check-attachment-t$N.sh essai"
  echo "Sans essai puis contrôle CONFORME, la tranche n'est pas conforme et la suivante ne part pas."
  echo "Retour arrière : $(att_retour_cmd)"
  [ "$N" = 4 ] || echo "Tant que T$N est basculée, ne pas revenir sur une tranche antérieure sans revenir d'abord sur celle-ci."
  echo "Après un retour arrière, remettre $CLE=api:80 dans le .env (vous seul)."
}

# ---------------------------------------------------------------- contrôles (check-attachment-tN.sh)
KO=0
INCOMPLET=0
bad() { echo "ROUGE : $*"; KO=1; rm -f "$D/at$N-conforme.txt"; }
manque() { INCOMPLET=1; echo "essai incomplet : $*"; }
# n MOTIF : lignes du journal de web depuis T0 ; g MOTIF : les mêmes sans les requêtes des scripts (curl).
n() { grep -cE "$1" <<< "$W"; }
g() { grep -cE "$1" <<< "$NAV"; }

# att24_controle_debut MODE T0 : santé, amonts, journaux, envois en échec, verify. Pose T0, T0SQL et W.
att24_controle_debut() {
  local h a t s x q en f rc occ
  MODE=$1
  T0=${2:-$(cat "$D/at$N-T0.txt" 2> /dev/null)}
  case "$MODE" in chaud | essai) ;; *) echo "usage : check-attachment-t$N.sh chaud|essai [T0_UTC]"; exit 1 ;; esac
  [ -n "$T0" ] || { echo "T0 absent : pas de bascule enregistrée dans $D"; exit 1; }
  [ -f "$D/verify-at$N/baseline.json" ] || { echo "référence absente : $D/verify-at$N/baseline.json"; exit 1; }
  T0SQL=${T0/T/ }
  T0SQL=${T0SQL%Z}
  echo "contrôle attachment T$N ($MODE) à $(date -u +%H:%M:%S) UTC, depuis $T0"
  att_sains $ATT_SERVICES || bad "un service n'est pas sain"
  h=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health")
  echo "santé publique : $h"
  [ "$h" = 200 ] || bad "santé publique $h"
  if a=$(amonts) && [ -n "$a" ]; then
    grep ATTACHMENT <<< "$a"
    t=1
    while [ "$t" -le "$N" ]; do
      grep -qx "ATTACHMENT_T${t}_UPSTREAM=attachment:8080" <<< "$a" || bad "T$t n'est pas servie par attachment"
      t=$((t + 1))
    done
  else bad "amonts illisibles"; fi
  import_attendre "$T0"
  W=$(docker logs --since "$T0" "$PROJET-web-1" 2>&1) || { bad "journal de web illisible (docker logs)"; W=""; }
  NAV=$(grep -v '"curl/' <<< "$W")
  q=$(n '" [0-9]{3} ')
  occ=$(import_occupe <<< "$W")
  x=$(($(n '" 5[0-9]{2} ') - occ))
  echo "requêtes web : $q ; 5xx : $x"
  echo "503 « import en cours » (à part) : $occ"
  ! import_bloque <<< "$W" || bad "$IMPORT_BLOQUE_DIT"
  [ "$q" -ge 1 ] || bad "aucune requête dans le journal de web depuis T0 : rien n'est contrôlé"
  local tol=0
  [ "$x" = 0 ] || [ "$N" -lt 3 ] || tol=$(att_apercus_toleres "$W")
  [ "$tol" = 0 ] ||
    echo "à signaler : $tol réponse(s) 502 d'aperçu (document non convertible, DV-23) ; converter sain : pas de retour arrière pour cela"
  [ "$x" = "$tol" ] || {
    bad "$x réponses 5xx"
    grep -E '" 5[0-9]{2} ' <<< "$W" | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | att_masque | sort | uniq -c
  }
  en=""
  for s in attachment board identity notification; do en="$en $s $(att_compte "$s" "$T0" ' ERROR ')"; done
  en="$en api $(att_compte api "$T0" 'Uncaught|CRITICAL')"
  echo "erreurs :$en"
  [ "$en" = " attachment 0 board 0 identity 0 notification 0 api 0" ] || bad "erreurs dans les journaux (ou journal illisible)"
  x=$(att_compte attachment "$T0" 'X-Amz-Signature')
  [ "$x" = 0 ] || bad "signature d'URL dans le journal d'attachment, ou journal illisible"
  f=$(dbq 'select (select count(*) from board.outbox_message where status="FAILED")+(select count(*) from identity.outbox_message where status="FAILED")+(select count(*) from attachment.outbox_message where status="FAILED")' < /dev/null)
  echo "FAILED : $f"
  [ "$f" = 0 ] || bad "envois en échec (ou base illisible)"
  att_verify check "$D/verify-at$N" "$D/at$N-verify-check.log"
  rc=$?
  grep -E '^V-ATT' "$D/at$N-verify-check.log" | tr '\n' ' '
  echo
  echo "verify=check exit=$rc"
  [ "$rc" = 0 ] || bad "verify (détail : $D/at$N-verify-check.log)"
}

# Fin : 0 conforme, 1 rouge, 2 essai incomplet seul.
att24_controle_fin() {
  if [ "$KO" = 0 ] && [ "$INCOMPLET" = 1 ]; then
    echo "ESSAI INCOMPLET : finis l'essai et relance"
    exit 2
  elif [ "$KO" = 0 ]; then
    [ "$MODE" != essai ] || att_marque "$N" "$T0" || bad "marques de T$N non posées (journal de web ou $D illisible)"
    [ "$KO" != 0 ] || {
      echo "CONTROLE $MODE : CONFORME"
      exit 0
    }
  fi
  echo "CONTROLE $MODE : NON CONFORME"
  att_retour_ordre "$N"
  exit 1
}

# Nombre d'événements écrits par attachment-service depuis T0 (Symfony n'écrit jamais dans cette table).
att24_evenements() { # att24_evenements TYPE [condition SQL sur la pièce jointe a]
  if [ -n "${2:-}" ]; then
    dbq "select count(*) from attachment.outbox_message o join taskora.attachment a on a.id=o.aggregate_id where o.type='$1' and o.occurred_at>='$T0SQL' and $2" < /dev/null
  else
    dbq "select count(*) from attachment.outbox_message where type='$1' and occurred_at>='$T0SQL'" < /dev/null
  fi
}
# Aperçus affichés par le navigateur (réponse 200, 301, 302 ou 304 sous /uploads/) : nombres seulement.
att24_images() { # originaux (les deux formes de clé) ; les miniatures « thumb.webp » ne comptent pas
  local t m
  t=$(g '"GET /uploads/[0-9]{4}/[0-9]{2}/[a-f0-9]{32}(/[^" ]*)?\.(png|jpg|gif|webp) HTTP/[^"]*" (200|301|302|304) ')
  m=$(g '"GET /uploads/[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/thumb\.webp HTTP/[^"]*" (200|301|302|304) ')
  echo $((t - m))
}
att24_pdf() {
  local t a
  t=$(g '"GET /uploads/[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/[^" ]*\.pdf HTTP/[^"]*" (200|301|302|304) ')
  a=$(g '"GET /uploads/[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/apercu\.pdf HTTP/[^"]*" (200|301|302|304) ')
  echo $((t - a))
}
