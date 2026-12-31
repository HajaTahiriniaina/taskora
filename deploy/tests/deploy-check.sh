#!/usr/bin/env bash
# SC-PROD-302 à 304 sur une pile JETABLE (CI seulement) : déploiement, second déploiement, refus, échecs
# provoqués, retour en une commande, restauration. Lancé depuis la racine du dépôt, avec son .env jetable
# et un registre local ; laisse la pile démarrée (deploy/tests/stack-check.sh la contrôle ensuite).
set -euo pipefail

[ "${CI:-}" = true ] || { echo "deploy-check.sh : réservé à la CI" >&2; exit 1; }
PROJECT="$(sed -n 's/^COMPOSE_PROJECT_NAME=//p' .env)"
[ -n "$PROJECT" ] && [ "$PROJECT" != taskora ] || { echo "projet jetable exigé" >&2; exit 1; }
PREFIX="$(sed -n 's/^TASKORA_IMAGE_PREFIX=//p' .env)"
DOMAIN=taskora.exemple.test
TOOL=deploy/taskora.sh
work="$(mktemp -d)"
trap 'rm -rf "${work:?}"' EXIT

fail() {
  echo "::error::$1"
  exit 1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else fail "$1 : « $2 », attendu « $3 »"; fi
}
host() { curl -sk --max-time 20 --resolve "$DOMAIN:443:127.0.0.1" "$@"; }

commit() { # message ; rend le SHA
  git -c user.name=ci -c user.email=ci@exemple.test commit -q --allow-empty -am "$1"
  git rev-parse HEAD
}
container() { docker ps -q --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.service=$1"; }
image_of() { docker inspect -f '{{.Config.Image}}' "$(container "$1")"; }
APP="identity board attachment notification import gateway web"
apps_on() { # SHA attendu pour chaque service applicatif
  local service seen
  for service in $APP; do
    seen="$(image_of "$service")"
    check "image de $service" "${seen##*:}" "$1"
  done
}
ids() { for service in $APP database caddy; do printf '%s=%s ' "$service" "$(container "$service")"; done; }
volumes() {
  docker volume ls -q --filter "label=com.docker.compose.project=$PROJECT" | sort \
    | xargs docker volume inspect -f '{{.Name}} {{.CreatedAt}}'
}
password="$(openssl rand -hex 16)"
echo "::add-mask::$password"
register() { # e-mail
  host -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"name\":\"Essai\",\"password\":\"$password\"}" "https://$DOMAIN/api/auth/register"
}
login() {
  host -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$password\"}" "https://$DOMAIN/api/auth/login"
}
tag_images() { # ancien SHA, nouveau SHA
  local name
  for name in $(deploy/build-images.sh --list); do
    docker tag "$PREFIX-$name:$1" "$PREFIX-$name:$2"
    docker push -q "$PREFIX-$name:$2" > /dev/null
  done
}
refused() { # libellé, commande… : code non nul et commande de retour annoncée
  local label="$1" code=0
  shift
  "$@" > "$work/out" 2>&1 || code=$?
  cat "$work/out"
  [ "$code" -ne 0 ] || fail "$label : accepté"
  grep -qF 'deploy/taskora.sh rollback' "$work/out" || fail "$label : commande de retour absente"
  echo "OK : $label refusé, retour annoncé"
}

# Cinq commits : A, B (sans changement), C (db-init en échec), D (images jamais publiées),
# E (migration de taskora en échec, image db-schema construite depuis E).
A="$(git rev-parse HEAD)"
B="$(commit 'ci: B')"
echo 'exit 1' > "$work/init"
sed -i "1r $work/init" docker/mariadb/initdb.d/10-taskora-init.sh
C="$(commit 'ci: C, db-init en échec')"
git checkout -q "$B"
D="$(commit 'ci: D, sans images')"
git checkout -q "$B"
echo 'SELECT 1 FROM ci_table_absente;' > docker/mariadb/migrations/V999__ci_echec.sql
git add docker/mariadb/migrations/V999__ci_echec.sql
E="$(commit 'ci: E, migration en échec')"
git checkout -q "$A"

echo "--- images de A, étiquetées aussi pour B et C (SC-PROD-301)"
deploy/build-images.sh "$PREFIX" "$A"
deploy/build-images.sh --verify "$PREFIX" "$A"
for name in $(deploy/build-images.sh --list); do docker push -q "$PREFIX-$name:$A" > /dev/null; done
tag_images "$A" "$B"
tag_images "$A" "$C"
# Pour E, seule db-schema diffère : elle porte la migration fautive.
tag_images "$A" "$E"
git checkout -q "$E"
deploy/build-images.sh "$PREFIX" "$E" db-schema
docker push -q "$PREFIX-db-schema:$E" > /dev/null
git checkout -q "$A"

echo "--- premier déploiement (SC-PROD-302)"
refused "retour sans déploiement antérieur" "$TOOL" rollback
"$TOOL" deploy "$A"
apps_on "$A"
check "API" "$(host -o /dev/null -w '%{http_code}' "https://$DOMAIN/api/health")" 200
check "compte témoin" "$(register temoin@exemple.test)" 201

echo "--- second déploiement"
"$TOOL" deploy "$B"
apps_on "$B"
check "compte témoin conservé" "$(login temoin@exemple.test)" 200
backup="$(ls -t var/sauvegardes/*.sql.gz | head -n 1)"
check "droits de la sauvegarde" "$(stat -c '%a' "$backup")" 600
[ "$(gzip -dc "$backup" | grep -c 'temoin@exemple.test')" -gt 0 ] || fail "sauvegarde sans le compte témoin"
check "compte créé après la sauvegarde" "$(register apres@exemple.test)" 201

echo "--- informations légales incomplètes (SC-PROD-304)"
cp legal.json "$work/legal.json"
jq '.hostAddress = ""' "$work/legal.json" > legal.json
before="$(ids)"
refused "legal.json incomplet" "$TOOL" deploy "$A"
grep -qF hostAddress "$work/out" || fail "champ fautif non nommé"
check "aucun conteneur touché" "$(ids)" "$before"
check "version du dépôt inchangée" "$(git rev-parse HEAD)" "$B"
cat "$work/legal.json" > legal.json

echo "--- échecs provoqués"
refused "images absentes" "$TOOL" deploy "$D"
check "aucun conteneur touché" "$(ids)" "$before"
check "version du dépôt inchangée" "$(git rev-parse HEAD)" "$B"
before_apps="$(for s in $APP; do container "$s"; done)"
refused "db-init en échec" "$TOOL" deploy "$C"
check "services applicatifs ni recréés ni remplacés" "$(for s in $APP; do container "$s"; done)" "$before_apps"
apps_on "$B"

echo "--- migration en échec (SC-PROD-404)"
before="$(ids)"
refused "migration en échec" "$TOOL" deploy "$E"
grep -qF 'ÉCHEC de « flyway migrate »' "$work/out" || fail "échec d'une autre cause que la migration"
grep -qF "à l'étape « migration »" "$work/out" || fail "étape fautive non nommée"
check "aucun conteneur touché" "$(ids)" "$before"
apps_on "$B"
check "services toujours en service" "$(login temoin@exemple.test)" 200

echo "--- retour après un échec : la dernière version qui marchait (SC-PROD-303)"
database="$(container database)"
data="$(volumes)"
"$TOOL" rollback
apps_on "$B"
check "version du dépôt" "$(git rev-parse HEAD)" "$B"

echo "--- retour au SHA précédent"
"$TOOL" rollback
apps_on "$A"
check "version du dépôt" "$(git rev-parse HEAD)" "$A"
check "base non recréée" "$(container database)" "$database"
check "volumes inchangés" "$(volumes)" "$data"
check "données d'après la sauvegarde conservées" "$(login apres@exemple.test)" 200

echo "--- restauration"
"$TOOL" restore "$backup" --oui
check "compte témoin restauré" "$(login temoin@exemple.test)" 200
check "compte postérieur disparu" "$(login apres@exemple.test)" 401
apps_on "$A"

cat var/deploiements.log
check "lignes du journal (réussites)" "$(grep -c ' ok$' var/deploiements.log)" 5
check "lignes du journal (échecs)" "$(grep -c ' echec' var/deploiements.log)" 5
