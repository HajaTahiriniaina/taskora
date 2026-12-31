#!/bin/bash
# SC-PROD-501 à 512 et 520 : tests de deploy/sauvegarde.sh, deploy/surveillance.sh et de la rotation locale, avec
# de faux docker, curl, df et openssl : ni conteneur, ni réseau, ni secret. Compatible bash 3.2 (macOS).
# Usage : deploy/tests/test-sauvegarde-surveillance.sh ; code 0 si tout est vert.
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
SHA=1111111111111111111111111111111111111111
PING_BACKUP=https://battement.exemple.test/VALEUR-FACTICE-copies
PING_MONITOR=https://battement.exemple.test/VALEUR-FACTICE-surveillance
F="$T/faux"
REPO="$T/depot"
VAR="$REPO/var"

mkdir -p "$T/bin" "$REPO"
cp -R "$ROOT/deploy" "$REPO/deploy"

# ---- fausses commandes : chaque ligne de commande est notée dans $F/args ----
cat > "$T/bin/docker" << 'FIN'
#!/bin/bash
printf 'docker %s\n' "$*" >> "$FAUX/args"
last="${@: -1}"
read_or() { if [ -f "$FAUX/$1" ]; then cat "$FAUX/$1"; else printf '%s\n' "$2"; fi; }
dump() {
  echo "-- MariaDB dump"
  echo "INSERT INTO user VALUES ('temoin');"
  # Assez gros pour dépasser la limite de taille du cas « disque plein ».
  awk 'BEGIN { for (i = 0; i < 4000; i++) print "INSERT INTO card VALUES (0123456789012345678901234567890123456789);" }' || exit 1
  [ -f "$FAUX/dump-tronque" ] || echo "-- Dump completed on 2026-12-31  0:00:00"
}
case " $* " in
  *" restic/restic"*)
    source=""
    while [ "$#" -gt 0 ]; do
      case "$1" in
        *:/donnees:ro) source="${1%:/donnees:ro}" ;;
        *:/secrets:ro) ls -l "${1%:/secrets:ro}" >> "$FAUX/droits" ;;
        restic/restic*) shift; break ;;
      esac
      shift
    done
    while case "${1:-}" in --*) true ;; *) false ;; esac; do shift; done
    code="$(read_or "restic-$1-code" 0)"
    [ "$code" = 0 ] || exit "$code"
    printf '%s\n' "$1" >> "$FAUX/restic"
    case "$1" in
      backup)
        ls -l "$source" >> "$FAUX/droits"
        rm -rf "${FAUX:?}/copie"
        cp -R "$source" "$FAUX/copie" ;;
      dump) cat "$FAUX/copie/${last#/donnees/}" ;;
      snapshots) case " $* " in *" --json "*) 
        if [ -f "$FAUX/copie-sans-fichiers" ]; then echo '[{"short_id":"abcd1234","paths":["/donnees"]}]'
        else echo '[{"short_id":"abcd1234","paths":["/donnees","/fichiers"]}]'; fi ;; *) echo "abcd1234 taskora" ;; esac ;;
    esac ;;
  " compose version "*) echo 2.30.0 ;;
  " compose config --format json "*) cat "$FAUX/config.json" ;;
  " compose ps -aq "*) [ -f "$FAUX/absent-$last" ] || echo "id-$last" ;;
  " compose exec -T database "*)
    [ ! -f "$FAUX/base-arretee" ] || exit 1
    case "$last" in
      *mariadb-dump*) dump ;;
      *outbox_message*) read_or outbox "board 0 0 0" ;;
      *) read_or releve "" ;;
    esac ;;
  " inspect "*) read_or "etat-${last#id-}" "running healthy 0 2020-01-01T00:00:00.123456789Z" ;;
  " volume inspect "*) [ ! -f "$FAUX/volume-absent" ] ;;
  " info "*) echo / ;;
  " run -d "*) touch "$FAUX/mariadb-jetable"; echo identifiant ;;
  " exec "*" healthcheck.sh "*) exit 0 ;;
  " exec -i "*) cat > "$FAUX/charge" ;;
  " exec "*) if [ -f "$FAUX/releve-restaure" ]; then cat "$FAUX/releve-restaure"; else cat "$FAUX/releve"; fi ;;
  " rm -f -v "*) rm -f "$FAUX/mariadb-jetable" ;;
  *) echo "faux docker : commande imprévue : $*" >&2; exit 97 ;;
esac
FIN
cat > "$T/bin/curl" << 'FIN'
#!/bin/bash
printf 'curl %s\n' "$*" >> "$FAUX/args"
code() { if [ -f "$FAUX/$1" ]; then cat "$FAUX/$1"; else echo 0; fi; }
case " $* " in
  *" --config - "*)
    url="$(sed -n 's/^url = "\(.*\)"$/\1/p')"
    data=""
    while [ "$#" -gt 0 ]; do [ "$1" != --data-raw ] || data="$2"; shift; done
    case "$url" in
      https://battement.*)
        printf '%s|%s\n' "$url" "$data" >> "$FAUX/pings"
        [ "$(code ping-code)" = 0 ] || echo "curl: (22) $url" >&2
        exit "$(code ping-code)" ;;
      */uploads/*) exit "$(code fichier-code)" ;;
      *) exit 96 ;;
    esac ;;
  *"/api/health "*) exit "$(code api-code)" ;;
  *) exit "$(code site-code)" ;;
esac
FIN
cat > "$T/bin/df" << 'FIN'
#!/bin/bash
[ ! -f "$FAUX/df-echec" ] || exit 1
echo "Filesystem 1024-blocks Used Available Capacity Mounted on"
echo "/dev/x 100 50 50 $(if [ -f "$FAUX/disque" ]; then cat "$FAUX/disque"; else echo 50; fi)% /"
FIN
cat > "$T/bin/openssl" << 'FIN'
#!/bin/bash
case "$1" in
  s_client) echo CERTIFICAT ;;
  x509) cat > /dev/null; [ ! -f "$FAUX/certificat-expire" ] ;;
esac
FIN
# flock manque sur macOS : même appel système, par perl.
if ! command -v flock > /dev/null; then
  cat > "$T/bin/flock" << 'FIN'
#!/usr/bin/perl
use Fcntl ':flock';
my ($wait, $mode, $fd) = (0, LOCK_EX, undef);
while (defined(my $a = shift @ARGV)) {
  if ($a eq '-w') { $wait = shift @ARGV } elsif ($a eq '-n') { } elsif ($a eq '-s') { $mode = LOCK_SH } else { $fd = $a }
}
open(my $f, ">>&=", $fd) or exit 2;
my $end = time + $wait;
until (flock($f, $mode | LOCK_NB)) { exit 1 if time >= $end; select(undef, undef, undef, 0.1) }
exit 0;
FIN
fi
chmod +x "$T/bin"/*

# ---- état de départ : une version en service, tout configuré, une copie et une vérification récentes ----
fresh() {
  rm -rf "${F:?}" "${VAR:?}"
  mkdir -p "$F" "$VAR/sauvegardes"
  : > "$F/args"
  : > "$F/pings"
  echo "$SHA" > "$VAR/courant"
  date +%s > "$VAR/derniere-copie"
  date +%s > "$VAR/derniere-verification"
  echo '{"services":{"database":{"restart":"unless-stopped","image":"mariadb:factice"},"web":{"restart":"unless-stopped"},"board":{"restart":"unless-stopped"},"db-init":{"restart":"no"}}}' > "$F/config.json"
  printf 'table taskora.card\ntable taskora.user\nlignes taskora.card 40\nlignes taskora.user 2\n' > "$F/releve"
  printf 'MemTotal: 1000 kB\nMemAvailable: 500 kB\n' > "$F/meminfo"
  echo '{"editorName":"Exemple"}' > "$REPO/legal.json"
  {
    echo "TASKORA_DOMAIN=taskora.exemple.test"
    echo "TASKORA_ACME_EMAIL=contact@exemple.test"
    echo "TASKORA_LEGAL_FILE=$REPO/legal.json"
    echo "BACKUP_S3_REPOSITORY=s3:https://stockage.exemple.test/copies/taskora"
    echo "BACKUP_S3_REGION=region-1"
    echo "BACKUP_S3_ACCESS_KEY_ID=VALEUR-FACTICE-identifiant"
    echo "BACKUP_S3_SECRET_ACCESS_KEY=VALEUR-FACTICE-cle"
    echo "BACKUP_PASSWORD=VALEUR-FACTICE-mot-de-passe"
    echo "BACKUP_PING_URL=$PING_BACKUP"
    echo "MONITOR_PING_URL=$PING_MONITOR"
  } > "$REPO/.env"
}
set_var() { # nom valeur
  grep -v "^$1=" "$REPO/.env" > "$T/env.new"
  echo "$1=$2" >> "$T/env.new"
  mv "$T/env.new" "$REPO/.env"
}
run() { # script arguments…
  local script="$1"
  shift
  O="$(env -i PATH="$T/bin:$PATH" HOME="$T" FAUX="$F" TASKORA_LOCK_WAIT=0 TASKORA_MEMINFO="$F/meminfo" \
    /bin/bash "$REPO/deploy/$script" "$@" 2>&1)"
  R=$?
}
secrets_hidden() { # libellé : ni dans la sortie, ni dans une ligne de commande, ni dans un journal
  if grep -r VALEUR-FACTICE "$F/args" "$VAR" > /dev/null; then bad "$1 : secret dans une commande ou un fichier d'état"; else ok; fi
  case "$O" in *VALEUR-FACTICE*) bad "$1 : secret affiché" ;; *) ok ;; esac
}
cleaned() { # libellé : aucun fichier temporaire en clair, aucune base jetable
  if [ -n "$(find "$VAR" -name 'temporaire.*')" ]; then bad "$1 : fichiers temporaires laissés"; else ok; fi
  if [ -f "$F/mariadb-jetable" ]; then bad "$1 : base jetable laissée"; else ok; fi
}
passes() { # libellé
  if [ "$R" = 0 ]; then ok; else bad "$1 : code $R : $O"; fi
  secrets_hidden "$1"
  cleaned "$1"
}
fails() { # libellé, texte attendu
  if [ "$R" != 0 ]; then ok; else bad "$1 : accepté : $O"; fi
  case "$O" in *"$2"*) ok ;; *) bad "$1 : « $2 » absent : $O" ;; esac
  secrets_hidden "$1"
  cleaned "$1"
}
pinged() { # libellé, lignes attendues « url|texte », motif de case
  # shellcheck disable=SC2254 # motif voulu
  case "$(cat "$F/pings")" in $2) ok ;; *) bad "$1 : signal « $(cat "$F/pings") »" ;; esac
}
used() { # libellé, sous-commandes de restic réussies, dans l'ordre
  local seen=""
  [ ! -f "$F/restic" ] || seen="$(tr '\n' ' ' < "$F/restic")"
  if [ "$seen" = "$2" ]; then ok; else bad "$1 : restic « $seen », attendu « $2 »"; fi
}

# ---- SC-PROD-501 : envoi ----
fresh
rm "$VAR/derniere-copie"
run sauvegarde.sh envoyer
passes "envoi"
used "envoi puis nettoyage" "backup unlock forget "
pinged "envoi réussi" "$PING_BACKUP|*"
for file in base.sql legal.json version releve-avant releve-apres; do
  if [ -s "$F/copie/$file" ]; then ok; else bad "envoi : $file absent de la copie"; fi
done
if [ -n "$(find "$F/copie" -name '*env*')" ]; then bad "envoi : .env dans la copie"; else ok; fi
if grep '^-' "$F/droits" | grep -v '^-rw-------' > /dev/null; then bad "envoi : fichier lisible par d'autres"; else ok; fi
if [ -s "$VAR/derniere-copie" ]; then ok; else bad "envoi : date de la copie absente"; fi
grep -- '--keep-last 4 --keep-daily 7 --keep-weekly 4 --keep-monthly 3 --prune' "$F/args" > /dev/null && ok || bad "rétention par défaut"

fresh
set_var BACKUP_KEEP_DAILY 14
run sauvegarde.sh envoyer
passes "rétention réglée"
grep -- '--keep-daily 14 ' "$F/args" > /dev/null && ok || bad "rétention réglée non transmise"

# ---- SC-PROD-502 : un échec n'envoie rien, ne nettoie rien, ne date rien ----
send_fails() { # libellé, texte attendu
  local label="$1"
  echo 1000 > "$VAR/derniere-copie"
  run sauvegarde.sh envoyer
  fails "$label" "$2"
  used "$label" ""
  pinged "$label" "$PING_BACKUP/fail|*"
  if [ "$(cat "$VAR/derniere-copie")" = 1000 ]; then ok; else bad "$label : copie datée"; fi
}
fresh
touch "$F/dump-tronque"
send_fails "dump tronqué" "incomplète"
fresh
touch "$F/base-arretee"
send_fails "base arrêtée" "base"
fresh
echo 12 > "$F/restic-backup-code"
send_fails "mauvais mot de passe" "mot de passe"
fresh
echo 10 > "$F/restic-backup-code"
send_fails "dépôt non initialisé" "initialiser"
fresh
echo 1 > "$F/restic-backup-code"
send_fails "dépôt injoignable" "injoignable"
# Lecture partielle : restic garde une copie incomplète et rend 3.
fresh
echo 3 > "$F/restic-backup-code"
send_fails "copie partielle" "code 3"
# Disque plein : l'écriture du dump est coupée (limite de taille de fichier).
fresh
cat > "$T/bin/plein" << 'FIN'
#!/bin/bash
ulimit -f 64
exec /bin/bash "$@"
FIN
chmod +x "$T/bin/plein"
O="$(env -i PATH="$T/bin:$PATH" HOME="$T" FAUX="$F" TASKORA_LOCK_WAIT=0 "$T/bin/plein" "$REPO/deploy/sauvegarde.sh" envoyer 2>&1)"
R=$?
fails "disque plein" "ÉCHEC"
used "disque plein" ""
pinged "disque plein" "$PING_BACKUP/fail|*"

# Nettoyage du dépôt en échec : la copie est bonne et datée, l'échec est signalé.
fresh
echo 1000 > "$VAR/derniere-copie"
echo 11 > "$F/restic-forget-code"
run sauvegarde.sh envoyer
fails "nettoyage en échec" "nettoyage"
if [ "$(cat "$VAR/derniere-copie")" != 1000 ]; then ok; else bad "nettoyage en échec : copie non datée"; fi

# Verrou commun avec les déploiements.
fresh
(
  exec 9>> "$VAR/operation.lock"
  PATH="$T/bin:$PATH" flock -n 9
  touch "$F/verrou-pris"
  while [ ! -f "$F/verrou-rendu" ]; do sleep 0.1; done
) &
while [ ! -f "$F/verrou-pris" ]; do sleep 0.1; done
run sauvegarde.sh envoyer
fails "verrou pris" "en cours"
used "verrou pris" ""
run taskora.sh backup
fails "verrou pris, taskora.sh" "en cours"
touch "$F/verrou-rendu"
wait
run sauvegarde.sh envoyer
passes "verrou rendu"

# Configuration absente ou incomplète.
for name in BACKUP_S3_REPOSITORY BACKUP_S3_ACCESS_KEY_ID BACKUP_S3_SECRET_ACCESS_KEY BACKUP_PASSWORD; do
  fresh
  set_var "$name" ""
  run sauvegarde.sh envoyer
  fails "$name vide" "$name"
done
fresh
set_var BACKUP_PING_URL ""
run sauvegarde.sh envoyer
passes "sans URL de signal, la copie part quand même"
case "$O" in *BACKUP_PING_URL*) ok ;; *) bad "sans URL de signal : aucun avertissement" ;; esac
fresh
echo 22 > "$F/ping-code"
run sauvegarde.sh envoyer
fails "signal non reçu" "signal"
run sauvegarde.sh inconnue
fails "commande inconnue" "usage"

# ---- SC-PROD-503 : récupération ----
fresh
run sauvegarde.sh envoyer
rm "$VAR/courant" # serveur neuf : rien n'y a été déployé
run sauvegarde.sh recuperer
passes "récupération"
got="$VAR/recuperation-abcd1234"
if [ "$(gzip -dc "$got/base.sql.gz" | tail -n 1 | cut -c1-17)" = "-- Dump completed" ]; then ok; else bad "récupération : base illisible"; fi
if cmp -s "$REPO/legal.json" "$got/legal.json"; then ok; else bad "récupération : legal.json"; fi
case "$O" in *"deploy/taskora.sh deploy $SHA"*) ok ;; *) bad "récupération : version à déployer absente : $O" ;; esac
case "$O" in *"deploy/taskora.sh restore "*) ok ;; *) bad "récupération : commande de restauration absente" ;; esac
if [ -n "$(find "$got" -type f ! -perm 600)" ]; then bad "récupération : droits"; else ok; fi
run sauvegarde.sh recuperer '../x'
fails "identifiant invalide" "identifiant"
rm -rf "${got:?}"
echo "coupé" > "$F/copie/base.sql"
run sauvegarde.sh recuperer
fails "copie tronquée" "incomplète"
if [ -e "$got/base.sql.gz" ]; then bad "copie tronquée laissée comme utilisable"; else ok; fi

# ---- SC-PROD-504 : vérification ----
verified() { # libellé, attendu (oui | non)
  if [ "$(cat "$VAR/derniere-verification")" = 1000 ]; then seen=non; else seen=oui; fi
  if [ "$seen" = "$2" ]; then ok; else bad "$1 : vérification datée : $seen"; fi
}
prepare() {
  fresh
  run sauvegarde.sh envoyer
  : > "$F/pings"
  echo 1000 > "$VAR/derniere-verification"
}
prepare
run sauvegarde.sh verifier
passes "vérification"
verified "vérification" oui
if cmp -s "$F/charge" "$F/copie/base.sql"; then ok; else bad "vérification : base chargée différente"; fi
grep '^docker run -d .*--network none' "$F/args" > /dev/null && ok || bad "vérification : base jetable avec réseau"
if grep '^docker run -d ' "$F/args" | grep -E -- ' (-p|--publish)' > /dev/null; then bad "vérification : port publié"; else ok; fi
# Un succès ne signale rien : il masquerait un envoi en panne.
pinged "vérification réussie" ""
prepare
printf 'table taskora.user\nlignes taskora.user 2\n' > "$F/releve-restaure"
run sauvegarde.sh verifier
fails "table manquante" "tables"
verified "table manquante" non
pinged "table manquante" "$PING_BACKUP/fail|*"
prepare
sed 's/card 40/card 39/' "$F/releve" > "$F/releve-restaure"
run sauvegarde.sh verifier
fails "lignes manquantes" "taskora.card"
verified "lignes manquantes" non
# Une écriture pendant l'envoi : le compte restauré est entre les deux relevés.
prepare
sed 's/card 40/card 42/' "$F/releve" > "$F/copie/releve-apres"
sed 's/card 40/card 41/' "$F/releve" > "$F/releve-restaure"
run sauvegarde.sh verifier
passes "écriture pendant l'envoi"
prepare
echo 1 > "$F/restic-check-code"
run sauvegarde.sh verifier
fails "dépôt abîmé" "injoignable"
verified "dépôt abîmé" non
prepare
set_var BACKUP_CHECK_FILE_URL https://taskora.exemple.test/uploads/VALEUR-FACTICE-fichier
run sauvegarde.sh verifier
passes "fichier joint lisible"
echo 1000 > "$VAR/derniere-verification"
echo 22 > "$F/fichier-code"
run sauvegarde.sh verifier
fails "fichier joint illisible" "fichier joint"
verified "fichier joint illisible" non

# ---- SC-PROD-505 : rotation des sauvegardes locales ----
name_of() { printf '202%s0101T000000Z-%s.sql.gz' "$1" "$SHA"; }
fresh
set_var BACKUP_LOCAL_KEEP 3
set_var BACKUP_LOCAL_MAX_DAYS 36500
for i in 0 1 2 3 4; do echo x > "$VAR/sauvegardes/$(name_of "$i")"; done
echo x > "$VAR/sauvegardes/a-garder.sql.gz"
echo x > "$VAR/sauvegardes/$(name_of 0).part"
name_of 1 > "$VAR/sauvegarde-protegee"
run taskora.sh backup
passes "sauvegarde locale"
kept="$(find "$VAR/sauvegardes" -name "20*-$SHA.sql.gz" | grep -c .)"
if [ "$kept" = 4 ]; then ok; else bad "rotation : $kept fichiers gardés, attendu 3 et le protégé"; fi
for file in a-garder.sql.gz "$(name_of 1)" "$(name_of 4)"; do
  if [ -f "$VAR/sauvegardes/$file" ]; then ok; else bad "rotation : $file effacé"; fi
done
for file in "$(name_of 0)" "$(name_of 0).part" "$(name_of 2)"; do
  if [ -f "$VAR/sauvegardes/$file" ]; then bad "rotation : $file gardé"; else ok; fi
done
# Trop vieilles, mais jamais la dernière ; un envoi hors site applique aussi la règle.
fresh
for i in 0 1; do
  echo x > "$VAR/sauvegardes/$(name_of "$i")"
  touch -t "202${i}01010000" "$VAR/sauvegardes/$(name_of "$i")"
done
run sauvegarde.sh envoyer
passes "rotation par âge"
if [ "$(ls "$VAR/sauvegardes")" = "$(name_of 1)" ]; then ok; else bad "rotation par âge : $(ls "$VAR/sauvegardes")"; fi
fresh
touch "$F/dump-tronque"
echo x > "$VAR/sauvegardes/$(name_of 1)"
run taskora.sh backup
fails "sauvegarde locale tronquée" "incomplète"
if [ "$(ls "$VAR/sauvegardes")" = "$(name_of 1)" ]; then ok; else bad "sauvegarde tronquée laissée : $(ls "$VAR/sauvegardes")"; fi

# ---- SC-PROD-506 à 508 : surveillance ----
alerts() { # libellé, texte attendu
  run surveillance.sh
  fails "$1" "$2"
  pinged "$1" "$PING_MONITOR/fail|*$2*"
}
quiet() { # libellé
  run surveillance.sh
  passes "$1"
  pinged "$1" "$PING_MONITOR|*"
  case "$(cat "$F/pings")" in */fail*) bad "$1 : alerte" ;; *) ok ;; esac
}
fresh
quiet "tout va bien"
case "$(cat "$F/pings" "$F/args")" in *"/fail"*) bad "alerte sans problème" ;; *) ok ;; esac
if grep '|.*exemple' "$F/pings" > /dev/null; then bad "adresse du site dans le signal"; else ok; fi
fresh
touch "$F/absent-board"
alerts "conteneur absent" "board"
fresh
echo "exited healthy 0 2020-01-01T00:00:00Z" > "$F/etat-web"
alerts "conteneur arrêté" "web"
fresh
echo "running unhealthy 0 2020-01-01T00:00:00Z" > "$F/etat-board"
alerts "conteneur malade" "board"
fresh
echo "running starting 0 $(date -u +%Y-%m-%dT%H:%M:%S.5Z)" > "$F/etat-board"
quiet "conteneur qui vient de démarrer"
fresh
echo "running starting 0 2020-01-01T00:00:00Z" > "$F/etat-board"
alerts "démarrage sans fin" "board"
fresh
echo "running healthy 5 2020-01-01T00:00:00Z" > "$F/etat-board"
quiet "anciens redémarrages"
echo "running healthy 8 2020-01-01T00:00:00Z" > "$F/etat-board"
: > "$F/pings"
alerts "redémarrages en boucle" "board"
fresh
echo 81 > "$F/disque"
alerts "disque" "81 %"
set_var MONITOR_DISK_PERCENT 90
: > "$F/pings"
quiet "seuil de disque réglé"
fresh
touch "$F/df-echec"
alerts "disque illisible" "disque"
fresh
printf 'MemTotal: 1000 kB\nMemAvailable: 50 kB\n' > "$F/meminfo"
alerts "mémoire" "95 %"
fresh
rm "$F/meminfo"
alerts "mémoire illisible" "mémoire"
fresh
echo 7 > "$F/site-code"
alerts "site muet" "site"
fresh
echo 22 > "$F/api-code"
alerts "API muette" "API"
fresh
touch "$F/certificat-expire"
alerts "certificat" "certificat"
fresh
echo $(($(date +%s) - 14 * 3600)) > "$VAR/derniere-copie"
alerts "copie trop ancienne" "copie hors site"
fresh
rm "$VAR/derniere-copie"
alerts "aucune copie" "copie hors site"
fresh
echo $(($(date +%s) - 36 * 86400)) > "$VAR/derniere-verification"
alerts "vérification trop ancienne" "vérification"
fresh
echo "board 1 1 0" > "$F/outbox"
alerts "message en échec récent" "outbox"
fresh
echo "board 0 0 2" > "$F/outbox"
alerts "message bloqué" "outbox"
# Un ancien échec ne tient pas l'alerte allumée : il masquerait une panne suivante.
fresh
echo "board 0 3 0" > "$F/outbox"
quiet "ancien message en échec"
pinged "ancien message en échec, rappelé" "*outbox*"
fresh
: > "$F/outbox"
alerts "outbox illisible" "outbox"
# Sauvegardes non configurées : rappel, sans masquer les pannes.
fresh
set_var BACKUP_S3_REPOSITORY ""
rm "$VAR/derniere-copie" "$VAR/derniere-verification"
quiet "sauvegardes non configurées"
pinged "sauvegardes non configurées, rappelées" "*AUCUNE sauvegarde*"

# Déploiement en cours : conteneurs et site ne sont pas jugés, le disque si.
fresh
echo "exited healthy 0 2020-01-01T00:00:00Z" > "$F/etat-web"
echo deploy > "$VAR/operation"
(
  exec 9>> "$VAR/operation.lock"
  PATH="$T/bin:$PATH" flock -n 9
  touch "$F/verrou-pris"
  while [ ! -f "$F/verrou-rendu" ]; do sleep 0.1; done
) &
while [ ! -f "$F/verrou-pris" ]; do sleep 0.1; done
quiet "opération en cours"
touch -t 202001010000 "$VAR/operation"
: > "$F/pings"
alerts "opération sans fin" "web"
touch "$F/verrou-rendu"
wait

# URL du signal : absente, invalide ou muette.
fresh
set_var MONITOR_PING_URL ""
run surveillance.sh
fails "URL absente" "MONITOR_PING_URL"
run surveillance.sh --sans-envoi
passes "contrôle à la main sans URL"
pinged "contrôle à la main" ""
fresh
set_var MONITOR_PING_URL 'http://battement.exemple.test/VALEUR-FACTICE'
run surveillance.sh
fails "URL sans TLS" "MONITOR_PING_URL"
fresh
echo 22 > "$F/ping-code"
run surveillance.sh
fails "signal non reçu" "signal"
fresh
rm "$VAR/courant"
run surveillance.sh
fails "rien de déployé" "aucun déploiement"
pinged "rien de déployé" "$PING_MONITOR/fail|*"

# ---- SC-PROD-512 : premier déploiement non abouti ----
fresh
rm "$VAR/courant"
echo "$SHA" > "$VAR/echec"
alerts "premier déploiement non abouti" "premier déploiement"
run sauvegarde.sh envoyer
passes "copie pendant un premier déploiement non abouti"
if [ "$(cat "$F/copie/version")" = "$SHA" ]; then ok; else bad "version de la copie"; fi

# ---- SC-PROD-520 : fichiers joints sur le disque du serveur ----
local_files() {
  fresh
  set_var STORAGE_DRIVER local
  jq '.volumes.uploads.name = "essai_uploads"' "$F/config.json" > "$F/c" && mv "$F/c" "$F/config.json"
}
fresh
run sauvegarde.sh envoyer
if grep /fichiers "$F/args" > /dev/null; then bad "S3 : volume local copié"; else ok; fi
run sauvegarde.sh restaurer-fichiers
fails "S3 : rien à rétablir depuis les copies" "S3"
local_files
run sauvegarde.sh envoyer
passes "envoi avec les fichiers locaux"
grep -e '-v essai_uploads:/fichiers:ro .* backup .*/donnees /fichiers$' "$F/args" > /dev/null && ok || bad "volume des fichiers absent de la copie"
run sauvegarde.sh recuperer
passes "récupération avec fichiers"
case "$O" in *"deploy/sauvegarde.sh restaurer-fichiers abcd1234"*) ok ;; *) bad "commande des fichiers non annoncée : $O" ;; esac
run sauvegarde.sh verifier
passes "vérification avec fichiers"
run sauvegarde.sh restaurer-fichiers
passes "fichiers rétablis"
grep -e '-v essai_uploads:/fichiers .* restore abcd1234:/fichiers --target /fichiers' "$F/args" > /dev/null && ok || bad "rétablissement des fichiers"
touch "$F/copie-sans-fichiers"
run sauvegarde.sh restaurer-fichiers
fails "copie sans fichiers" "ne contient pas"
echo 1000 > "$VAR/derniere-verification"
run sauvegarde.sh verifier
fails "vérification d'une copie sans fichiers" "ne contient pas"
verified "copie sans fichiers" non
touch "$F/volume-absent"
run sauvegarde.sh envoyer
fails "volume absent" "volume"

echo "sauvegarde et surveillance : $N OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" -gt 0 ]
