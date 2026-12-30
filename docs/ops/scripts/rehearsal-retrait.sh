#!/bin/bash
# Répétition du retrait de Symfony (phase 8 §5) sur des PILES JETABLES, jamais « taskora ». En CI seulement
# (.github/workflows/rehearsal-retrait.yml) : construit des images et des conteneurs.
#   rehearsal-retrait.sh gestes  pile de production (web au commit DEPART, les autres images au commit IMAGES,
#                                surcouche compose hors du dépôt, .env avec des *_UPSTREAM=api:80 restés),
#                                gestes 1 à 5 avec le VRAI go-retrait.sh, retour de chacun, reprise après
#                                kill -9, « up -d » entre deux gestes, .env sans les adresses internes,
#                                sondes 10/s ; SC-RETRAIT-002, 006, 013, 014
#   rehearsal-retrait.sh derive  database et converter à la configuration dérivée avant le geste 1 ; gestes 1 à 4
#                                et geste 5 avec les scripts du commit ANCIEN (rouge attendu), reprise avec ceux
#                                de ce commit ; une dérive ajoutée pendant le geste 5 reste rouge
#   rehearsal-retrait.sh neuf    installation neuve depuis .env.example, sans PHP ; SC-RETRAIT-004
# Variables facultatives : OUT, REH_DEPART, REH_IMAGES, REH_ANCIEN. Secrets générés ici, jamais affichés.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail
MODE="${1:-}"
case "$MODE" in gestes | derive | neuf) ;; *) echo "usage : rehearsal-retrait.sh gestes|derive|neuf"; exit 2 ;; esac
DEPART="${REH_DEPART:-f0876a20f2c95a9ba233b6c86b69a7e912492f83}"
IMAGES="${REH_IMAGES:-16946a84b529a5e5fc88320e845e84dbbf310c60}"
ANCIEN="${REH_ANCIEN:-a5b3a23800154787fa13d0efa193620f03b59b92}"
# Cible du mode « gestes » : dernier commit d'avant le lot R6 (le compose de R6 ne va pas avec les images d'avant),
# avec les scripts actuels, comme l'exige la porte du compte rendu.
CIBLE="${REH_CIBLE:-ec97f1808205c008cae96d112ec1eb580064ec59}"
P="taskora-rt-rehearsal-$MODE"
W_PORT=19870
D_PORT=19871
BASE="http://127.0.0.1:$W_PORT"
for tool in docker git jq curl openssl perl awk; do command -v "$tool" > /dev/null || { echo "outil absent : $tool"; exit 2; }; done
REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-retrait.XXXXXX")}"
mkdir -p "$OUT/logs" "$OUT/home" "$OUT/shims"
PRIVE="$(mktemp -d "${TMPDIR:-/tmp}/reh-rt-prive.XXXXXX")" # jetons, secrets, fichiers d'essai : jamais publié
: > "$OUT/journal.txt"
FAILS=0
STARTED=0
CAS=M0
SONDES=""

log() { echo "$(date -u +%H:%M:%S) [$CAS] $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi; }
etape() { CAS=$1; shift; log "=== $*"; }

[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$P")" ] || die "des conteneurs du projet $P existent déjà"
PILE_DIR="$OUT/prod"
dc() { (cd "$PILE_DIR" && docker compose -p "$P" --profile identity --profile board --profile attachment --profile notification --profile import --profile gateway "$@"); }
cid() { echo "$P-$1-1"; }
cleanup() {
  status=$?
  trap - EXIT INT TERM
  # shellcheck disable=SC2086 # liste de processus
  [ -z "$SONDES" ] || kill $SONDES 2> /dev/null
  if [ "$STARTED" = 1 ]; then
    dc logs --no-color --timestamps > "$PRIVE/compose.log" 2>&1
    # Journaux publiés seulement s'ils ne portent aucun des secrets générés ici.
    fuite=0
    for n in "${SECRETS[@]}"; do [ -z "${!n:-}" ] || ! grep -qF -- "${!n}" "$PRIVE/compose.log" || fuite=1; done
    if [ "$fuite" = 0 ]; then cp "$PRIVE/compose.log" "$OUT/logs/compose.log"; else ko "secret présent dans les journaux"; fi
    cp "$OUT"/home/taskora-backups/retrait-symfony/*.log "$OUT/logs/" 2> /dev/null
    dc down -v --remove-orphans > "$OUT/logs/down.log" 2>&1 || log "down -v en échec"
  fi
  rm -rf "$PRIVE"
  echo "échecs : $FAILS" | tee -a "$OUT/journal.txt"
  [ "$status" -ne 0 ] || [ "$FAILS" = 0 ] || status=1
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ------------------------------------------------------------------ valeurs jetables (.env de la pile jetable)
SECRETS=(APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY
  INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD
  INTERNAL_SECRET_IMPORT_TO_ATTACHMENT DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD
  ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD)
for n in "${SECRETS[@]}"; do
  printf -v "$n" '%s' "$(openssl rand -hex 32)"
  [ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::${!n}"
done
ecrire_env() { # ecrire_env FICHIER_MODELE DESTINATION : le modèle, avec les secrets générés et les ports jetables
  local n
  cp "$1" "$2" && chmod 600 "$2" || return 1
  for n in "${SECRETS[@]}" WEB_PORT WEB_BIND DB_PORT DB_BIND; do
    case "$n" in WEB_PORT) v=$W_PORT ;; WEB_BIND | DB_BIND) v=127.0.0.1 ;; DB_PORT) v=$D_PORT ;; *) v=${!n} ;; esac
    grep -v "^$n=" "$2" > "$2.n"
    printf '%s=%s\n' "$n" "$v" >> "$2.n"
    mv "$2.n" "$2"
  done
}

# ------------------------------------------------------------------ recette par l'API
TOKEN=""
appel() { curl -s -m 60 --config <(printf 'header = "Authorization: Bearer %s"\n' "$TOKEN") "$@"; }
json() { appel -H 'Content-Type: application/json' "$@"; }
inscrire() { # inscrire EMAIL NOM : rend le jeton
  curl -fsS -m 30 -H 'Content-Type: application/json' --data "$(jq -nc --arg e "$1" --arg n "$2" --arg p "$MDP" '{email:$e,name:$n,password:$p}')" \
    "$BASE/api/auth/register" | jq -er .token
}
connexion() {
  curl -fsS -m 30 -H 'Content-Type: application/json' --data "$(jq -nc --arg e "$1" --arg p "$MDP" '{email:$e,password:$p}')" \
    "$BASE/api/auth/login" | jq -er .token
}
MDP="reh-$(openssl rand -hex 16)"
semer() { # compte, tableau, carte, commentaire avec fichier, document, invité ; pose BOARD CARD DOC
  printf '{\\rtf1 essai de repetition}' > "$PRIVE/lettre.rtf"
  TOKEN=$(inscrire recette@exemple.test Recette) || die "inscription"
  INVITE=$(inscrire invite@exemple.test Invite) || die "inscription de l'invité"
  BOARD=$(json --data '{"title":"RECETTE-retrait"}' "$BASE/api/boards" | jq -er .id) || die "tableau"
  LIST=$(json --data '{"title":"Liste"}' "$BASE/api/boards/$BOARD/lists" | jq -er .id) || die "liste"
  CARD=$(json --data '{"title":"Carte"}' "$BASE/api/lists/$LIST/cards" | jq -er .id) || die "carte"
  DOC=$(appel -F "file=@$PRIVE/lettre.rtf;type=application/rtf" "$BASE/api/cards/$CARD/attachments" | jq -er '.id // .attachment.id') || die "pièce jointe"
  URL=$(appel -F "file=@$PRIVE/lettre.rtf;type=application/rtf" "$BASE/api/uploads" | jq -er .url) || die "envoi de fichier"
  json -o /dev/null --data "$(jq -nc --arg u "$URL" '{content:("<p><a href=\"" + $u + "\">fichier</a></p>")}')" "$BASE/api/cards/$CARD/comments" || die "commentaire"
}
recette() { # recette LIBELLE : connexion, carte, commentaire avec fichier, aperçu, notification, import, corbeille
  local c n carte
  TOKEN=$(connexion recette@exemple.test) && ok "$1 : connexion" || { ko "$1 : connexion"; return; }
  carte=$(json --data '{"title":"Recette"}' "$BASE/api/lists/$LIST/cards" | jq -er .id) && ok "$1 : carte" || { ko "$1 : carte"; return; }
  c=$(json -o /dev/null -w '%{http_code}' --data "$(jq -nc --arg u "$URL" '{content:("<p>@Invite <a href=\"" + $u + "\">f</a></p>")}')" "$BASE/api/cards/$carte/comments")
  expect "$1 : commentaire avec fichier" "$c" 201
  c=$(appel -o "$PRIVE/apercu.pdf" -w '%{http_code}' "$BASE/api/attachments/$DOC/preview")
  case "$c" in 200 | 302) ok "$1 : aperçu ($c)" ;; *) ko "$1 : aperçu ($c)" ;; esac
  printf '{"name":"RECETTE-import","lists":[{"id":"aaaaaaaaaaaaaaaaaaaaaaaa","name":"L","closed":false,"pos":1}],"cards":[{"id":"bbbbbbbbbbbbbbbbbbbbbbbb","idList":"aaaaaaaaaaaaaaaaaaaaaaaa","name":"C","closed":false,"pos":1,"idShort":1,"desc":""}]}' > "$PRIVE/trello.json"
  c=$(appel -o "$PRIVE/import.json" -w '%{http_code}' -F "file=@$PRIVE/trello.json;type=application/json" "$BASE/api/import/trello")
  expect "$1 : import" "$c" 201
  expect "$1 : mise à la corbeille" "$(appel -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/cards/$carte")" 204
  expect "$1 : restauration" "$(appel -o /dev/null -w '%{http_code}' -X POST "$BASE/api/trash/cards/$carte/restore")" 200
}
invitation() { # l'invité reçoit une notification
  local n
  json -o /dev/null --data '{"email":"invite@exemple.test"}' "$BASE/api/boards/$BOARD/members"
  n=$(TOKEN=$INVITE; appel "$BASE/api/notifications/unread-count" | jq -r '.count // .unread // .unreadCount // 0')
  [ "${n:-0}" -ge 1 ] 2> /dev/null && ok "notification reçue par l'invité ($n)" || ko "aucune notification pour l'invité (${n:-illisible})"
}

# ================================================================== installation neuve
if [ "$MODE" = neuf ]; then
  etape N1 "installation neuve depuis .env.example, volumes vides"
  git clone -q "$REPO" "$PILE_DIR" && git -C "$PILE_DIR" checkout -q --detach "$(git -C "$REPO" rev-parse HEAD)" || die "clone"
  ecrire_env "$PILE_DIR/.env.example" "$PILE_DIR/.env" || die ".env"
  [ ! -e "$PILE_DIR/backend/.env" ] || die "backend/.env présent"
  STARTED=1
  (cd "$PILE_DIR" && docker compose -p "$P" up -d --build --wait --wait-timeout 1200) > "$OUT/logs/up.log" 2>&1 || { tail -40 "$OUT/logs/up.log"; die "docker compose up -d"; }
  ok "docker compose up -d : tous les services sains"
  for s in identity board attachment notification import gateway web database converter; do
    expect "$s en marche" "$(docker inspect "$(cid "$s")" --format '{{.State.Running}}')" true
  done
  expect "aucun conteneur api" "$(docker ps -aq --filter "name=^$P-api-1\$" | grep -c .)" 0
  images=$(docker ps -a --filter "label=com.docker.compose.project=$P" --format '{{.Image}}') || die "images"
  expect "aucune image PHP" "$(grep -ciE 'php|franken|composer|-api$' <<< "$images")" 0
  fin=$((SECONDS + 300))
  until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ]; do
    [ "$SECONDS" -lt "$fin" ] || die "/api/health"
    sleep 2
  done
  semer
  ok "inscription, carte, commentaire avec fichier"
  invitation
  recette "installation neuve"
  exit 0
fi

# ================================================================== gestes sur la pile de production
etape M0 "pile de production au commit ${DEPART:0:12}, avec api, données et sessions"
SHA=$(git -C "$REPO" rev-parse HEAD)
git clone -q --bare "$REPO" "$OUT/origin.git" && git -C "$OUT/origin.git" update-ref refs/heads/main "$SHA" || die "dépôt distant jetable"
git clone -q "$OUT/origin.git" "$OUT/src" && git -C "$OUT/src" checkout -q --detach "$SHA" || die "clone des scripts"
# Compte rendu d'essai, pour jouer la porte de « preparer » avant que le vrai ne soit écrit.
mkdir -p "$OUT/src/docs/reviews" &&
  printf 'REPETITION_RETRAIT=REUSSIE\nREPETITION_RETRAIT_COMMIT=%s\n' "$CIBLE" > "$OUT/src/docs/reviews/essai-repetition-retrait.md" || die "compte rendu d'essai"
git clone -q "$OUT/origin.git" "$PILE_DIR" && git -C "$PILE_DIR" checkout -q --detach "$IMAGES" || die "clone de production"
ecrire_env "$OUT/src/.env.example" "$PILE_DIR/.env" || die ".env"
# Comme en production : pas de COMPOSE_PROFILES, et le secret propre à Symfony.
grep -v '^COMPOSE_PROFILES=' "$PILE_DIR/.env" > "$PILE_DIR/.env.n" && mv "$PILE_DIR/.env.n" "$PILE_DIR/.env"
printf 'APP_SECRET=%s\n' "$APP_SECRET" >> "$PILE_DIR/.env"
# Surcouche hors du dépôt, comme on peut en avoir une en production.
mkdir -p "$OUT/hors" && printf 'services:\n  web:\n    labels:\n      retrait.surcouche: hors-depot\n' > "$OUT/hors/surcouche.yml" || die "surcouche"
awk -v s="$OUT/hors/surcouche.yml" '/^COMPOSE_FILE=/ { $0 = $0 ":" s; n++ } { print } END { exit n != 1 }' "$PILE_DIR/.env" > "$PRIVE/env" &&
  cat "$PRIVE/env" > "$PILE_DIR/.env" || die "COMPOSE_FILE du .env"
STARTED=1
dc build > "$OUT/logs/build.log" 2>&1 || { tail -40 "$OUT/logs/build.log"; die "construction des images de production"; }
# web seul au commit de départ : l'état réel de la production.
git -C "$PILE_DIR" checkout -q --detach "$DEPART" && dc build web > "$OUT/logs/build-web.log" 2>&1 || { tail -40 "$OUT/logs/build-web.log"; die "construction de web"; }
dc up -d --no-build --wait --wait-timeout 900 database api converter web identity board notification attachment import > "$OUT/logs/up.log" 2>&1 || { tail -30 "$OUT/logs/up.log"; die "up -d"; }
commuter() { dc exec -T web taskora-upstream set "$@" < /dev/null > /dev/null 2>&1; }
commuter IDENTITY_UPSTREAM=identity:8080 BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 \
  BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 \
  NOTIFICATION_T3_UPSTREAM=notification:8080 ATTACHMENT_T1_UPSTREAM=attachment:8080 \
  ATTACHMENT_T2_UPSTREAM=attachment:8080 ATTACHMENT_T3_UPSTREAM=attachment:8080 \
  ATTACHMENT_T4_UPSTREAM=attachment:8080 IMPORT_T1_UPSTREAM=import:8080 IMPORT_T2_UPSTREAM=import:8080 || die "amonts des tranches"
dc up -d --no-build --no-deps --wait --wait-timeout 600 gateway > "$OUT/logs/up-gw.log" 2>&1 || { tail -30 "$OUT/logs/up-gw.log"; die "gateway"; }
fin=$((SECONDS + 300))
until commuter API_GATEWAY_UPSTREAM=gateway:8080; do
  [ "$SECONDS" -lt "$fin" ] || die "gateway non routée"
  sleep 2
done
fin=$((SECONDS + 300))
until [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/health")" = 200 ] && [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE/api/boards")" = 401 ]; do
  [ "$SECONDS" -lt "$fin" ] || die "/api/ ne répond pas"
  sleep 2
done
semer
invitation
JETON_INITIAL=$TOKEN
ok "données et session créées"

# Doublures Linux des commandes BSD de la machine de production.
printf '#!/bin/sh\necho "%s"\n' "$MDP" > "$OUT/shims/security"
if [ "$(uname)" = Linux ]; then
  cat > "$OUT/shims/date" << 'EOF'
#!/bin/bash
case "${1:-} ${2:-}" in
  "-j -u") exec /bin/date -u -d "${5}Z" "$6" ;;
  "-r "[0-9]*) exec /bin/date -d "@$2" "$3" ;;
esac
exec /bin/date "$@"
EOF
  cat > "$OUT/shims/sysctl" << 'EOF'
#!/bin/bash
[ "$*" = "-n kern.boottime" ] || exec /usr/sbin/sysctl "$@"
echo "{ sec = $(($(/bin/date +%s) - $(cut -d. -f1 /proc/uptime))), usec = 0 }"
EOF
  cat > "$OUT/shims/df" << 'EOF'
#!/bin/bash
[ "$*" = "-g /System/Volumes/Data" ] || exec /bin/df "$@"
echo "Filesystem 1G-blocks Used Available"
/bin/df -BG --output=source,size,used,avail / | awk 'NR==2{gsub("G",""); print}'
EOF
fi
chmod +x "$OUT/shims/"*
DCONF="${DOCKER_CONFIG:-$HOME/.docker}"

etape M1 "préparation"
gs() { # gs NOM "ARGUMENTS" [VAR=val...] ; sortie dans $G, code dans $RC
  local nom=$1 args=$2
  N=$((${N:-0} + 1))
  G="$OUT/logs/$(printf '%02d' "$N")-$nom.log"
  shift 2
  local t0
  t0=$(date +%s)
  # shellcheck disable=SC2086 # arguments à découper
  env HOME="$OUT/home" DOCKER_CONFIG="$DCONF" PATH="$OUT/shims:$PATH" TASKORA_PROJECT="$P" TASKORA_CHECKOUT="$PILE_DIR" \
    TASKORA_URL="$BASE" PRECONTROLE_MIN_H=0 RECETTE_EMAIL=recette@exemple.test RETRAIT_OBSERVATION_S=10 RETRAIT_ATTENTE_S=180 \
    "$@" timeout 1800 bash "${SCRIPTS:-$OUT/src/docs/ops/scripts}/go-retrait.sh" $args > "$G" 2>&1 < /dev/null
  RC=$?
  echo "----- $(basename "$G") (code $RC)" >> "$OUT/journal.txt"
  sed 's/^/    | /' "$G"
  log "durée $nom : $(($(date +%s) - t0)) s ; $(en_echec "$t0" "$(date +%s)")"
}
en_echec() { # en_echec DEBUT FIN : sondes en échec entre les deux (précision 1 s)
  cat "$OUT"/logs/sonde-*.log 2> /dev/null | awk -v a="$1" -v b="$2" '$1 >= a && $1 <= b { t++
      if ($3 ~ /^5/ || $3 == "000") { n++; if (!d || $1 < d) d = $1; if ($1 > f) f = $1 } }
    END { printf "sondes en échec : %d sur %d, étalées sur %d s", n, t, n ? f - d + 1 : 0 }'
}
dit() { grep -qF -- "$2" "$G" && ok "$1" || ko "$1 : « $2 » absent de $(basename "$G")"; }
reussit() { expect "$1, code" "$RC" 0; dit "$1" "$2"; [ "$RC" = 0 ] || die "$1 en échec"; }
# Relevés « données » : contenu de taskora.* , clés JWT (empreintes), fichier d'amonts, volumes.
sql() { dc exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1" < /dev/null; }
donnees() {
  local t tables
  tables=$(sql "select table_name from information_schema.tables where table_schema='taskora' and table_type='BASE TABLE' order by 1") || return 1
  for t in $tables; do sql "checksum table taskora.\`$t\`" || return 1; done
}
schema() { sql "select table_name,column_name,column_type,is_nullable from information_schema.columns where table_schema='taskora' order by 1,ordinal_position"; }
cles() { docker run --rm --network none -v "${P}_jwt_keys:/k:ro" --entrypoint sh "$(docker inspect "$(cid database)" --format '{{.Image}}')" -c 'cd /k && sha256sum *.pem'; }
amonts_fichier() { dc exec -T web cat /etc/nginx/taskora-upstreams/upstreams.conf < /dev/null; }
vols() { docker volume ls -q --filter "label=com.docker.compose.project=$P" | sort; }

de_base() { docker inspect --format '{{.Id}} {{.State.StartedAt}}' "$(cid database)" "$(cid converter)"; }
# ------------------------------------------------------------------ écarts de configuration antérieurs au retrait
if [ "$MODE" = derive ]; then
  etape D0 "scripts du commit ${ANCIEN:0:7}, database et converter à la configuration dérivée"
  git clone -q "$OUT/origin.git" "$OUT/ancien" && git -C "$OUT/ancien" checkout -q --detach "$ANCIEN" || die "scripts anciens"
  mkdir -p "$OUT/ancien/docs/reviews" &&
    printf 'REPETITION_RETRAIT=REUSSIE\nREPETITION_RETRAIT_COMMIT=%s\n' "$ANCIEN" > "$OUT/ancien/docs/reviews/essai-repetition-retrait.md" || die "compte rendu d'essai"
  SURCOUCHE="$OUT/hors/surcouche.yml"
  cp "$SURCOUCHE" "$PRIVE/surcouche.saine" || die "surcouche"
  deriver() { # deriver SERVICE... : une étiquette de plus dans la surcouche hors dépôt
    local x
    for x in "$@"; do printf '  %s:\n    labels:\n      retrait.derive: "1"\n' "$x" >> "$SURCOUCHE"; done
  }
  assainir() { cat "$PRIVE/surcouche.saine" > "$SURCOUCHE"; }
  deriver database converter
  dc up -d --no-deps --no-build --wait --wait-timeout 600 database converter > "$OUT/logs/up-derive.log" 2>&1 || die "recréation dérivée"
  assainir
  sleep 15
  S0=$(schema) && D0=$(donnees) && V0=$(vols) && B0=$(de_base) || die "relevés de départ"
  api_arrete() { expect "$1 : api recréé ou gardé, arrêté" "$(docker inspect "$(cid api)" --format '{{.State.Running}}')" false; }
  intacts() { expect "$1 : database et converter ni recréés ni redémarrés" "$(de_base)" "$B0"; }
  ECARTS="déjà différents avant le geste, non touchés : $P-converter-1 $P-database-1 ; ils seraient recréés"

  SCRIPTS="$OUT/ancien/docs/ops/scripts"
  etape D1 "préparation et gestes 1 à 4 avec les scripts anciens"
  gs preparer "preparer $ANCIEN"
  reussit "préparation" "Production inchangée"
  gs g1 "sauvegarde"
  reussit "geste 1" "GESTE 1 FAIT"
  gs g2 "gateway"
  reussit "geste 2" "GESTE 2 FAIT"
  gs g3 "web"
  reussit "geste 3" "GESTE 3 FAIT"
  sleep 65
  gs g4 "arret-api"
  reussit "geste 4" "GESTE 4 FAIT"

  etape D2 "geste 5 ancien : le rouge de la production, reproduit"
  gs g5-ancien "supprime-api"
  expect "geste 5 ancien : code" "$RC" 1
  dit "geste 5 ancien : rouge" "un « up -d » recréerait"
  dit "geste 5 ancien : database nommée" "$P-database-1"
  dit "geste 5 ancien : converter nommé" "$P-converter-1"
  dit "geste 5 ancien : retour" "RETOUR CONFIRME (supprime-api)"
  api_arrete "après le rouge"
  intacts "après le rouge"
  expect "checkout resté au commit ancien" "$(git -C "$PILE_DIR" rev-parse HEAD)" "$ANCIEN"

  SCRIPTS="$OUT/src/docs/ops/scripts"
  etape D3 "scripts nouveaux : DRY, puis dérive ajoutée pendant le geste (board) : rouge"
  gs g5-dry "supprime-api" DRY=1
  reussit "geste 5 DRY" "DRY : portes vertes"
  dit "geste 5 DRY : écarts montrés" "$ECARTS"
  MARQUE="$OUT/home/taskora-backups/retrait-symfony/marque"
  rm -f "${MARQUE:?}"
  (fin=$((SECONDS + 600)); until [ -f "$MARQUE" ]; do [ "$SECONDS" -lt "$fin" ] || exit 1; sleep 0.2; done; deriver board) &
  GUET=$!
  SONDES="$GUET"
  gs g5-nouvelle-derive "supprime-api" RETRAIT_PANNE=supprime-api:attente
  wait "$GUET" || ko "dérive de board non posée"
  SONDES=""
  assainir
  expect "dérive nouvelle : code" "$RC" 1
  expect "dérive nouvelle : seule board est nommée" "$(grep '^ROUGE' "$G" | sed 's/ *$//')" "ROUGE : un « up -d » recréerait : $P-board-1"
  dit "dérive nouvelle : retour" "RETOUR CONFIRME (supprime-api)"
  api_arrete "après le rouge de board"
  intacts "après le rouge de board"

  etape D4 "geste 5 accepté, retour, rejoué"
  gs g5 "supprime-api"
  reussit "geste 5" "GESTE 5 FAIT"
  dit "geste 5 : écarts montrés" "$ECARTS"
  dit "geste 5 : aucune nouvelle recréation" "aucune nouvelle recréation"
  intacts "geste 5"
  gs g5-retour "retour supprime-api"
  reussit "retour 5" "RETOUR CONFIRME (supprime-api)"
  api_arrete "retour 5"
  gs g5-bis "supprime-api"
  reussit "geste 5 rejoué" "GESTE 5 FAIT"
  intacts "geste 5 rejoué"
  expect "aucun conteneur api" "$(docker ps -aq --filter "name=^$P-api-1\$" | grep -c .)" 0
  expect "schéma de taskora inchangé" "$(schema | cksum)" "$(cksum <<< "$S0")"
  expect "lignes de taskora inchangées" "$(donnees | cksum)" "$(cksum <<< "$D0")"
  expect "liste des volumes inchangée" "$(vols)" "$V0"
  expect "jeton d'avant le geste 1 accepté" "$(TOKEN=$JETON_INITIAL; appel -o /dev/null -w '%{http_code}' "$BASE/api/me")" 200
  recette "après le retrait"
  exit 0
fi

gs preparer-dry "preparer $CIBLE" DRY=1
reussit "préparation DRY : les portes acceptent l'état de départ" "DRY : portes vertes"
dit "DRY : checkout lu" "checkout de production : ${DEPART:0:12}"
gs preparer "preparer $CIBLE"
reussit "préparation" "Production inchangée"

S0=$(schema) && D0=$(donnees) && K0=$(cles) && A0=$(amonts_fichier) && V0=$(vols) || die "relevés de départ"

# Sondes 10/s par famille : « instant famille code ». Les écritures n'en font pas partie.
sonder() { # sonder FAMILLE CHEMIN
  while :; do
    c=$(curl -s -m 5 -o /dev/null -w '%{http_code}' --config <(printf 'header = "Authorization: Bearer %s"\n' "$JETON_INITIAL") "$BASE$2")
    echo "$(date +%s) $1 $c"
    sleep 0.1
  done >> "$OUT/logs/sonde-$1.log"
}
for f in "sante:/api/health" "identite:/api/me" "tableaux:/api/boards" "carte:/api/cards/$CARD" \
  "piece:/api/cards/$CARD/attachments" "notifications:/api/notifications/unread-count" "page:/" "envois:/uploads/retrait-absent"; do
  sonder "${f%%:*}" "${f#*:}" &
  SONDES="$SONDES $!"
done
# Fenêtres de coupure de web : la seule où une sonde peut échouer.
: > "$OUT/fenetres"
avec_coupure() { local a r=0; a=$(date +%s); "$@" || r=$?; echo "$((a)) $(($(date +%s) + 2))" >> "$OUT/fenetres"; return "$r"; }
commun() { # commun LIBELLE : contrôles après un geste ou un retour
  local x
  for x in "/api/health 200" "/api/boards 401" "/ 200"; do
    expect "$1 : ${x% *}" "$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE${x% *}")" "${x#* }"
  done
  expect "$1 : jeton d'avant le geste 1 accepté (SC-RETRAIT-006)" \
    "$(TOKEN=$JETON_INITIAL; appel -o /dev/null -w '%{http_code}' "$BASE/api/me")" 200
  expect "$1 : données de taskora intactes" "$(donnees | cksum)" "$(cksum <<< "$D0")"
  expect "$1 : fichier d'amonts intact" "$(amonts_fichier | cksum)" "$(cksum <<< "$A0")"
}

up_entre_gestes() { # up_entre_gestes ETIQUETTE : le « docker compose up -d » qu'un utilisateur taperait
  local j="$OUT/logs/up-$1.log" base avant apres
  base=$(de_base) && avant=$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$P" | sort) || die "relevé avant « up -d »"
  avec_coupure dc up -d --wait --wait-timeout 600 > "$j" 2>&1
  expect "$1 : « up -d », code" "$?" 0
  apres=$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$P" | sort)
  log "$1 : conteneurs recréés par « up -d » : $(comm -13 <(echo "$avant") <(echo "$apres") | while read -r i; do docker inspect --format '{{.Name}}' "$i"; done | tr '\n' ' ')"
  expect "$1 : database et converter non recréés (témoin des 24 h)" "$(de_base)" "$base"
  expect "$1 : api toujours en marche" "$(docker inspect "$(cid api)" --format '{{.State.Running}}')" true
  commun "$1"
  for x in "/api/boards/$BOARD" "/api/cards/$CARD" "/api/cards/$CARD/attachments" "/api/notifications/unread-count"; do
    expect "$1 : $x" "$(TOKEN=$JETON_INITIAL; appel -o /dev/null -w '%{http_code}' "$BASE$x")" 200
  done
}

# Restes d'une ancienne installation : 17 réglages du .env désignent encore Symfony (le fichier d'amonts prime).
restes_env() {
  local k
  {
    for k in IDENTITY BOARD_T1 BOARD_T2 BOARD_T3 BOARD_T4 BOARD_T5 ATTACHMENT_T1 ATTACHMENT_T2 ATTACHMENT_T3 \
      ATTACHMENT_T4 NOTIFICATION_T1 NOTIFICATION_T2 NOTIFICATION_T3 IMPORT_T1 IMPORT_T2; do echo "${k}_UPSTREAM=api:80"; done
    echo TRASH_PURGE_OWNER=api
    echo API_GATEWAY_UPSTREAM=legacy
  } >> "$PILE_DIR/.env"
}

etape G1 "sauvegarde"
gs g1-dry "sauvegarde" DRY=1
reussit "geste 1 DRY" "DRY : portes vertes"
gs g1 "sauvegarde"
reussit "geste 1" "GESTE 1 FAIT"
dit "geste 1 : restauration prouvée" "restauration prouvée"
expect "geste 1 : aucun avis .env avant l'avance du checkout" "$(grep -c 'A CHANGER' "$G")" 0
commun "geste 1"

etape G2 "gateway : panne, coupure, retour, reprise"
gs g2-panne "gateway" RETRAIT_PANNE=gateway
expect "panne : code" "$RC" 1
dit "panne : retour" "RETOUR CONFIRME (gateway)"
commun "retour automatique du geste 2"
gs g2-coupure "gateway" RETRAIT_PANNE=gateway:coupure
expect "script tué" "$RC" 137
gs g2 "gateway"
dit "relance : retour d'abord" "RETOUR CONFIRME (gateway)"
reussit "geste 2" "GESTE 2 FAIT"
dit "geste 2 : consigne" "ne pas lancer docker compose up ni --remove-orphans avant la fin"
dit "geste 2 : .env sans amont, aucun avis" "aucune clé de web ne désigne encore Symfony"
commun "geste 2"
gs g2-retour "retour gateway"
reussit "retour 2" "RETOUR CONFIRME (gateway)"
commun "retour 2"
gs g2-bis "gateway"
reussit "geste 2 rejoué" "GESTE 2 FAIT"

etape U2 "« up -d » après le geste 2"
up_entre_gestes apres-geste-2
# .env comme en production (sans amont) : web prend les nouveaux défauts, « up -d » le recrée avec son image.
expect "après le geste 2 : web recréé par « up -d »" "$(grep -c "conteneurs recréés.*$P-web-1" "$OUT/journal.txt")" 1
restes_env || die ".env (amonts restés)"
log ".env : 17 réglages *_UPSTREAM restés sur Symfony à partir d'ici"

etape U3 "abandon au geste 3, puis « up -d »"
avec_coupure gs g3-panne "web" RETRAIT_PANNE=web
expect "panne web : code" "$RC" 1
dit "panne web : retour" "RETOUR CONFIRME (web)"
commun "abandon au geste 3"
up_entre_gestes apres-abandon-geste-3

etape G3 "web : coupure mesurée, retour, reprise"
avec_coupure gs g3 "web"
reussit "geste 3" "GESTE 3 FAIT"
expect "geste 3 : les 17 réglages restés dans le .env sont nommés" "$(sed -n 's/^A CHANGER PAR VOUS.* : //p' "$G" | wc -w | tr -d ' ')" 17
dit "geste 3 : amonts à l'octet près" "identique à l'octet près"
grep '^coupure mesurée' "$G" | while read -r l; do log "$l"; done
commun "geste 3"
avec_coupure gs g3-retour "retour web"
reussit "retour 3" "RETOUR CONFIRME (web)"
commun "retour 3"
avec_coupure gs g3-bis "web"
reussit "geste 3 rejoué" "GESTE 3 FAIT"

etape A4 ".env sans les adresses internes : geste 4 refusé, rien n'est arrêté"
board_neuf() { dc up -d --no-deps --no-build --wait --wait-timeout 600 board > "$OUT/logs/up-board.log" 2>&1 && sleep 15; }
recreer_board() { avec_coupure board_neuf || die "board non recréé"; }
cp "$PILE_DIR/.env" "$PRIVE/env.complet" &&
  grep -vE '^(NOTIFICATION|STORAGE)_INTERNAL_URL=' "$PRIVE/env.complet" > "$PILE_DIR/.env" || die ".env sans les adresses"
recreer_board
gs g4-sans-adresses "arret-api"
expect "sans adresses internes : code" "$RC" 1
dit "sans adresses : notification nommée" "board : NOTIFICATION_INTERNAL_URL"
dit "sans adresses : stockage nommé" "board : STORAGE_INTERNAL_URL"
expect "sans adresses : api toujours en marche" "$(docker inspect "$(cid api)" --format '{{.State.Running}}')" true
cat "$PRIVE/env.complet" > "$PILE_DIR/.env" || die ".env rétabli"
recreer_board

etape G4 "arrêt d'api, retour, reprise"
sleep 65 # les connexions fermées depuis le geste 3 s'effacent
gs g4 "arret-api"
reussit "geste 4" "GESTE 4 FAIT"
commun "geste 4"
gs g4-retour "retour arret-api"
reussit "retour 4" "RETOUR CONFIRME (arret-api)"
commun "retour 4"
sleep 65
gs g4-bis "arret-api"
reussit "geste 4 rejoué" "GESTE 4 FAIT"

etape G5 "suppression d'api, retour, reprise"
gs g5 "supprime-api"
reussit "geste 5" "GESTE 5 FAIT"
dit "geste 5 : retour prouvé avant la suppression" "retour du geste 5 : possible"
commun "geste 5"
gs g5-retour "retour supprime-api"
reussit "retour 5" "RETOUR CONFIRME (supprime-api)"
expect "retour 5 : api recréé avec la surcouche hors dépôt" \
  "$(docker inspect "$(cid api)" --format '{{index .Config.Labels "com.docker.compose.project.config_files"}}' | grep -c 'compose-api/[0-9]*-surcouche\.yml')" 1
commun "retour 5"
gs g5-bis "supprime-api"
reussit "geste 5 rejoué" "GESTE 5 FAIT"

etape FIN "sondes, données intactes, « up -d » qui ne recrée rien"
# shellcheck disable=SC2086 # liste de processus
kill $SONDES 2> /dev/null
SONDES=""
for f in "$OUT"/logs/sonde-*.log; do
  r=$(awk 'FNR == NR { a[++n] = $1; b[n] = $2; next }
    { t++; dans = 0; for (i = 1; i <= n; i++) if ($1 >= a[i] && $1 <= b[i]) dans = 1
      if ($3 ~ /^5/ || $3 == "000") { if (dans) c++; else e++ } }
    END { printf "%d %d %d", t, e, c }' "$OUT/fenetres" "$f")
  read -r total hors dedans <<< "$r"
  log "sonde $(basename "$f" .log) : $total requêtes, $hors en échec hors coupure de web, $dedans pendant"
  [ "$total" -gt 0 ] && [ "$hors" = 0 ] && ok "0 x 5xx et aucune sans réponse hors coupure ($(basename "$f" .log))" || ko "sonde $(basename "$f" .log) : $hors échecs"
done
expect "schéma de taskora inchangé (SC-RETRAIT-002)" "$(schema | cksum)" "$(cksum <<< "$S0")"
expect "lignes de taskora inchangées" "$(donnees | cksum)" "$(cksum <<< "$D0")"
expect "clés JWT inchangées" "$(cles)" "$K0"
expect "fichier d'amonts inchangé" "$(amonts_fichier)" "$A0"
expect "liste des volumes inchangée" "$(vols)" "$V0"
expect "aucun conteneur api" "$(docker ps -aq --filter "name=^$P-api-1\$" | grep -c .)" 0
# Sans dépendances : avec elles, la simulation attend sans fin les services à exécution unique ; le vrai
# « up -d » qui suit couvre la pile entière.
# Depuis le checkout de la pile : le compose lu est le sien, pas celui du dépôt des scripts.
(cd "$PILE_DIR" && timeout 300 docker compose -p "$P" --profile identity --profile board --profile attachment \
  --profile notification --profile import --profile gateway --dry-run up -d --no-deps --no-build \
  database converter web identity board attachment notification import gateway > "$OUT/logs/dry-run-final.log" 2>&1) || ko "dry-run final"
expect "« up -d » final ne recrée rien" "$(grep -cE 'Recreate' "$OUT/logs/dry-run-final.log")" 0
avant=$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$P" | sort)
dc up -d --no-build --wait --wait-timeout 600 > "$OUT/logs/up-final.log" 2>&1 || ko "up -d réel final"
expect "après un vrai « up -d » : mêmes conteneurs en marche" "$(docker ps -q --no-trunc --filter "label=com.docker.compose.project=$P" | sort)" "$avant"
recette "après le retrait"
expect "jeton d'avant le geste 1 toujours accepté" "$(TOKEN=$JETON_INITIAL; appel -o /dev/null -w '%{http_code}' "$BASE/api/me")" 200
