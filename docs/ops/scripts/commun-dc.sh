#!/bin/bash
# Fonctions communes aux scripts du déploiement commun (dc-*.sh, plan-deploiement-commun.md). A SOURCER après
# session.sh, avec D exporté avant session.sh et une fonction « stop » définie. bash 3.2, aucun tube vers
# « grep -q ». Aucun secret n'est lu ni affiché ; les valeurs comparées restent dans des variables.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2034 # variables lues par les appelants
ETAT="$D/dc-etat.txt"
# Services remplacés, dans l'ordre du déploiement ; le retour commence toujours par board.
DC_REMPLACES="notification api web identity board"
# Toutes les images construites ; uploads-acl et jwt-public partagent le même contexte.
DC_IMAGES="api web identity board notification attachment import jwt-public uploads-acl"
ADRESSE_INTERNE=http://web:8088

dc_arguments() { # dc_arguments COMMIT STOCKAGE IMPORT : pose COMMIT, COURT, STOCKAGE, IMPORT
  [ "$#" = 3 ] || stop "usage : <commit> <s3|local> <avec-import|sans-import>"
  case "$2" in s3 | local) ;; *) stop "stockage : s3 ou local" ;; esac
  case "$3" in avec-import | sans-import) ;; *) stop "import : avec-import ou sans-import" ;; esac
  COMMIT=$(git -C "$CHECKOUT" rev-parse --verify -q "$1^{commit}") ||
    stop "commit « $1 » inconnu de $CHECKOUT : git -C $CHECKOUT fetch origin"
  COURT=${COMMIT:0:12}
  STOCKAGE=$2
  IMPORT=$3
}

etat_lit() { sed -n "s/^$1=//p" "$ETAT" 2> /dev/null | tail -n 1; }
etat_pose() { (umask 077; printf '%s=%s\n' "$1" "$2" >> "$ETAT"); }

cont() { echo "$PROJET-$1-1"; }
image_de() { hors docker inspect "$(cont "$1")" --format '{{.Image}}' 2> /dev/null; }
cree_de() { hors docker inspect "$(cont "$1")" --format '{{.Created}}' 2> /dev/null; }
sante_de() { hors docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$(cont "$1")" 2> /dev/null; }
attendre_sain() { # attendre_sain SERVICE [SECONDES] : healthy, ou running s'il n'a pas de contrôle de santé
  local fin=$((SECONDS + ${2:-300})) e
  while :; do
    e=$(sante_de "$1")
    case "$e" in healthy | running) return 0 ;; esac
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 : « ${e:-absent} » après ${2:-300} s"; return 1; }
    sleep 2
  done
}
# attendre_route CHEMIN CODE : cinq réponses CODE de suite par web (nginx relit les adresses en 10 s).
attendre_route() {
  local fin=$((SECONDS + 180)) bon=0 c=000
  while [ "$bon" -lt 5 ]; do
    [ "$SECONDS" -lt "$fin" ] || { echo "$1 : $c au lieu de $2"; return 1; }
    c=$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$1")
    if [ "$c" = "$2" ]; then bon=$((bon + 1)); else bon=0; fi
    sleep 0.5
  done
  echo "$1 : $2 par web"
}

# docker compose hors du groupe du terminal (session.sh, hors), tous profils.
dcc() { hors docker compose --profile identity --profile board --profile notification --profile attachment --profile import "$@"; }

# Fichiers compose qui ont créé le conteneur en service (jamais supposés d'après le shell ou le .env).
fichiers_de() {
  local f
  f=$(docker inspect "$(cont "$1")" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) && [ -n "$f" ] || return 1
  echo "${f//,/:}"
}
# Liste d'après le déploiement : celle d'avant, plus les surcouches de stockage et de sortie d'import.
fichiers_apres() { # fichiers_apres LISTE_AVANT
  local l=$1 f
  local ajouts="docker-compose.attachment-$STOCKAGE.yml"
  [ "$IMPORT" != avec-import ] || ajouts="$ajouts docker-compose.import-egress.yml"
  for f in $ajouts; do
    case ":$l:" in *"/$f:"*) ;; *) l="$l:$CHECKOUT/$f" ;; esac
  done
  echo "$l"
}

# Les quatre clés qu'ajoute la nouvelle image de web au fichier d'amonts : absentes avant DC, à leur valeur par
# défaut après (rien n'est routé vers import ni vers la gateway).
CLES_AJOUTEES='^(IMPORT_T[12]_UPSTREAM|API_GATEWAY_UPSTREAM|GATEWAY_LOGIN_LIMIT)='
sans_ajouts() { grep -vE "$CLES_AJOUTEES" <<< "$1"; }
ajouts_au_defaut() { # ajouts_au_defaut AMONTS
  [ "$(grep -E "$CLES_AJOUTEES" <<< "$1" | grep -vcE '^IMPORT_T[12]_UPSTREAM=api:80$|^API_GATEWAY_UPSTREAM=legacy$|^GATEWAY_LOGIN_LIMIT=off$')" = 0 ]
}

# Volume des amonts, même web arrêté ou absent. Jamais créé ici (« docker run -v » créerait un volume vide).
volume_amonts() {
  local v
  v=$(docker inspect "$(cont web)" --format '{{range .Mounts}}{{if eq .Destination "/etc/nginx/taskora-upstreams"}}{{.Name}}{{end}}{{end}}' 2> /dev/null) || v=""
  [ -n "$v" ] || v="${PROJET}_web_upstreams"
  docker volume inspect "$v" > /dev/null 2>&1 || return 1
  echo "$v"
}
# Amonts lus dans le volume par un conteneur jetable, sans réseau, volume en lecture seule. Chaque image
# n'accepte que son format : essayer l'ancienne et la nouvelle.
amonts_du_volume() { # amonts_du_volume IMAGE...
  local v i r
  v=$(volume_amonts) || return 1
  for i in "$@"; do
    docker image inspect "$i" > /dev/null 2>&1 || continue
    r=$(hors docker run --rm --network none -v "$v:/etc/nginx/taskora-upstreams:ro" --entrypoint taskora-upstream "$i" show 2> /dev/null) || continue
    [ -z "$r" ] || { echo "$r"; return 0; }
  done
  return 1
}

# ---------------------------------------------------------------- correctif « corps lu avant l'authentification »
# Posé en production avant DC (PR #109) : limite de 2 Mo dans default.conf du conteneur web, board recréé avec
# une surcouche. Le retour doit remettre les deux. Les sondes ANNONCENT un corps sans en envoyer un octet.
CONF_NGINX=/etc/nginx/conf.d/default.conf
ORIG_NGINX=$CONF_NGINX.avant-correctif-corps
conf_web() { docker exec "$(cont web)" cat "$CONF_NGINX" < /dev/null; }
marques_web() { # nombre de lignes du correctif dans default.conf de web (14 quand il est posé)
  local c
  c=$(conf_web) && [ -n "$c" ] || return 1
  grep -c '# correctif-corps$' <<< "$c" || :
}
surcouche_board() { # surcouche du correctif qui a créé le conteneur board ; vide s'il n'y en a pas
  local l f
  l=$(docker inspect "$(cont board)" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' 2> /dev/null) && [ -n "$l" ] || return 1
  local IFS=,
  for f in $l; do
    case "$f" in */board.override.yml | */correctif-corps-board.yml) echo "$f" ;; esac
  done
}
board_coupe() { # les deux variables du correctif dans le conteneur board
  local e
  e=$(docker inspect "$(cont board)" --format '{{range .Config.Env}}{{println .}}{{end}}' 2> /dev/null) || return 1
  [ "$(grep -cE '^SPRING_(MVC_FORMCONTENT_FILTER|SERVLET_MULTIPART)_ENABLED=false$' <<< "$e")" = 2 ]
}
sonde_board() { # depuis le réseau interne, droit sur board:8080 : 401 = corps non lu ; 000 = board l'attend
  local c
  c=$(docker exec "$(cont web)" curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' \
    -H 'Content-Length: 5000000' --data-binary '' http://board:8080/api/boards/1 < /dev/null)
  echo "${c:-000}"
}
sonde_exterieure() { # par web : 413 = limite en place
  local c
  c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' -X PATCH -H 'Content-Type: application/x-www-form-urlencoded' \
    -H 'Content-Length: 3000000' --data-binary '' "$BASE/api/boards/1")
  echo "${c:-000}"
}
corps_refuses() { # corps_refuses [SECONDES] : 401 sur board:8080 ET 413 de l'extérieur, sinon code 1
  local fin=$((SECONDS + ${1:-60})) i e
  while :; do
    i=$(sonde_board)
    e=$(sonde_exterieure)
    if [ "$i" = 401 ] && [ "$e" = 413 ]; then
      echo "corps annoncé sans jeton : 401 sur board:8080, 413 de l'extérieur"
      return 0
    fi
    [ "$SECONDS" -lt "$fin" ] || { echo "corps annoncé sans jeton : board:8080 $i (401 attendu), extérieur $e (413 attendu)"; return 1; }
    sleep 2
  done
}

# Rejoue la limite du correctif dans le conteneur recréé : default.conf tel que relevé avant DC.
rejouer_limite() {
  local voulu="$D/dc-nginx-avant.conf"
  (umask 077; conf_web > "$D/dc-nginx-actuel.conf") || return 1
  if cmp -s "$D/dc-nginx-actuel.conf" "$voulu"; then
    # Fichier déjà bon, mais nginx ne l'a peut-être pas relu (arrêt entre l'écriture et le rechargement).
    hors docker exec "$(cont web)" sh -c 'nginx -t -q && nginx -s reload' || return 1
    return 0
  fi
  (umask 077; sed '/# correctif-corps$/d' "$voulu" > "$D/dc-nginx-origine.conf") || return 1
  cmp -s "$D/dc-nginx-actuel.conf" "$D/dc-nginx-origine.conf" ||
    { echo "default.conf de web n'est pas celui d'origine : limite non rejouée"; return 1; }
  hors docker exec "$(cont web)" cp -p "$CONF_NGINX" "$ORIG_NGINX" || return 1
  hors docker cp "$voulu" "$(cont web):$CONF_NGINX.tmp" > /dev/null || return 1
  # « cat > » garde les droits du fichier en place.
  hors docker exec "$(cont web)" sh -c 'cat "$0.tmp" > "$0" && rm -f "$0.tmp" && nginx -t -q && nginx -s reload' "$CONF_NGINX" || return 1
  echo "limite du correctif rejouée dans web"
}

# ---------------------------------------------------------------- le commit à déployer garde le correctif
COMMIT_107=7a00ffdb34be8dac342a2fce369a60407e301d60
contient_110() { # notification : multipart coupé (PR #110)
  local y
  y=$(git -C "$CHECKOUT" show "$1:services/notification-service/src/main/resources/application.yml") || return 1
  awk '/^  [a-z]/ {s = ($0 == "  servlet:")} /^    [a-z]/ {m = (s && $0 == "    multipart:")} m && $0 == "      enabled: false" {ok = 1}
    END {exit !ok}' <<< "$y"
}
limite_dans_nginx() { # les 7 emplacements de board et de notification portent la limite de 2 Mo (PR #109)
  local n
  n=$(git -C "$CHECKOUT" show "$1:frontend/nginx.conf") || return 1
  awk '/^    location / {s = 0; m = 0} /set \$(board|notification)_upstream / {s = 1} /^        client_max_body_size 2m;/ {m = 1}
    /^    }$/ { if (s) { t++; if (!m) sans++ } s = 0 } END { exit !(t == 7 && !sans) }' <<< "$n"
}

# ---------------------------------------------------------------- sauvegarde prouvée restaurable
# Restauration dans un MariaDB jetable (image du conteneur en service, aucun réseau, aucun port, données en
# mémoire), puis tables et nombres de lignes comparés. La base reste en service pendant la sauvegarde : les
# lignes sont comptées avant et après ; une table immobile doit être identique, une table qui a bougé doit
# rester entre les deux comptes. Sinon on recommence (3 essais). Aucun contenu n'est affiché.
REQ_TABLES="from information_schema.tables where table_type='BASE TABLE' and table_schema not in ('mysql','information_schema','performance_schema','sys')"
# Le jetable : nom exact et étiquette, pour que le retour le retire sans rien prendre d'autre. Il garde une
# copie de la base tant qu'il tourne (« kill -9 » : aucun piège ne passe).
JETABLE="$PROJET-dc-restauration"
ETIQUETTE_JETABLE="taskora.dc-restauration=$PROJET"
jetables() { docker ps -aq --filter "name=^$JETABLE\$" --filter "label=$ETIQUETTE_JETABLE"; }
# Ses données sont en mémoire : tmpfs de 512 Mio (fichiers d'un serveur neuf, journaux) plus 3 fois les tables,
# mémoire du conteneur = tmpfs plus 768 Mio pour le serveur, sans échange disque.
JETABLE_MAX_MIO=3072
jetable_tmpfs() { echo $((512 + 3 * $1)); }
jetable_memoire() { echo $((512 + 3 * $1 + 768)); }
taille_base() { # Mio des tables (données et index), arrondis au-dessus ; code 1 si illisible
  local o
  o=$(dbq "select coalesce(sum(data_length+index_length),0) $REQ_TABLES" < /dev/null) || return 1
  [[ "$o" =~ ^[0-9]+$ ]] || return 1
  echo $(((o + 1048575) / 1048576))
}
requete_comptes() { # liste « base.table » sur l'entrée
  awk -F. '{printf "%sselect \047CNT\047, \047%s\047, count(*) from `%s`.`%s`", (NR > 1 ? " union all " : ""), $0, $1, $2} END {print ";"}'
}
sauvegarde_prouvee() ( # sauvegarde_prouvee ETIQUETTE ; sous-shell : le conteneur jetable est toujours retiré
  R=$JETABLE
  trap 'hors docker rm -f "$R" > /dev/null 2>&1' EXIT
  trap 'exit 130' INT TERM HUP
  img=$(docker inspect "$(cont database)" --format '{{.Image}}') && [ -n "$img" ] || { echo "image de la base illisible"; exit 1; }
  B=$(taille_base) || { echo "taille de la base illisible"; exit 1; }
  mem=$(jetable_memoire "$B")
  [ "$mem" -le "$JETABLE_MAX_MIO" ] || { echo "base trop grosse ($B Mio) pour la preuve de restauration en mémoire"; exit 1; }
  for essai in 1 2 3; do
    tables=$(dbq "select concat(table_schema,'.',table_name) $REQ_TABLES order by 1" < /dev/null) && [ -n "$tables" ] || { echo "tables illisibles"; exit 1; }
    q=$(requete_comptes <<< "$tables")
    dbq "$q" < /dev/null > "$D/comptes-avant.txt" || { echo "comptage impossible"; exit 1; }
    S=$(dump "$1-$essai")
    echo "$S"
    case "$S" in *'Dump completed=1') ;; *) echo "sauvegarde incomplète"; exit 1 ;; esac
    dbq "$q" < /dev/null > "$D/comptes-apres.txt" || { echo "comptage impossible"; exit 1; }
    f="$D/dump-$1-$essai.sql"
    # Répétition seulement : une sauvegarde qui perd des lignes doit être refusée.
    if [ "$PROJET" != taskora ] && [ "${DC_PANNE:-}" = restauration ]; then
      t=$(awk '$3 > 0 {print $2; exit}' "$D/comptes-apres.txt")
      printf 'SET foreign_key_checks=0;\nDELETE FROM `%s`.`%s`;\n' "${t%%.*}" "${t#*.}" >> "$f"
      echo "PANNE SIMULEE : restauration"
    fi
    hors docker rm -f "$R" > /dev/null 2>&1
    hors docker run -d --name "$R" --label "$ETIQUETTE_JETABLE" --network none --memory "${mem}m" --memory-swap "${mem}m" \
      --tmpfs "/var/lib/mysql:size=$(jetable_tmpfs "$B")m" -e MARIADB_ALLOW_EMPTY_ROOT_PASSWORD=1 "$img" > /dev/null ||
      { echo "MariaDB jetable non démarré"; exit 1; }
    fin=$((SECONDS + 180))
    # Le serveur d'initialisation n'écoute pas en TCP : une réponse TCP vient du serveur définitif.
    until docker exec "$R" mariadb -uroot --protocol=tcp -h127.0.0.1 -e 'select 1' < /dev/null > /dev/null 2>&1; do
      [ "$SECONDS" -lt "$fin" ] || { echo "MariaDB jetable muet après 180 s"; exit 1; }
      sleep 2
    done
    # Une seule session : elle reste authentifiée même si la sauvegarde remplace les comptes.
    { cat "$f"; printf '%s\n' "$q" "select 'TAB', concat(table_schema,'.',table_name) $REQ_TABLES;"; } |
      docker exec -i "$R" mariadb -uroot -N -B > "$D/comptes-restaures.txt" 2> "$D/restauration.log" ||
      { echo "restauration en échec (journal : $D/restauration.log)"; exit 1; }
    # Répétition seulement : arrêt brutal du script et de ce sous-shell, le jetable reste avec la copie.
    if [ "$PROJET" != taskora ] && [ "${DC_PANNE:-}" = restauration:coupure ]; then
      echo "PANNE SIMULEE : restauration:coupure"
      kill -9 $$ "$(exec sh -c 'echo "$PPID"')"
    fi
    if awk -F'\t' '
      FILENAME == ARGV[1] {a[$2] = $3; next}
      FILENAME == ARGV[2] {b[$2] = $3; next}
      $1 == "CNT" {r[$2] = $3; next}
      $1 == "TAB" {t[$2] = 1}
      END {
        for (k in b) {
          n++
          if (!(k in t) || !(k in r)) { print "table absente de la restauration : " k; ko = 1; continue }
          bas = a[k] + 0; haut = b[k] + 0
          if (bas > haut) { x = bas; bas = haut; haut = x }
          if (r[k] + 0 < bas || r[k] + 0 > haut) { print "lignes différentes : " k " restaurées=" r[k] " en service=" a[k] " puis " b[k]; ko = 1 }
          else if (bas != haut) bouge++
          total += r[k]
        }
        for (k in t) if (!(k in b)) { print "table en trop dans la restauration : " k; ko = 1 }
        if (!ko) printf "restauration prouvée : %d tables, %d lignes, %d table(s) écrite(s) pendant la sauvegarde\n", n, total, bouge
        exit ko
      }' "$D/comptes-avant.txt" "$D/comptes-apres.txt" "$D/comptes-restaures.txt"; then exit 0; fi
    echo "essai $essai : la restauration ne correspond pas"
  done
  exit 1
)

# Configuration compose du commit à déployer, résolue avec le .env racine ; jamais affichée. Pose CONF.
dc_configuration() {
  local rep="$D/conf-$COURT" f
  local fichiers="docker-compose.yml docker-compose.notification-egress.yml docker-compose.attachment-$STOCKAGE.yml"
  [ "$IMPORT" != avec-import ] || fichiers="$fichiers docker-compose.import-egress.yml"
  mkdir -p "$rep" && chmod 700 "$D" "$rep" || return 1
  local args=()
  for f in $fichiers; do
    git -C "$CHECKOUT" show "$COMMIT:$f" > "$rep/$f" || return 1
    args[${#args[@]}]=-f
    args[${#args[@]}]="$rep/$f"
  done
  CONF=$(env -u COMPOSE_FILE docker compose --env-file "$CHECKOUT/.env" --project-directory "$rep" "${args[@]}" \
    --profile identity --profile board --profile notification --profile attachment --profile import config --format json 2> /dev/null) &&
    [ -n "$CONF" ]
}
conf_env() { jq -r --arg s "$1" --arg k "$2" '.services[$s].environment[$k] // ""' <<< "$CONF"; }

valeur_conteneur() { docker exec "$(cont "$1")" sh -c 'printenv "$0" || :' "$2" < /dev/null; }
normalise() { # normalise NOM VALEUR : comme StorageFactory et ConfigurationGuard
  local v=$2
  v="${v#"${v%%[![:space:]]*}"}"
  v="${v%"${v##*[![:space:]]}"}"
  case "$1" in
    STORAGE_DRIVER) v=$(printf '%s' "$v" | tr 'A-Z' 'a-z'); [ "$v" = s3 ] || v=local ;;
    AWS_S3_PREFIX)
      while [[ "$v" == /* ]]; do v=${v#/}; done
      while [[ "$v" == */ ]]; do v=${v%/}; done
      ;;
    AWS_S3_PUBLIC_URL) while [[ "$v" == */ ]]; do v=${v%/}; done ;;
  esac
  printf '%s' "$v"
}
