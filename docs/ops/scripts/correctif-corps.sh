#!/bin/bash
# Correctif « corps lu avant l'authentification » (plan-correctif-corps.md), à lancer depuis un AUTRE dossier
# que le checkout de production : bash correctif-corps.sh <verifier|nginx|board|retour-nginx|retour-board>
#   nginx  (A) : limite de 2 Mo sur les 7 emplacements de board et de notification, dans le conteneur web
#   board  (B) : même image, FormContentFilter et multipart coupés (surcouche correctif-corps-board.yml)
# Un rouge, un Ctrl-C ou la fermeture du terminal défait l'étape en cours. Aucun secret ni valeur affiché.
# Les sondes ANNONCENT un gros corps et n'en envoient aucun octet.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd) || exit 1
MODE="${1:-}"
case "$MODE" in verifier | nginx | board | retour-nginx | retour-board) ;; *)
  echo "usage : bash correctif-corps.sh <verifier|nginx|board|retour-nginx|retour-board>"
  exit 2 ;;
esac
export D="${D_CC:-$HOME/taskora-backups/correctif-corps}"
# shellcheck source=session.sh
. "$OPS/session.sh" || { echo "ARRET : session.sh"; exit 1; }
case "$OPS/" in "$CHECKOUT"/*) echo "ARRET : lancer ce script hors du checkout de production"; exit 1 ;; esac
rouge() { echo "ROUGE : $*"; exit 1; }
for t in docker jq curl perl awk; do command -v "$t" > /dev/null || rouge "outil absent : $t"; done

WEB="$PROJET-web-1"
BOARD="$PROJET-board-1"
CONF_NGINX=/etc/nginx/conf.d/default.conf
ORIG=$CONF_NGINX.avant-correctif-corps
SURCOUCHE="$D/board.override.yml"
ANNONCE=3000000

panne() { # répétition seulement (jamais sur « taskora »)
  [ "$PROJET" != taskora ] || return 0
  case "${CC_PANNE:-}" in
    "$1") rouge "PANNE SIMULEE : $1" ;;
    "$1:attente") echo "PANNE SIMULEE : $1:attente"; sleep 30 ;;
  esac
}

# ---------------------------------------------------------------- sondes et contrôles communs
sonde_annonce() { # sonde_annonce CHEMIN [OCTETS] : code HTTP, 000 = le serveur attend le corps
  local c
  c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' \
    -H "Content-Length: ${2:-$ANNONCE}" --data-binary '' "$BASE$1")
  echo "${c:-000}"
}
sonde_413() { # 413 ET corps JSON
  local r
  r=$(curl -s -m 5 -w ' %{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' \
    -H "Content-Length: $ANNONCE" --data-binary '' "$BASE$1")
  [ "${r##* }" = 413 ] && case "$r" in '{"error":'*) true ;; *) false ;; esac
}
sonde_interne() { # depuis le réseau interne, droit sur board : 401 = corps non lu ; 000 = board attend le corps
  local c
  c=$(docker exec "$WEB" curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' \
    -H 'Content-Length: 5000000' --data-binary '' http://board:8080/api/boards/1 < /dev/null)
  echo "${c:-illisible}"
}
ROUTES="/api/boards/1 /api/cards/1 /api/labels/1 /api/comments/1 /api/trash/cards/1 /api/notifications/1 /api/push/subscriptions"
attendre_route() { # attendre_route CHEMIN CODE : cinq réponses CODE de suite en 60 s
  local fin=$((SECONDS + 60)) bon=0 c=000
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 : $c au lieu de $2"; return 1; }
    c=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$1")
    if [ "$c" = "$2" ]; then bon=$((bon + 1)); else bon=0; sleep 0.5; fi
    sleep 0.1
  done
}
sante() {
  attendre_route /api/health 200 && attendre_route /api/boards 401 &&
    attendre_route /api/notifications/unread-count 401 && attendre_route /api/me 401
}
amonts_cksum() {
  local v
  v=$(docker exec "$WEB" cat /etc/nginx/taskora-upstreams/upstreams.conf < /dev/null) && [ -n "$v" ] || return 1
  cksum <<< "$v"
}
cinq_cents() { # cinq_cents DEPUIS : nombre de 5xx journalisés par web sur les routes concernées
  local j
  j=$(docker logs --since "$1" "$WEB" 2> /dev/null) || return 1
  awk '$9 ~ /^5[0-9][0-9]$/ && $7 ~ /^\/api\/(boards|lists|cards|labels|custom-fields|checklist|comments|trash|notifications|push)/ {n++} END {print n+0}' <<< "$j"
}
autres() { # conteneurs qui ne doivent pas bouger pendant B
  local s
  for s in web api identity database converter notification; do
    docker inspect "$PROJET-$s-1" --format "$s {{.Id}} {{.State.StartedAt}}" || return 1
  done
}

# ---------------------------------------------------------------- A : nginx
# Les sept emplacements attendus, à l'identique (nginx.conf de l'image du 15/12).
cibles() {
  cat << 'EOF'
    location ~ ^/api/(?:boards|boards/[^/]+|boards/[^/]+/(?:favorite|members)|boards/[^/]+/members/[^/]+|boards/[^/]+/invitations/[^/]+|trash/boards|trash/boards/[^/]+/restore)$ {
    location ~ ^/api/(?:boards/[^/]+/(?:lists|lists/reorder|cards|archived|archived-lists|trash)|lists/[^/]+(?:/(?:cards|archive|restore))?|cards/[^/]+|cards/[^/]+/(?:move|archive|restore|assignees|activity)|trash/(?:cards|lists)/[^/]+/restore)$ {
    location ~ ^/api/(?:boards/[^/]+/(?:labels|custom-fields)|labels/[^/]+|custom-fields/[^/]+|cards/[^/]+/custom-fields/[^/]+|cards/[^/]+/checklist|checklist/[^/]+)$ {
    location ~ ^/api/(?:cards/[^/]+/comments|comments/[^/]+)$ {
    location ~ ^/api/trash/(?:cards|lists|boards)/[^/]+$ {
    location ~ ^/api/notifications(/.*)?$ {
    location ~ ^/api/push(/.*)?$ {
EOF
}
marques() { awk '/# correctif-corps$/ {n++} END {print n+0}' "$1"; }
# Pose les deux lignes après chacun des sept emplacements ; code 1 si le fichier n'est pas celui attendu.
modifier() { # modifier SOURCE SORTIE
  cibles > "$D/cibles.txt" || return 1
  awk '
    FNR == NR { cible[$0] = 1; next }
    $0 in cible { if (vu[$0]++) bad = 1; n++; dedans = 1; print
      print "        client_max_body_size 2m; # correctif-corps"
      print "        error_page 413 = @identity_body_too_large; # correctif-corps"; next }
    /^    }$/ { dedans = 0 }
    dedans && /client_max_body_size|error_page/ { bad = 1 }
    /^    location @identity_body_too_large \{$/ { nomme++ }
    /set \$board_upstream / { b++ }
    /set \$notification_upstream / { nt++ }
    { print }
    END { if (bad || n != 7 || nomme != 1 || b != 5 || nt != 2) exit 1 }
  ' "$D/cibles.txt" "$1" > "$2"
}
lire_conf() { docker exec "$WEB" cat "$CONF_NGINX" < /dev/null > "$1" && [ -s "$1" ]; }
defaire_nginx() {
  hors docker exec "$WEB" sh -c 'set -e; c=$0; o=$1
    sed "/# correctif-corps\$/d" "$c" > "$c.tmp"
    cmp -s "$c.tmp" "$o" || { echo "le fichier a changé par ailleurs : rien restauré"; rm -f "$c.tmp"; exit 1; }
    mv "$c.tmp" "$c"
    nginx -t -q
    nginx -s reload' "$CONF_NGINX" "$ORIG"
}
controle_retour_nginx() {
  local fin=$((SECONDS + 60))
  until [ "$(sonde_annonce /api/boards/1)" != 413 ]; do [ "$SECONDS" -lt "$fin" ] || return 1; sleep 1; done
  sante
}

etape_nginx() {
  lire_conf "$D/conf.actuelle" || rouge "configuration de web illisible"
  local m
  m=$(marques "$D/conf.actuelle") || rouge "configuration illisible"
  if [ "$m" = 14 ]; then echo "A déjà en place : rien à faire"; return 0; fi
  [ "$m" = 0 ] || rouge "état partiel ($m lignes marquées sur 14) : rien touché"
  modifier "$D/conf.actuelle" "$D/conf.nouvelle" || rouge "emplacements attendus absents ou différents : rien touché"
  local am t0
  am=$(amonts_cksum) || rouge "amonts illisibles"
  attendre_route /api/health 200 || rouge "santé rouge avant de commencer : rien touché"
  # Original gardé sur le Mac et dans le conteneur, avant toute écriture.
  local copie
  copie="$D/default.conf.orig-$(date -u +%Y%m%d-%H%M%S)-$$"
  cp "$D/conf.actuelle" "$copie" || rouge "copie sur le Mac"
  docker exec "$WEB" cp -p "$CONF_NGINX" "$ORIG" < /dev/null || rouge "copie dans le conteneur"
  echo "original : $copie et $WEB:$ORIG"

  VERT=0
  DEFAIRE=nginx
  trap sortie EXIT
  trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
  t0=$(date +%s)
  docker exec -i "$WEB" sh -c 'cat > "$0.tmp" && mv "$0.tmp" "$0"' "$CONF_NGINX" < "$D/conf.nouvelle" || rouge "écriture"
  lire_conf "$D/conf.relue" && cmp -s "$D/conf.relue" "$D/conf.nouvelle" || rouge "fichier écrit différent"
  panne ecriture
  docker exec "$WEB" nginx -t -q < /dev/null || rouge "nginx -t"
  hors docker exec "$WEB" nginx -s reload || rouge "rechargement"
  panne rechargement

  local r fin=$((SECONDS + 60))
  until sonde_413 /api/boards/1; do [ "$SECONDS" -lt "$fin" ] || rouge "pas de 413 après rechargement"; sleep 1; done
  for r in $ROUTES; do sonde_413 "$r" || rouge "$r : pas de 413 JSON"; echo "OK  $r : 413 JSON"; done
  [ "$(sonde_annonce /api/uploads)" != 413 ] || rouge "/api/uploads est limité"
  echo "OK  /api/uploads : non limité à 2 Mo"
  sante || rouge "santé ou connexion requise"
  [ "$(amonts_cksum)" = "$am" ] || rouge "amonts modifiés"
  local n
  n=$(cinq_cents "$t0") || rouge "journal de web illisible"
  [ "$n" = 0 ] || rouge "$n réponses 5xx depuis le rechargement"
  panne controle
  VERT=1
  trap - EXIT INT TERM HUP
  echo "A EN PLACE. Elle survit à un redémarrage de web, PAS à sa recréation."
  echo "Retour : bash $OPS/correctif-corps.sh retour-nginx"
}

retour_nginx() {
  lire_conf "$D/conf.actuelle" || rouge "configuration de web illisible"
  [ "$(marques "$D/conf.actuelle")" != 0 ] || { echo "A absente : rien à retirer"; return 0; }
  docker exec "$WEB" test -f "$ORIG" < /dev/null || rouge "pas d'original dans le conteneur : les lignes viennent de l'image, rien touché"
  trap '' INT TERM HUP PIPE
  defaire_nginx || rouge "retour de nginx en échec (original : $WEB:$ORIG et $D)"
  controle_retour_nginx || rouge "contrôles du retour"
  echo "A RETIREE : fichier identique à l'original, santé verte."
}

# ---------------------------------------------------------------- B : board
dc_avec() { # dc_avec LISTE(séparée par des virgules) commande... ; liste vide = celle du .env (COMPOSE_FILE)
  local l=$1 f
  shift
  local args=()
  if [ -n "$l" ]; then
    local IFS=,
    for f in $l; do args[${#args[@]}]=-f; args[${#args[@]}]=$f; done
    unset IFS
  fi
  env -u COMPOSE_FILE docker compose -p "$PROJET" --project-directory "$CHECKOUT" ${args[@]+"${args[@]}"} --profile board "$@"
}
config_de() { dc_avec "$1" config --format json 2> /dev/null; }
env_board() { docker inspect "$BOARD" --format '{{json .Config.Env}}' 2> /dev/null; }
sante_board() { docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$BOARD" 2> /dev/null; }
attendre_board() {
  local fin=$((SECONDS + 240))
  until [ "$(sante_board)" = healthy ]; do [ "$SECONDS" -lt "$fin" ] || return 1; sleep 2; done
}
corrige() { # oui, non ou rouge
  local e
  e=$(env_board) && [ -n "$e" ] || return 1
  jq -r 'if (index("SPRING_MVC_FORMCONTENT_FILTER_ENABLED=false") != null) and (index("SPRING_SERVLET_MULTIPART_ENABLED=false") != null) then "oui" else "non" end' <<< "$e"
}
# Pose FICHIERS (liste qui a créé le conteneur, sans notre surcouche), IMG, REF ; prouve que « up » repart de
# la même image et de la même configuration que le conteneur en service.
releve_board() {
  local labels f garde="" c_base c_env c_cont c_img mem ecarts
  labels=$(docker inspect "$BOARD" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) &&
    [ -n "$labels" ] || rouge "conteneur board illisible"
  local IFS=,
  for f in $labels; do
    case "$f" in */board.override.yml | */correctif-corps-board.yml) continue ;; esac
    [ -f "$f" ] || rouge "fichier compose absent : $f"
    garde="${garde:+$garde,}$f"
  done
  unset IFS
  FICHIERS=$garde
  IMG=$(docker inspect "$BOARD" --format '{{.Image}}') && [ -n "$IMG" ] || rouge "image de board illisible"
  c_base=$(config_de "$FICHIERS") && [ -n "$c_base" ] || rouge "configuration compose illisible"
  c_env=$(config_de "") && [ -n "$c_env" ] || rouge "configuration compose du .env illisible"
  [ "$(jq -S -c '.services.board' <<< "$c_base")" = "$(jq -S -c '.services.board' <<< "$c_env")" ] ||
    rouge "COMPOSE_FILE du .env ne résout pas board comme les fichiers qui ont créé le conteneur : rien touché"
  REF=$(jq -r --arg d "$PROJET-board" '.services.board.image // $d' <<< "$c_base") || rouge "nom d'image illisible"
  case "$REF" in *:*) ;; *) REF="$REF:latest" ;; esac
  [ "$(docker image inspect "$REF" --format '{{.Id}}' 2> /dev/null)" = "$IMG" ] ||
    rouge "l'étiquette $REF ne désigne PAS l'image du conteneur en service : rien touché"
  c_cont=$(env_board) && [ -n "$c_cont" ] || rouge "environnement de board illisible"
  c_img=$(docker image inspect "$IMG" --format '{{json .Config.Env}}') || rouge "environnement de l'image illisible"
  mem=$(docker inspect "$BOARD" --format '{{.HostConfig.Memory}}') || rouge "limite mémoire illisible"
  # Noms des variables en écart seulement ; aucune valeur ne sort.
  ecarts=$(printf '%s\n%s\n%s\n' "$c_base" "$c_cont" "$c_img" | jq -r -s --arg mem "$mem" '
    def m: (. // []) | map(capture("^(?<key>[^=]*)=(?<value>(.|\n)*)$")) | from_entries;
    (.[0].services.board.environment // {} | with_entries(select(.value != null) | .value |= gsub("\\$\\$"; "$"))) as $r
    | (.[1] | m) as $c | (.[2] | m) as $i
    | [ ($r | keys[] | select($c[.] != $r[.])),
        ($c | keys[] | select(. as $k | ($r | has($k) | not) and $i[$k] != $c[$k]
           and $k != "SPRING_MVC_FORMCONTENT_FILTER_ENABLED" and $k != "SPRING_SERVLET_MULTIPART_ENABLED")),
        (if ((.[0].services.board.mem_limit // "0") | tostring) != $mem then "mem_limit" else empty end) ]
    | join(" ")') || rouge "comparaison impossible"
  [ -z "$ecarts" ] || rouge "la configuration résolue diffère du conteneur en service ($ecarts) : rien touché"
  CONF_BASE=$c_base
}
verifier_surcouche() { # la surcouche n'ajoute que les deux variables
  local c
  c=$(config_de "$FICHIERS,$1") && [ -n "$c" ] || rouge "configuration avec surcouche illisible"
  printf '%s\n%s\n' "$CONF_BASE" "$c" | jq -e -s '
    .[0] as $a | .[1] as $b
    | ($b.services.board.environment.SPRING_MVC_FORMCONTENT_FILTER_ENABLED == "false")
      and ($b.services.board.environment.SPRING_SERVLET_MULTIPART_ENABLED == "false")
      and (($b | del(.services.board.environment.SPRING_MVC_FORMCONTENT_FILTER_ENABLED,
                     .services.board.environment.SPRING_SERVLET_MULTIPART_ENABLED)) == $a)' > /dev/null ||
    rouge "la surcouche change autre chose que les deux variables : rien touché"
}
recreer_board() { # recreer_board LISTE ; refuse si un autre conteneur serait touché
  local r n
  r=$(dc_avec "$1" --dry-run up -d --no-deps --no-build --pull never board 2>&1 < /dev/null) || { echo "simulation en échec"; return 1; }
  n=$(grep -vi orphan <<< "$r" | grep -oE "$PROJET-[a-z-]+-[0-9]+" | sort -u | tr '\n' ' ')
  case "$n" in "" | "$BOARD ") ;; *) echo "la simulation touche : $n"; return 1 ;; esac
  local l=$1 f
  local args=()
  local IFS=,
  for f in $l; do args[${#args[@]}]=-f; args[${#args[@]}]=$f; done
  unset IFS
  hors env -u COMPOSE_FILE docker compose -p "$PROJET" --project-directory "$CHECKOUT" "${args[@]}" --profile board \
    up -d --no-deps --no-build --pull never board
}
defaire_board() {
  recreer_board "$FICHIERS" && attendre_board && attendre_route /api/boards 401 &&
    [ "$(corrige)" = non ] && [ "$(docker inspect "$BOARD" --format '{{.Image}}')" = "$IMG" ]
}

# Sonde de coupure : une requête toutes les 200 ms sur /api/boards (401 attendu).
SONDE_PID=""
coupure_debut() {
  : > "$D/coupure.log" || return 1
  ( while :; do
    c=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/boards")
    echo "$(perl -MTime::HiRes=time -e 'printf "%.3f", time') $c"
    sleep 0.2
  done >> "$D/coupure.log" ) &
  SONDE_PID=$!
}
coupure_fin() { [ -z "$SONDE_PID" ] || kill "$SONDE_PID" 2> /dev/null; SONDE_PID=""; }
coupure_secondes() { awk '$2 != 401 {if (!d) d=$1; next} d {t+=$1-d; d=0} END {printf "%.1f", t+0}' "$D/coupure.log"; }

etape_board() {
  local c
  c=$(corrige) || rouge "board illisible"
  if [ "$c" = oui ]; then
    [ "$(sonde_interne)" = 401 ] || rouge "variables posées mais board attend encore le corps"
    echo "B déjà en place : rien à faire"
    return 0
  fi
  releve_board
  [ "$(sante_board)" = healthy ] || rouge "board n'est pas sain avant de commencer : rien touché"
  cp "$OPS/correctif-corps-board.yml" "$SURCOUCHE" || rouge "copie de la surcouche"
  verifier_surcouche "$SURCOUCHE"
  echo "OK  image en service = $REF ; la surcouche n'ajoute que les deux variables"
  local am au t0
  am=$(amonts_cksum) || rouge "amonts illisibles"
  au=$(autres) || rouge "conteneurs illisibles"
  attendre_route /api/health 200 || rouge "santé rouge avant de commencer : rien touché"
  docker tag "$IMG" "${REF%:*}:avant-correctif-corps" || rouge "étiquette de retour"
  echo "étiquette posée : ${REF%:*}:avant-correctif-corps"

  VERT=0
  DEFAIRE=board
  trap sortie EXIT
  trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
  coupure_debut || rouge "sonde de coupure"
  recreer_board "$FICHIERS,$SURCOUCHE" || rouge "recréation de board"
  panne recreation
  attendre_board || rouge "board non sain"
  attendre_route /api/boards 401 || rouge "board injoignable par web"
  coupure_fin
  echo "coupure de board : $(coupure_secondes) s"
  t0=$(($(date +%s) + 1))
  sleep 1
  [ "$(docker inspect "$BOARD" --format '{{.Image}}')" = "$IMG" ] || rouge "image différente"
  [ "$(corrige)" = oui ] || rouge "variables absentes du conteneur"
  [ "$(sonde_interne)" = 401 ] || rouge "board attend encore le corps"
  echo "OK  corps annoncé sans jeton : 401 immédiat depuis le réseau interne"
  sante || rouge "santé ou connexion requise"
  [ "$(amonts_cksum)" = "$am" ] || rouge "amonts modifiés"
  [ "$(autres)" = "$au" ] || rouge "un autre conteneur a changé"
  local n
  n=$(cinq_cents "$t0") || rouge "journal de web illisible"
  [ "$n" = 0 ] || rouge "$n réponses 5xx depuis le retour de board"
  panne controle
  VERT=1
  trap - EXIT INT TERM HUP
  echo "B EN PLACE. Ces variables DISPARAISSENT si board est recréé sans la surcouche $SURCOUCHE."
  echo "Retour : bash $OPS/correctif-corps.sh retour-board"
}

retour_board() {
  local c
  c=$(corrige) || rouge "board illisible"
  [ "$c" = oui ] || { echo "B absente : rien à retirer"; return 0; }
  releve_board
  trap '' INT TERM HUP PIPE
  defaire_board || rouge "retour de board en échec (image : ${REF%:*}:avant-correctif-corps) ; voir docker logs $BOARD"
  sante || rouge "contrôles du retour"
  echo "B RETIREE : même image, configuration d'avant. Le défaut est de nouveau ouvert sur board."
}

sortie() {
  trap '' INT TERM HUP PIPE
  coupure_fin
  [ "$VERT" = 1 ] && return
  echo "== ROUGE ou interruption : retour de l'étape $DEFAIRE"
  if [ "$DEFAIRE" = nginx ]; then
    if defaire_nginx && controle_retour_nginx; then echo "RETOUR FAIT : nginx d'origine, santé verte"
    else echo "RETOUR INCOMPLET : bash $OPS/correctif-corps.sh retour-nginx"; fi
  else
    if defaire_board; then echo "RETOUR FAIT : board d'avant, sain"
    else echo "RETOUR INCOMPLET : bash $OPS/correctif-corps.sh retour-board ; docker logs $BOARD"; fi
  fi
}

verifier() {
  lire_conf "$D/conf.actuelle" || rouge "configuration de web illisible"
  local m c
  m=$(marques "$D/conf.actuelle") || rouge "configuration illisible"
  if [ "$m" = 14 ]; then echo "A : en place"
  elif [ "$m" = 0 ] && modifier "$D/conf.actuelle" "$D/conf.nouvelle"; then echo "A : absente, applicable"
  else rouge "A : fichier inattendu ($m lignes marquées)"; fi
  echo "A, sonde extérieure (/api/boards/1, 3 Mo annoncés) : $(sonde_annonce /api/boards/1) (413 = en place, 000 = attend le corps)"
  c=$(corrige) || rouge "board illisible"
  releve_board
  if [ "$c" = oui ]; then echo "B : en place"
  else
    verifier_surcouche "$OPS/correctif-corps-board.yml"
    echo "B : absente, applicable (étiquette et configuration conformes)"
  fi
  echo "B, sonde interne (board:8080) : $(sonde_interne) (401 = en place, 000 = attend le corps)"
  echo "board : $(sante_board), redémarrages : $(docker inspect "$BOARD" --format '{{.RestartCount}}')"
  sante || rouge "santé ou connexion requise"
  amonts_cksum > /dev/null || rouge "amonts illisibles"
  echo "santé et connexion requise : vertes ; rien n'a été modifié"
}

case "$MODE" in
  verifier) verifier ;;
  nginx) etape_nginx ;;
  board) etape_board ;;
  retour-nginx) retour_nginx ;;
  retour-board) retour_board ;;
esac
