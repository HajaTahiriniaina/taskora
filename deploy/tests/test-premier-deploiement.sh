#!/bin/bash
# SC-PROD-512, 514, 517 et 523 : tests de deploy/taskora.sh avec de faux docker, curl et df, dans un petit
# dépôt git jetable : ni conteneur, ni réseau, ni secret. Compatible bash 3.2 (macOS).
# Usage : deploy/tests/test-premier-deploiement.sh ; code 0 si tout est vert.
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$(mktemp -d)" || exit 1
trap 'rm -rf "${T:?}"' EXIT
N=0
K=0
ok() { N=$((N + 1)); }
bad() {
  K=$((K + 1))
  echo "ECHEC $1"
}
F="$T/faux"
REPO="$T/depot"
VAR="$REPO/var"
PREFIX=ghcr.io/exemple/taskora

mkdir -p "$T/bin" "$REPO"
cp -R "$ROOT/deploy" "$REPO/deploy"
# La configuration a ses propres tests (test-check-config.sh).
printf '#!/bin/bash\nexit 0\n' > "$REPO/deploy/check-config.sh"
touch "$REPO/docker-compose.images.yml"
printf '/var/\n.env\n' > "$REPO/.gitignore"
git_() { git -C "$REPO" -c user.name=essai -c user.email=essai@exemple.test "$@"; }
git_ init -q
git_ add -A
git_ commit -q -m A
A="$(git_ rev-parse HEAD)"
git_ commit -q --allow-empty -m B
B="$(git_ rev-parse HEAD)"
git_ commit -q --allow-empty -m C
C="$(git_ rev-parse HEAD)"

# ---- fausses commandes : chaque appel est noté avec la version demandée ----
cat > "$T/bin/docker" << 'FIN'
#!/bin/bash
printf '%s docker %s\n' "${TASKORA_SHA:--}" "$*" >> "$FAUX/args"
fails() { [ -f "$FAUX/echec-$1" ]; }
case " $* " in
  " compose version "*) echo 2.30.0 ;;
  " info "*Architecture*) if [ -f "$FAUX/arch" ]; then cat "$FAUX/arch"; else echo x86_64; fi ;;
  " info "*) echo / ;;
  " compose config -q "*) ;;
  " compose config --format json "*) cat "$FAUX/config.json" ;;
  " compose pull "*)
    ! fails images || exit 1
    for name in web identity db-schema; do echo "ghcr.io/exemple/taskora-$name:$TASKORA_SHA"; done >> "$FAUX/images"
    sort -u -o "$FAUX/images" "$FAUX/images" ;;
  *" --attachment.storage-check "*)
    if fails stockage; then echo "Échec : accès refusé"; exit 1; fi
    echo "Le stockage fonctionne." ;;
  *" healthcheck.sh "*) [ -f "$FAUX/base-en-marche" ] ;;
  *" up -d --wait --wait-timeout 300 database "*) touch "$FAUX/base-en-marche" ;;
  *"mariadb-dump"*) [ -f "$FAUX/base-en-marche" ] || exit 1; echo "-- Dump completed on 2026-12-31" ;;
  *" db-schema repair "*) ;;
  *" run --rm "*" db-schema "*) ! fails migration ;;
  *" run --rm "*) ;;
  *" up -d --no-deps --force-recreate web caddy "*) if fails demarrage; then echo "port 443 déjà pris" >&2; exit 1; fi ;;
  *" up -d "*) ;;
  *" ps -q "*) echo identifiant ;;
  " inspect "*) echo running/healthy ;;
  *" taskora-upstream show "*) echo "API_GATEWAY_UPSTREAM=gateway:8080 GATEWAY_LOGIN_LIMIT=on" ;;
  *" taskora-upstream set "*) ;;
  " image ls "*) cat "$FAUX/images" ;;
  " image rm "*) for image; do :; done
    if [ -f "$FAUX/utilisee" ] && [ "$image" = "$(cat "$FAUX/utilisee")" ]; then exit 1; fi
    grep -vxF "$image" "$FAUX/images" > "$FAUX/images.new"; mv "$FAUX/images.new" "$FAUX/images" ;;
  " compose ps "* | " compose logs "*) ;;
  *) echo "faux docker : commande imprévue : $*" >&2; exit 97 ;;
esac
FIN
cat > "$T/bin/curl" << 'FIN'
#!/bin/bash
out=""
while [ "$#" -gt 0 ]; do [ "$1" != -o ] || out="$2"; url="$1"; shift; done
case "$url" in */legal.json) cat "$FAUX/legal.json" > "$out" ;; esac
FIN
cat > "$T/bin/df" << 'FIN'
#!/bin/bash
echo "Filesystem 1024-blocks Used Available Capacity Mounted on"
echo "/dev/x 100000000 5 $(if [ -f "$FAUX/libre" ]; then cat "$FAUX/libre"; else echo 50000000; fi) 50% /"
FIN
if ! command -v flock > /dev/null; then
  printf '#!/bin/bash\nexit 0\n' > "$T/bin/flock"
fi
chmod +x "$T/bin"/*

fresh() { # pilote de stockage
  rm -rf "${F:?}" "${VAR:?}"
  mkdir -p "$F"
  : > "$F/args"
  : > "$F/images"
  echo '{}' > "$F/legal.json"
  git_ checkout -q "$A"
  {
    echo "TASKORA_IMAGE_PREFIX=$PREFIX"
    echo "STORAGE_DRIVER=${1:-s3}"
  } > "$REPO/.env"
  cat > "$F/config.json" << FIN
{"services":{"database":{"restart":"unless-stopped"},"web":{"restart":"unless-stopped","volumes":[{"target":"/usr/share/nginx/html/legal.json","source":"$F/legal.json"}]},"caddy":{"restart":"unless-stopped","environment":{"TASKORA_DOMAIN":"taskora.exemple.test","TASKORA_ACME_EMAIL":"contact@exemple.test"}},"db-init":{"restart":"no"}}}
FIN
}
run() { # arguments de taskora.sh
  O="$(env -i PATH="$T/bin:$PATH" HOME="$T" FAUX="$F" /bin/bash "$REPO/deploy/taskora.sh" "$@" 2>&1)"
  R=$?
}
passes() { if [ "$R" = 0 ]; then ok; else bad "$1 : code $R : $O"; fi; }
fails() { # libellé, texte attendu
  if [ "$R" != 0 ]; then ok; else bad "$1 : accepté : $O"; fi
  says "$1" "$2"
}
says() { case "$O" in *"$2"*) ok ;; *) bad "$1 : « $2 » absent : $O" ;; esac; }
silent() { case "$O" in *"$2"*) bad "$1 : « $2 » affiché : $O" ;; *) ok ;; esac; }
called() { # libellé, motif de ligne (grep)
  if grep -e "$2" "$F/args" > /dev/null; then ok; else bad "$1 : appel « $2 » absent : $(cat "$F/args")"; fi
}
never() { if grep -e "$2" "$F/args" > /dev/null; then bad "$1 : appel « $2 » fait"; else ok; fi; }

# ---- SC-PROD-512 : premier déploiement en échec ----
fresh
run compose ps
fails "rien de lancé" "deploy/taskora.sh deploy"
silent "rien de lancé" rollback
fresh
touch "$F/echec-demarrage"
run deploy "$A"
fails "premier déploiement en échec" "premier déploiement"
silent "premier déploiement en échec : aucun retour possible" "taskora.sh rollback"
says "premier déploiement en échec, journaux" "deploy/taskora.sh compose logs"
: > "$F/args"
run compose ps
passes "compose après un premier déploiement en échec"
called "compose : version en échec" "^$A docker compose ps"
run backup
passes "sauvegarde après un premier déploiement en échec"
if [ -n "$(find "$VAR/sauvegardes" -name "*-$A.sql.gz")" ]; then ok; else bad "sauvegarde non faite"; fi
rm "$F/echec-demarrage"
run deploy "$A"
passes "même version relancée"
if [ "$(cat "$VAR/courant")" = "$A" ] && [ ! -f "$VAR/echec" ]; then ok; else bad "état après la reprise"; fi

# Avec une version en service : retour annoncé, compose garde cette version, la réparation non.
touch "$F/echec-migration"
run deploy "$B"
fails "migration en échec" "deploy/taskora.sh rollback"
: > "$F/args"
run compose logs gateway
passes "compose, version en service"
called "compose : version en service" "^$A docker compose logs"
run compose run --rm --no-deps db-schema repair
passes "réparation"
called "réparation : version en échec" "^$B docker compose run --rm --no-deps db-schema repair"
# Le retour réussit et efface l'échec, mais l'historique Flyway reste à réparer avec les migrations de B.
run rollback
passes "retour"
: > "$F/args"
run compose run --rm --no-deps db-schema repair
called "réparation après le retour" "^$B docker compose run --rm --no-deps db-schema repair"
rm "$F/echec-migration"
run deploy "$B"
passes "déploiement réparé"
: > "$F/args"
run compose run --rm --no-deps db-schema repair
called "plus rien à réparer : version en service" "^$B docker compose run"

# ---- SC-PROD-514 : stockage contrôlé avant tout changement ----
fresh
touch "$F/echec-stockage"
run deploy "$B"
fails "stockage refusé" "S3"
says "stockage refusé : cause" "accès refusé"
says "stockage refusé" "aucun conteneur n'a été modifié"
never "stockage refusé : rien n'est démarré" "compose up"
if [ "$(git_ rev-parse HEAD)" = "$A" ] && [ ! -f "$VAR/echec" ]; then ok; else bad "stockage refusé : dépôt ou état modifié"; fi
fresh
run deploy "$A"
passes "stockage accepté"
called "stockage contrôlé" "^$A docker compose run --rm -T --no-deps attachment --attachment.storage-check"
fresh local
touch "$F/echec-stockage"
run deploy "$A"
passes "fichiers locaux : pas de contrôle S3"

# ---- SC-PROD-517 : processeur, disque, anciennes images ----
fresh
echo aarch64 > "$F/arch"
run deploy "$A"
fails "processeur arm64" "amd64"
never "processeur arm64 : rien n'est tiré" "compose pull"
fresh
echo 3000000 > "$F/libre"
run deploy "$A"
fails "disque trop plein" "Go"
never "disque trop plein : rien n'est tiré" "compose pull"
images() { local sha name; for sha; do for name in web identity db-schema; do echo "$PREFIX-$name:$sha"; done; done; }
fresh
other=0000000000000000000000000000000000000000
{
  images "$A" "$B" "$C" "$other"
  echo "mariadb:11.8"
  echo "$PREFIX-autre:$other"
  echo "$PREFIX-web:latest"
  echo "ghcr.io/exemple/taskora2-web:$other"
  echo "voisin/web:$other"
} > "$F/images"
run deploy "$A"
passes "premier déploiement, images"
run deploy "$C"
passes "second déploiement, images"
if [ "$(sort "$F/images")" = "$({
  images "$A" "$C"
  echo "mariadb:11.8"
  echo "$PREFIX-autre:$other"
  echo "$PREFIX-web:latest"
  echo "ghcr.io/exemple/taskora2-web:$other"
  echo "voisin/web:$other"
} | sort)" ]; then ok; else bad "images gardées : $(cat "$F/images")"; fi
images "$B" >> "$F/images"
touch "$F/echec-images"
run deploy "$A"
fails "tirage en échec" "images"
if [ "$(grep -c ":$B" "$F/images")" = 3 ]; then ok; else bad "images effacées après un échec"; fi
rm "$F/echec-images"
echo "$PREFIX-web:$B" > "$F/utilisee"
run deploy "$C"
passes "une image encore utilisée ne fait pas échouer le déploiement"

# ---- SC-PROD-523 : la base en marche est sauvegardée avant d'être remplacée ----
order() { grep -n -e "$1" "$F/args" | head -n 1 | cut -d : -f 1; }
fresh
touch "$F/base-en-marche"
run deploy "$A"
passes "base en marche"
if [ "$(order mariadb-dump)" -lt "$(order 'up -d --wait')" ]; then ok; else bad "base remplacée avant sa sauvegarde"; fi
if [ "$(find "$VAR/sauvegardes" -name '*.sql.gz' | grep -c .)" = 1 ]; then ok; else bad "une seule sauvegarde attendue"; fi

echo "premier déploiement : $N OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" -gt 0 ]
