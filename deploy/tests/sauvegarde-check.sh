#!/usr/bin/env bash
# SC-PROD-501 à 509 sur la pile de production JETABLE déjà démarrée (CI seulement), avec un stockage S3
# compatible jetable (droits de deploy/s3/ appliqués, versions gardées) et un récepteur de signaux local :
# envoi, altération, récupération, restauration, vérification, perte totale du serveur, alerte puis retour à
# la normale, unités systemd réellement lancées. Lancé depuis la racine du dépôt, avec son .env jetable,
# auquel il ajoute la configuration des copies puis qu'il remet en état ; laisse la pile démarrée.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "sauvegarde-check.sh : réservé à la CI" >&2; exit 1; }
PROJECT="$(sed -n 's/^COMPOSE_PROJECT_NAME=//p' .env)"
[ -n "$PROJECT" ] && [ "$PROJECT" != taskora ] || { echo "projet jetable exigé" >&2; exit 1; }
DOMAIN=taskora.exemple.test
S3_IMAGE=versity/versitygw:v1.12.0@sha256:6c597c8e9f7aa4ea25ebc1c414349949d1b385a08eac84705e1ec2a876bb8158
# Passerelle du réseau Docker par défaut : joignable depuis le conteneur restic comme depuis le runner.
GATEWAY="$(docker network inspect bridge -f '{{(index .IPAM.Config 0).Gateway}}')"
S3="http://$GATEWAY:7070"
BUCKET=copies
BACKUP=deploy/sauvegarde.sh
MONITOR=deploy/surveillance.sh
work="$(mktemp -d)"
receiver=""
finish() {
  [ -z "$receiver" ] || kill "$receiver" 2> /dev/null || true
  docker rm -f -v ci-stockage > /dev/null 2>&1 || true
  [ ! -f "$work/env" ] || cat "$work/env" > .env
  rm -rf "${work:?}"
}
trap finish EXIT

fail() {
  echo "::error::$1"
  exit 1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else fail "$1 : « $2 », attendu « $3 »"; fi
}
refused() { # libellé, texte attendu, commande…
  local label="$1" text="$2" code=0
  shift 2
  "$@" > "$work/out" 2>&1 || code=$?
  cat "$work/out"
  [ "$code" -ne 0 ] || fail "$label : accepté"
  grep -F -- "$text" "$work/out" > /dev/null || fail "$label : « $text » absent"
  echo "OK : $label"
}
host() { curl -sk --max-time 20 --resolve "$DOMAIN:443:127.0.0.1" "$@"; }
password="$(openssl rand -hex 16)"
echo "::add-mask::$password"
account() { # register | login, e-mail
  host -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' \
    -d "{\"email\":\"$2\",\"name\":\"Essai\",\"password\":\"$password\"}" "https://$DOMAIN/api/auth/$1"
}
signals() { cat "$work/signaux"; }
last_signal() { tail -n 1 "$work/signaux" | cut -d ' ' -f 1; }
admin() { # commande aws avec la clé d'administration du stockage jetable
  AWS_ACCESS_KEY_ID=administrateur AWS_SECRET_ACCESS_KEY="$admin_key" AWS_DEFAULT_REGION=us-east-1 \
    aws --endpoint-url "$S3" "$@"
}
as_server() { # commande aws avec la clé de sauvegarde
  AWS_ACCESS_KEY_ID=serveur AWS_SECRET_ACCESS_KEY="$server_key" AWS_DEFAULT_REGION=us-east-1 \
    aws --endpoint-url "$S3" "$@"
}

echo "--- stockage jetable, versions gardées, droits minimaux (SC-PROD-509)"
admin_key="$(openssl rand -hex 20)"
server_key="$(openssl rand -hex 20)"
repository_password="$(openssl rand -hex 32)"
for value in "$admin_key" "$server_key" "$repository_password"; do echo "::add-mask::$value"; done
docker run -d --name ci-stockage -p "$GATEWAY:7070:7070" -v /donnees -v /versions -v /comptes \
  -e ROOT_ACCESS_KEY=administrateur -e ROOT_SECRET_KEY="$admin_key" "$S3_IMAGE" \
  --port :7070 --iam-dir /comptes posix --versioning-dir /versions /donnees > /dev/null
for try in $(seq 1 30); do
  if admin s3api list-buckets > /dev/null 2>&1; then break; fi
  [ "$try" != 30 ] || { docker logs ci-stockage; fail "stockage jetable muet"; }
  sleep 1
done
docker exec -e ADMIN_ACCESS_KEY=administrateur -e ADMIN_SECRET_KEY="$admin_key" ci-stockage \
  versitygw admin --endpoint-url http://127.0.0.1:7070 create-user -a serveur -s "$server_key" -r user
admin s3api create-bucket --bucket "$BUCKET" > /dev/null
admin s3api put-bucket-versioning --bucket "$BUCKET" --versioning-configuration Status=Enabled
# Mêmes droits que la politique livrée, posés ici sur le bucket pour le compte « serveur ».
sed "s/BUCKET/$BUCKET/g" deploy/s3/droits-sauvegardes.json \
  | jq '.Statement[].Principal = {AWS: "serveur"}' > "$work/droits.json"
admin s3api put-bucket-policy --bucket "$BUCKET" --policy "file://$work/droits.json"

echo "--- récepteur de signaux"
: > "$work/signaux"
cat > "$work/recepteur.py" << 'FIN'
import http.server, sys
class Recepteur(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        corps = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        with open(sys.argv[1], "a") as f:
            f.write(self.path + " " + corps.replace("\n", " ") + "\n")
        self.send_response(200)
        self.end_headers()
    def log_message(self, *a):
        pass
http.server.HTTPServer(("127.0.0.1", 8099), Recepteur).serve_forever()
FIN
python3 -I "$work/recepteur.py" "$work/signaux" &
receiver=$!

cp .env "$work/env"
configure() {
  cat "$work/env" > .env
  {
    echo
    echo "BACKUP_S3_REPOSITORY=s3:$S3/$BUCKET/taskora"
    echo "BACKUP_S3_REGION=us-east-1"
    echo "BACKUP_S3_ACCESS_KEY_ID=serveur"
    echo "BACKUP_S3_SECRET_ACCESS_KEY=$server_key"
    echo "BACKUP_PASSWORD=$repository_password"
    echo "BACKUP_PING_URL=http://127.0.0.1:8099/copies-secret"
    echo "MONITOR_PING_URL=http://127.0.0.1:8099/surveillance-secret"
    # Le disque et la mémoire du runner ne sont pas l'objet de l'essai.
    echo "MONITOR_DISK_PERCENT=99"
    echo "MONITOR_MEMORY_PERCENT=99"
  } >> .env
}
configure
deploy/check-config.sh .env

echo "--- envoi (SC-PROD-501 et 502)"
refused "envoi avant initialisation" "initialiser" "$BACKUP" envoyer
check "échec signalé" "$(last_signal)" /copies-secret/fail
"$BACKUP" initialiser
check "compte témoin" "$(account register perte@exemple.test)" 201
# Fichiers sur le disque du serveur (SC-PROD-520) : une pièce jointe, à retrouver après la perte.
session="$(host -H 'Content-Type: application/json' -d "{\"email\":\"perte@exemple.test\",\"password\":\"$password\"}" \
  "https://$DOMAIN/api/auth/login" | jq -r '.token // empty')"
[ -n "$session" ] || fail "pas de session"
echo "::add-mask::$session"
as_user() { host -f -H "Authorization: Bearer $session" "$@"; }
as_json() { as_user -H 'Content-Type: application/json' -d "$1" "https://$DOMAIN$2" | jq -er .id; }
board="$(as_json '{"title":"Fichiers"}' /api/boards)"
list="$(as_json '{"title":"Liste"}' "/api/boards/$board/lists")"
card="$(as_json '{"title":"Carte"}' "/api/lists/$list/cards")"
head -c 300000 /dev/urandom > "$work/piece.bin"
piece="$(as_user -F "file=@$work/piece.bin" "https://$DOMAIN/api/cards/$card/attachments" | jq -er .id)"
same_piece() { # jeton de session ; après une reprise, les clés de session sont neuves
  host -f -H "Authorization: Bearer $1" "https://$DOMAIN/api/attachments/$piece/content" | cmp -s - "$work/piece.bin" && echo oui || echo non
}
check "pièce jointe lisible" "$(same_piece "$session")" oui
time "$BACKUP" envoyer 2>&1 | tee "$work/envoi"
check "succès signalé" "$(last_signal)" /copies-secret
"$BACKUP" lister | tee "$work/liste"
grep -F "$(cat var/courant)" "$work/liste" > /dev/null || fail "version déployée absente de la liste"
good_env="$(cat .env)"
sed -i 's/^BACKUP_PASSWORD=.*/BACKUP_PASSWORD=mauvais-mot-de-passe-0123456789abcdef/' .env
refused "mauvais mot de passe du dépôt" "mot de passe" "$BACKUP" envoyer
printf '%s\n' "$good_env" > .env
sed -i 's/^BACKUP_S3_SECRET_ACCESS_KEY=.*/BACKUP_S3_SECRET_ACCESS_KEY=mauvaise-cle/' .env
refused "mauvaise clé du stockage" "ÉCHEC" timeout 40 "$BACKUP" lister
printf '%s\n' "$good_env" > .env
[ -z "$(find var -name 'temporaire.*')" ] || fail "fichiers temporaires laissés"

echo "--- le stockage ne contient que du chiffré ; la clé du serveur ne détruit pas l'historique"
admin s3 cp --recursive --quiet "s3://$BUCKET/" "$work/depot/"
[ -n "$(find "$work/depot" -type f)" ] || fail "dépôt vide"
if grep -r -a -F -e perte@exemple.test -e 'CREATE TABLE' "$work/depot" > /dev/null; then fail "donnée en clair dans le dépôt"; fi
key="$(admin s3api list-objects-v2 --bucket "$BUCKET" --prefix taskora/snapshots/ --query 'Contents[0].Key' --output text)"
version="$(admin s3api list-object-versions --bucket "$BUCKET" --prefix "$key" --query 'Versions[0].VersionId' --output text)"
refused "suppression définitive avec la clé du serveur" AccessDenied \
  as_server s3api delete-object --bucket "$BUCKET" --key "$key" --version-id "$version"

echo "--- vérification (SC-PROD-504)"
time "$BACKUP" verifier
[ -s var/derniere-verification ] || fail "vérification non datée"
[ -z "$(docker ps -aq --filter name=taskora-verification)" ] || fail "base jetable laissée"

echo "--- altération, récupération, restauration (SC-PROD-503)"
check "compte créé après la copie" "$(account register intrus@exemple.test)" 201
# shellcheck disable=SC2016 # développée dans le conteneur
deploy/taskora.sh compose exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -e "
  UPDATE identity.user_account SET email = \"altere@exemple.test\" WHERE email = \"perte@exemple.test\""'
check "compte témoin altéré" "$(account login perte@exemple.test)" 401
"$BACKUP" recuperer | tee "$work/recuperation"
base="$(find var -path '*/recuperation-*/base.sql.gz')"
check "droits du fichier récupéré" "$(stat -c '%a' "$base")" 600
deploy/taskora.sh restore "$base" --oui
check "compte témoin retrouvé" "$(account login perte@exemple.test)" 200
check "compte postérieur disparu" "$(account login intrus@exemple.test)" 401

echo "--- perte totale du serveur (SC-PROD-509) : conteneurs, volumes, var/ et legal.json"
sha="$(cat var/courant)"
"$BACKUP" envoyer
cp legal.json "$work/legal.json"
TASKORA_SHA="$sha" docker compose down -v --remove-orphans
rm -rf var legal.json
start=$SECONDS
"$BACKUP" recuperer | tee "$work/recuperation"
grep -F "deploy/taskora.sh deploy $sha" "$work/recuperation" > /dev/null || fail "version à déployer non annoncée"
base="$(find var -path '*/recuperation-*/base.sql.gz')"
install -m 644 "$(dirname "$base")/legal.json" legal.json
cmp legal.json "$work/legal.json" || fail "legal.json récupéré différent"
deploy/taskora.sh deploy "$sha"
check "serveur neuf : compte inconnu" "$(account login perte@exemple.test)" 401
deploy/taskora.sh restore "$base" --oui
check "compte témoin après perte totale" "$(account login perte@exemple.test)" 200
session="$(host -H 'Content-Type: application/json' -d "{\"email\":\"perte@exemple.test\",\"password\":\"$password\"}" \
  "https://$DOMAIN/api/auth/login" | jq -r '.token // empty')"
echo "::add-mask::$session"
check "pièce jointe absente du serveur neuf" "$(same_piece "$session")" non
grep -F "deploy/sauvegarde.sh restaurer-fichiers" "$work/recuperation" > /dev/null || fail "commande des fichiers non annoncée"
"$BACKUP" restaurer-fichiers
check "pièce jointe après perte totale (SC-PROD-520)" "$(same_piece "$session")" oui
check "envoi après la reprise" "$(as_user -o /dev/null -w '%{http_code}' -F "file=@$work/piece.bin" "https://$DOMAIN/api/cards/$card/attachments")" 201
echo "Reprise (images locales, base minuscule) : $((SECONDS - start)) s"

echo "--- surveillance : alerte, puis retour à la normale (SC-PROD-506 et 507)"
refused "aucune copie depuis la reprise" "copie hors site" "$MONITOR"
"$BACKUP" envoyer
"$BACKUP" verifier
"$MONITOR"
check "tout va bien" "$(last_signal)" /surveillance-secret
deploy/taskora.sh compose stop notification
refused "service arrêté" notification "$MONITOR"
check "alerte envoyée" "$(last_signal)" /surveillance-secret/fail
deploy/taskora.sh compose up -d --wait notification
"$MONITOR"
check "retour à la normale" "$(last_signal)" /surveillance-secret

echo "--- unités systemd (SC-PROD-508)"
sudo deploy/systemd/installer.sh
systemctl list-timers --all 'taskora-*' --no-pager
for unit in sauvegarde surveillance verification; do
  check "minuterie $unit" "$(systemctl is-active "taskora-$unit.timer")" active
  sudo systemctl start "taskora-$unit.service" || { sudo journalctl -u "taskora-$unit" --no-pager; fail "service $unit"; }
done
check "surveillance par systemd" "$(last_signal)" /surveillance-secret
sudo journalctl -u 'taskora-*' --no-pager | tee "$work/journal" > /dev/null
grep -F 'surveillance' "$work/journal" > /dev/null || fail "journal vide"
sudo deploy/systemd/installer.sh --retirer
if systemctl is-active --quiet taskora-surveillance.timer; then fail "minuterie non retirée"; fi

echo "--- aucun secret ni donnée personnelle dans les signaux et les journaux"
signals
cat var/*.log "$work/journal" "$work/envoi" "$work/recuperation" > "$work/tout"
for value in "$server_key" "$repository_password" copies-secret surveillance-secret @exemple.test; do
  if grep -F -- "$value" "$work/tout" > /dev/null; then fail "secret ou adresse dans un journal"; fi
done
if cut -d ' ' -f 2- "$work/signaux" | grep -F -e "$DOMAIN" -e secret -e '@' > /dev/null; then fail "signal trop bavard"; fi

echo "--- fichiers joints : retour d'un fichier supprimé (docs/production.md)"
admin s3api create-bucket --bucket fichiers > /dev/null
admin s3api put-bucket-versioning --bucket fichiers --versioning-configuration Status=Enabled
echo contenu > "$work/fichier"
before="$(date -u -d '-1 minute' +%Y-%m-%dT%H:%M:%S)"
for name in 2026/12/a.txt 2026/12/b.txt; do
  admin s3api put-object --bucket fichiers --key "$name" --body "$work/fichier" > /dev/null
  admin s3api delete-object --bucket fichiers --key "$name" > /dev/null
done
AWS_ACCESS_KEY_ID=administrateur AWS_SECRET_ACCESS_KEY="$admin_key" AWS_DEFAULT_REGION=us-east-1 \
  AWS_ENDPOINT_URL="$S3" deploy/s3/retablir.sh fichiers "$before" --oui
check "fichiers rétablis" "$(admin s3api list-objects-v2 --bucket fichiers --query 'length(Contents)' --output text)" 2
