#!/usr/bin/env bash
# Parcours de docs/production.md sur un « petit serveur » JETABLE (CI seulement) : deux processeurs, mémoire
# bornée pour TOUS les conteneurs ensemble (tranche systemd), stockage S3 compatible avec les droits livrés,
# mode invitation dès le premier démarrage.
#   SC-PROD-512 à 516 : .env par init-env.sh, stockage refusé, premier déploiement en échec puis repris,
#                       premier compte par la commande de la documentation ;
#   SC-PROD-519 : mémoire sous charge (memoire-check.py), copies et redéploiement compris.
# Usage, depuis la racine du dépôt : petit-vps-check.sh images | bornes | parcours <dossier des exports>
set -euo pipefail

[ "${CI:-}" = true ] || { echo "petit-vps-check.sh : réservé à la CI" >&2; exit 1; }
PREFIX=localhost:5000/taskora
DOMAIN=taskora.exemple.test
BASE="https://$DOMAIN"
TOOL=deploy/taskora.sh
SLICE=taskora-serveur.slice
# Serveur de 4 Go : environ 3,8 Gio vus par Linux, moins le système et Docker.
SLICE_MEMORY="${SLICE_MEMORY:-3300M}"
SLICE_SWAP="${SLICE_SWAP:-2G}"
S3_IMAGE=versity/versitygw:v1.12.0@sha256:6c597c8e9f7aa4ea25ebc1c414349949d1b385a08eac84705e1ec2a876bb8158
FILES_IMAGE=chrislusf/seaweedfs:4.59@sha256:99e4fa17c0e5e449e75faa67957a6216b4c342f9c5ab868474c25d5f028c3aef
SHA="$(git rev-parse HEAD)"

fail() {
  echo "::error::$1"
  exit 1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else fail "$1 : « $2 », attendu « $3 »"; fi
}
mask() { echo "::add-mask::$1"; }

images() {
  deploy/build-images.sh "$PREFIX" "$SHA"
  local name
  for name in $(deploy/build-images.sh --list); do docker push -q "$PREFIX-$name:$SHA" > /dev/null; done
  # Comme sur un serveur neuf : tout est tiré du registre.
  docker image ls --format '{{.Repository}}:{{.Tag}}' | grep "^$PREFIX-" | xargs docker image rm > /dev/null
}

# Tous les conteneurs du serveur dans une même tranche : la somme est bornée, comme sur la vraie machine.
bornes() {
  printf '[Slice]\nMemoryMax=%s\nMemorySwapMax=%s\nCPUQuota=200%%\n' "$SLICE_MEMORY" "$SLICE_SWAP" \
    | sudo tee "/etc/systemd/system/$SLICE" > /dev/null
  sudo mkdir -p /etc/docker
  { sudo cat /etc/docker/daemon.json 2> /dev/null || echo '{}'; } | jq --arg s "$SLICE" '."cgroup-parent" = $s' > /tmp/daemon.json
  sudo install -m 644 /tmp/daemon.json /etc/docker/daemon.json
  sudo systemctl daemon-reload
  sudo systemctl start "$SLICE"
  sudo systemctl restart docker
  check "limite commune" "$(cat "/sys/fs/cgroup/taskora.slice/$SLICE/memory.max")" "$(numfmt --from=iec "$SLICE_MEMORY")"
  docker start registre > /dev/null
  free -m
  swapon --show
}

work=""
finish() {
  [ -z "$work" ] || rm -rf "${work:?}"
  sudo pkill -f 'http.server 443' 2> /dev/null || true
}
host() { curl -sk --max-time 30 --resolve "$DOMAIN:443:127.0.0.1" "$@"; }
api() { # méthode, chemin, jeton ou vide, corps ou vide ; rend le code, corps dans $work/body
  local options=(-X "$1" -o "$work/body" -w '%{http_code}')
  [ -z "$3" ] || options+=(-H "Authorization: Bearer $3")
  [ -z "$4" ] || options+=(-H 'Content-Type: application/json' --data "$4")
  host "${options[@]}" "$BASE$2" || true
}
register() { # e-mail, jeton ou vide
  api POST /api/auth/register "" "$(jq -nc --arg e "$1" --arg p "$password" --arg t "$2" \
    '{email: $e, name: "Mesure Importeur", password: $p} + (if $t == "" then {} else {inviteToken: $t} end)')"
}
refused() { # libellé, commande… ; sortie dans $work/out
  local label="$1" code=0
  shift
  "$@" > "$work/out" 2>&1 || code=$?
  cat "$work/out"
  [ "$code" -ne 0 ] || fail "$label : accepté"
  echo "OK : $label"
}
contains() { grep -F -- "$1" "$work/out" > /dev/null || fail "« $1 » absent du message"; }
set_env() { # nom, valeur
  { grep -v "^$1=" .env || true; } > "$work/env"
  printf '%s=%s\n' "$1" "$2" >> "$work/env"
  cat "$work/env" > .env
}

parcours() { # dossier des exports
  local gateway s3 files endpoint try admin_key files_key copies_key token id key
  work="$(mktemp -d)"
  trap finish EXIT
  gateway="$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}')"
  s3="http://$gateway:7070"
  files="http://$gateway:7071"

  echo "--- deux stockages S3 jetables, une clé limitée pour chacun (deploy/s3)"
  admin_key="$(openssl rand -hex 20)"
  files_key="$(openssl rand -hex 20)"
  copies_key="$(openssl rand -hex 20)"
  password="$(openssl rand -hex 16)"
  mask "$admin_key"; mask "$files_key"; mask "$copies_key"; mask "$password"
  # Hors de la tranche : ces stockages ne sont pas sur le serveur. Fichiers : SeaweedFS, qui accepte le
  # chiffrement SSE-S3 demandé par attachment ; copies : versitygw, comme sauvegarde-check.sh.
  jq -n --arg a "$admin_key" --arg f "$files_key" '{identities: [
    {name: "administrateur", credentials: [{accessKey: "administrateur", secretKey: $a}], actions: ["Admin", "Read", "Write", "List"]},
    {name: "cle-fichiers", credentials: [{accessKey: "cle-fichiers", secretKey: $f}], actions: []}]}' > "$work/s3.json"
  chmod 755 "$work"
  chmod 644 "$work/s3.json"
  docker run -d --name ci-fichiers --cgroup-parent system.slice -p "$gateway:7071:8333" -v "$work/s3.json:/etc/s3.json:ro" \
    -e WEED_S3_SSE_KEK="$(openssl rand -hex 32)" "$FILES_IMAGE" \
    server -dir=/data -s3 -s3.config=/etc/s3.json -master.volumeSizeLimitMB=1024 > /dev/null
  docker run -d --name ci-stockage --cgroup-parent system.slice -p "$gateway:7070:7070" -v /donnees -v /versions -v /comptes \
    -e ROOT_ACCESS_KEY=administrateur -e ROOT_SECRET_KEY="$admin_key" "$S3_IMAGE" \
    --port :7070 --iam-dir /comptes posix --versioning-dir /versions /donnees > /dev/null
  admin() { # stockage, arguments d'aws s3api
    AWS_ACCESS_KEY_ID=administrateur AWS_SECRET_ACCESS_KEY="$admin_key" AWS_DEFAULT_REGION=us-east-1 \
      aws --endpoint-url "$1" s3api "${@:2}"
  }
  for endpoint in "$files" "$s3"; do
    for try in $(seq 1 60); do
      if admin "$endpoint" list-buckets > /dev/null 2>&1; then break; fi
      [ "$try" != 60 ] || fail "stockage jetable muet"
      sleep 1
    done
  done
  bucket() { # stockage, bucket, compte, droits
    admin "$1" create-bucket --bucket "$2" > /dev/null
    admin "$1" put-bucket-versioning --bucket "$2" --versioning-configuration Status=Enabled
    sed -e "s/BUCKET/$2/g" -e 's/PREFIXE/taskora/g' "$4" | jq --arg u "$3" '.Statement[].Principal = {AWS: $u}' > "$work/droits"
    admin "$1" put-bucket-policy --bucket "$2" --policy "file://$work/droits"
  }
  docker exec -e ADMIN_ACCESS_KEY=administrateur -e ADMIN_SECRET_KEY="$admin_key" ci-stockage \
    versitygw admin --endpoint-url http://127.0.0.1:7070 create-user -a cle-copies -s "$copies_key" -r user
  bucket "$files" fichiers arn:aws:iam::000000000000:user/cle-fichiers deploy/s3/droits-fichiers.json
  bucket "$s3" copies cle-copies deploy/s3/droits-sauvegardes.json

  echo "--- .env d'un coup (SC-PROD-516)"
  ATTACHMENT_AWS_ACCESS_KEY_ID=cle-fichiers ATTACHMENT_AWS_SECRET_ACCESS_KEY=mauvaise-cle \
    BACKUP_S3_ACCESS_KEY_ID=cle-copies BACKUP_S3_SECRET_ACCESS_KEY="$copies_key" \
    deploy/init-env.sh --domaine essai.duckdns.org --email moi@monsite.fr --github moncompte \
    --bucket fichiers --region us-east-1 --bucket-copies copies < /dev/null
  # Ce que la CI ne peut pas avoir : vrai nom, vraie autorité de certification, vrai S3, ghcr.io.
  set_env TASKORA_DOMAINE_FICTIF oui
  set_env TASKORA_DOMAIN "$DOMAIN"
  set_env TASKORA_PUBLIC_URL "$BASE"
  set_env TASKORA_ACME_EMAIL internal
  set_env TASKORA_IMAGE_PREFIX "$PREFIX"
  set_env AWS_S3_ENDPOINT "$files"
  set_env BACKUP_S3_REPOSITORY "s3:$s3/copies/taskora"
  set_env COMPOSE_PROJECT_NAME taskora-ci-petit
  # Purge de la corbeille toutes les 30 s au lieu de 6 h.
  set_env BOARD_PURGE_TICK PT5S
  set_env BOARD_PURGE_INTERVAL PT30S
  sudo install -D -m 644 docs/legal.example.json /etc/taskora/legal.json
  deploy/check-config.sh

  echo "--- mauvaise clé S3 : rien ne démarre (SC-PROD-514)"
  refused "stockage refusé" "$TOOL" deploy "$SHA"
  contains "aucun conteneur n'a été modifié"
  contains S3
  check "aucun conteneur du serveur" "$(docker ps -aq --filter label=com.docker.compose.project=taskora-ci-petit)" ""
  set_env ATTACHMENT_AWS_SECRET_ACCESS_KEY "$files_key"

  echo "--- premier déploiement en échec, port 443 déjà pris (SC-PROD-512)"
  sudo python3 -m http.server 443 --bind 127.0.0.1 > /dev/null 2>&1 &
  sleep 1
  refused "premier déploiement" "$TOOL" deploy "$SHA"
  contains "premier déploiement"
  if grep -F 'taskora.sh rollback' "$work/out" > /dev/null; then fail "retour impossible conseillé"; fi
  "$TOOL" compose ps
  "$TOOL" compose logs --tail 5 web
  "$TOOL" backup
  sudo pkill -f 'http.server 443'
  sleep 1
  time "$TOOL" deploy "$SHA"
  "$TOOL" status
  docker system df

  echo "--- premier compte, commandes de docs/production.md (SC-PROD-513)"
  check "mode dès le premier démarrage" "$(api GET /api/auth/config "" "") $(jq -r .registration "$work/body")" "200 invitation"
  check "inscription sans lien" "$(register premiere@exemple.test "")" 403
  "$TOOL" compose run --rm --no-deps identity --identity.invite=premiere@exemple.test > "$work/lien"
  token="$(grep -oE "$BASE/register#invite=[A-Za-z0-9_.-]+" "$work/lien" | sed 's/.*=//')"
  [ -n "$token" ] || fail "aucun lien affiché"
  mask "$token"
  check "inscription par le lien" "$(register premiere@exemple.test "$token")" 201
  token="$(jq -r .token "$work/body")"
  mask "$token"
  invite() { # rend « code jeton présent »
    local code
    code="$(api POST "/api/boards/$board/members" "$token" "{\"email\":\"$1\",\"role\":\"member\"}")"
    echo "$code $(jq 'has("signupToken")' "$work/body")"
  }
  check "tableau" "$(api POST /api/boards "$token" '{"title":"Premier"}')" 201
  board="$(jq -r .id "$work/body")"
  check "avant TASKORA_INVITERS : pas de lien" "$(invite un@exemple.test)" "202 false"
  set_env TASKORA_INVITERS premiere@exemple.test
  "$TOOL" compose up -d --no-deps --wait board
  sleep 11 # nginx relit les adresses toutes les 10 s
  check "après : lien d'inscription rendu" "$(invite deux@exemple.test)" "202 true"
  "$TOOL" compose run --rm --no-deps identity --identity.reset-link=premiere@exemple.test > "$work/lien"
  grep -oE "$BASE/reset-password#token=[A-Za-z0-9_.-]+" "$work/lien" > /dev/null || fail "aucun lien de mot de passe"
  echo "OK : lien de mot de passe"

  echo "--- HTTPS sur un nom partagé (SC-PROD-518)"
  host -D "$work/headers" -o /dev/null "$BASE/"
  check "HSTS pour ce seul nom" "$(tr -d '\r' < "$work/headers" | sed -n 's/^strict-transport-security: //Ip')" "max-age=31536000"

  echo "--- pièce jointe dans le bucket, sous le préfixe des droits"
  printf 'contenu' > "$work/piece.txt"
  check "liste" "$(api POST "/api/boards/$board/lists" "$token" '{"title":"L"}')" 201
  id="$(jq -r .id "$work/body")"
  check "carte" "$(api POST "/api/lists/$id/cards" "$token" '{"title":"C"}')" 201
  id="$(jq -r .id "$work/body")"
  check "envoi" "$(host -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $token" -F "file=@$work/piece.txt" "$BASE/api/cards/$id/attachments")" 201
  key="$(admin "$files" list-objects-v2 --bucket fichiers --query 'Contents[].Key' --output text)"
  case "$key" in taskora/*) echo "OK : objet sous taskora/" ;; *) fail "objet hors du préfixe : $key" ;; esac

  echo "--- sortie des commandes : jamais une ligne de la JVM (SC-ATTACH-070)"
  local service
  for service in identity board attachment import; do
    # Une option de journal inconnue fait écrire la JVM avant tout programme.
    check "$service : message de la JVM hors de la sortie standard" \
      "$(docker run --rm --entrypoint java "$PREFIX-$service:$SHA" -Xlog:inconnu=warning -version 2> /dev/null)" ""
  done
  # Service en marche, même /tmp : deux JVM de même numéro de processus. Le fichier envoyé a moins de 7 jours.
  "$TOOL" compose run --rm --no-deps -T attachment --attachment.storage-list < /dev/null > "$work/liste"
  check "liste des fichiers seule" "$(cat "$work/liste")" "fin 0"
  "$TOOL" compose run --rm --no-deps -T board --board.unused-files=count < "$work/liste" > "$work/compte"
  check "compte des fichiers orphelins seul" "$(tr '\n' ' ' < "$work/compte")" \
    "fichiers.total=0 fichiers.utilises=0 fichiers.inutilises=0 fichiers.confirmation-requise=0 "

  echo "--- mémoire (SC-PROD-519)"
  deploy/sauvegarde.sh initialiser
  echo "127.0.0.1 $DOMAIN" | sudo tee -a /etc/hosts > /dev/null
  # Seconde version, mêmes images : le redéploiement recrée tous les services à la fois.
  local next name
  next="$(git -c user.name=ci -c user.email=ci@exemple.test commit -q --allow-empty -m 'ci: version suivante' && git rev-parse HEAD)"
  git checkout -q "$SHA"
  for name in $(deploy/build-images.sh --list); do
    docker tag "$PREFIX-$name:$SHA" "$PREFIX-$name:$next"
    docker push -q "$PREFIX-$name:$next" > /dev/null
  done
  SESSION="$token" SUIVANTE="$next" SLICE="/sys/fs/cgroup/taskora.slice/$SLICE" \
    python3 -I deploy/tests/memoire-check.py "$1"
}

case "${1:-}" in
  images) images ;;
  bornes) bornes ;;
  parcours) parcours "${2:?dossier des exports}" ;;
  *) fail "usage : petit-vps-check.sh images | bornes | parcours <dossier>" ;;
esac
