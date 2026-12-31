#!/bin/bash
# SC-PROD-201, 304, 510 et 515 : tests de deploy/check-config.sh. Sans Docker ni secret : fichiers
# synthétiques dans un dossier temporaire. Compatible bash 3.2 (macOS).
# Usage : deploy/tests/test-check-config.sh ; code 0 si tout est vert.
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CHECK="$ROOT/deploy/check-config.sh"
T="$(mktemp -d)" || exit 1
trap 'rm -rf "${T:?}"' EXIT
N=0
K=0
ok() { N=$((N + 1)); }
bad() {
  K=$((K + 1))
  echo "ECHEC $1"
}

SECRETS="DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD
NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD JWT_PASSPHRASE INTERNAL_SECRET_IDENTITY_TO_BOARD
INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD
INTERNAL_SECRET_IMPORT_TO_ATTACHMENT SIGNUP_INVITE_SECRET ATTACHMENT_AWS_SECRET_ACCESS_KEY"

# Valeur factice, distincte par variable et reconnaissable dans une sortie.
value() { printf 'VALEUR-FACTICE-%s-0123456789abcdef0123456789' "$1"; }

legal() { # fichier
  printf '%s\n' '{"editorName":"Exemple","editorAddress":"1 rue Exemple","contactEmail":"contact@exemple.test",' \
    '"publicationDirector":"Exemple","hostName":"Exemple","hostAddress":"2 rue Exemple","hostContact":"contact@exemple.test",' \
    '"logRetention":"Exemple","backupRetention":"Exemple","legalBasis":"Exemple","supervisoryAuthority":"Exemple",' \
    '"dataCountry":"Exemple","requestDelay":"Exemple"}' > "$1"
}

# Configuration complète et valide.
fresh() {
  local name
  legal "$T/legal.json"
  {
    echo "# commentaire"
    echo "COMPOSE_FILE=docker-compose.yml:docker-compose.attachment-s3.yml:docker-compose.import-egress.yml:docker-compose.notification-egress.yml:docker-compose.prod.yml:docker-compose.images.yml"
    echo "TASKORA_IMAGE_PREFIX=ghcr.io/exemple/taskora"
    echo "COMPOSE_PROFILES=identity,board,attachment,notification,import,gateway"
    echo "TASKORA_DOMAIN=taskora.exemple.test"
    echo "TASKORA_PUBLIC_URL=https://taskora.exemple.test"
    echo "TASKORA_ACME_EMAIL=contact@exemple.test"
    # Adresses fictives de ces tests, refusées sans cela (SC-PROD-515).
    echo "TASKORA_DOMAINE_FICTIF=oui"
    echo "TASKORA_REGISTRATION=invitation"
    echo "TASKORA_INVITERS="
    echo "TASKORA_LEGAL_FILE=$T/legal.json"
    echo "STORAGE_DRIVER=s3"
    echo "AWS_S3_BUCKET=exemple"
    echo "AWS_S3_REGION=eu-west-3"
    echo "ATTACHMENT_AWS_ACCESS_KEY_ID=identifiant-factice"
    echo "TASKORA_STORAGE_ORIGIN=https://exemple.s3.eu-west-3.amazonaws.com"
    echo "NOTIFICATION_INTERNAL_URL=http://web:8088"
    echo "STORAGE_INTERNAL_URL=http://web:8088"
    for name in $SECRETS; do echo "$name=$(value "$name")"; done
  } > "$T/env"
}

set_var() { # nom valeur ; remplace ou ajoute
  grep -v "^$1=" "$T/env" > "$T/env.new"
  echo "$1=$2" >> "$T/env.new"
  mv "$T/env.new" "$T/env"
}
unset_var() {
  grep -v "^$1=" "$T/env" > "$T/env.new"
  mv "$T/env.new" "$T/env"
}

run() { # [VAR=valeur ...] : environnement vidé, comme un shell de serveur propre
  O="$(env -i PATH="$PATH" "$@" /bin/bash "$CHECK" "$T/env" 2>&1)"
  R=$?
}

no_value() { # libellé
  case "$O" in
    *VALEUR-FACTICE*) bad "$1 : une valeur secrète est affichée" ;;
    *) ok ;;
  esac
}
passes() { # libellé
  if [ "$R" = 0 ]; then ok; else bad "$1 : refusé (code $R) : $O"; fi
  no_value "$1"
}
refuses() { # libellé, texte attendu (nom de la variable ou du champ)
  if [ "$R" = 1 ]; then ok; else bad "$1 : code $R, attendu 1 : $O"; fi
  case "$O" in *"$2"*) ok ;; *) bad "$1 : « $2 » non nommé : $O" ;; esac
  no_value "$1"
}

fresh
run
passes "configuration complète"

fresh
set_var STORAGE_DRIVER local
set_var COMPOSE_FILE docker-compose.yml:docker-compose.attachment-local.yml:docker-compose.prod.yml:docker-compose.prod.attachment-local.yml:docker-compose.images.yml
unset_var ATTACHMENT_AWS_SECRET_ACCESS_KEY
run
passes "stockage local"

# SC-PROD-201 : chaque secret absent, vide ou « change_me ».
for name in $SECRETS; do
  fresh
  unset_var "$name"
  run
  refuses "$name absent" "$name"
  fresh
  set_var "$name" ""
  run
  refuses "$name vide" "$name"
  fresh
  set_var "$name" "change_me_$(value "$name")"
  run
  refuses "$name change_me" "$name"
done

# Le modèle livré, tel quel, est refusé.
if [ -f "$ROOT/.env.production.example" ]; then
  O="$(env -i PATH="$PATH" /bin/bash "$CHECK" "$ROOT/.env.production.example" 2>&1)"
  R=$?
  refuses "modèle .env.production.example" DB_PASSWORD
  refuses "modèle .env.production.example" SIGNUP_INVITE_SECRET
else
  bad "modèle .env.production.example absent"
fi

# L'environnement du shell prime sur le fichier, comme pour docker compose.
fresh
run DB_PASSWORD=change_me
refuses "environnement prioritaire" DB_PASSWORD

# Secrets distincts : les deux noms sont donnés.
fresh
set_var INTERNAL_SECRET_IMPORT_TO_BOARD "$(value INTERNAL_SECRET_BOARD_TO_ATTACHMENT)"
run
refuses "secrets identiques (1)" INTERNAL_SECRET_IMPORT_TO_BOARD
refuses "secrets identiques (2)" INTERNAL_SECRET_BOARD_TO_ATTACHMENT

fresh
set_var SIGNUP_INVITE_SECRET court
run
refuses "secret d'invitation court" SIGNUP_INVITE_SECRET
fresh
set_var INTERNAL_SECRET_BOARD_TO_NOTIFICATION court
run
refuses "secret interne court" INTERNAL_SECRET_BOARD_TO_NOTIFICATION
# compose interpolerait « $ » : la valeur reçue ne serait pas celle contrôlée.
fresh
set_var DB_PASSWORD 'VALEUR-FACTICE-$HOME'
run
refuses "secret avec dollar" DB_PASSWORD
fresh
set_var DB_PASSWORD "\"$(value DB_PASSWORD)\""
run
passes "secret entre guillemets"

# Inscription.
fresh
unset_var TASKORA_REGISTRATION
run
passes "inscription absente (invitation)"
fresh
set_var TASKORA_REGISTRATION ouverte
run
refuses "inscription inconnue" TASKORA_REGISTRATION
fresh
set_var TASKORA_REGISTRATION public
run
refuses "inscription publique sans accord explicite" TASKORA_PUBLIC_REGISTRATION_ACCEPTED
set_var TASKORA_PUBLIC_REGISTRATION_ACCEPTED oui
run
passes "inscription publique avec accord"

# Adresse publique.
for url in "" http://taskora.exemple.test https://taskora.exemple.test/ https://autre.exemple.test; do
  fresh
  set_var TASKORA_PUBLIC_URL "$url"
  run
  refuses "adresse publique « $url »" TASKORA_PUBLIC_URL
done
for name in TASKORA_DOMAIN TASKORA_ACME_EMAIL TASKORA_LEGAL_FILE AWS_S3_BUCKET AWS_S3_REGION \
  ATTACHMENT_AWS_ACCESS_KEY_ID TASKORA_STORAGE_ORIGIN NOTIFICATION_INTERNAL_URL STORAGE_INTERNAL_URL; do
  fresh
  unset_var "$name"
  run
  refuses "$name absent" "$name"
done
fresh
set_var TASKORA_STORAGE_ORIGIN "https://exemple.test; script-src *"
run
refuses "origine de stockage injectée dans la CSP" TASKORA_STORAGE_ORIGIN

# SC-PROD-515 : adresse fictive, IP ou autorité locale refusées en production.
for domain in taskora.exemple.test www.example.com serveur.local 203.0.113.7; do
  fresh
  unset_var TASKORA_DOMAINE_FICTIF
  set_var TASKORA_ACME_EMAIL moi@monsite.fr
  set_var TASKORA_DOMAIN "$domain"
  set_var TASKORA_PUBLIC_URL "https://$domain"
  run
  refuses "adresse $domain" TASKORA_DOMAIN
done
fresh
set_var TASKORA_DOMAIN 203.0.113.7
set_var TASKORA_PUBLIC_URL https://203.0.113.7
run
refuses "adresse IP, même en essai" "adresse IP"
for email in contact@exemple.test internal; do
  fresh
  unset_var TASKORA_DOMAINE_FICTIF
  set_var TASKORA_DOMAIN essai.duckdns.org
  set_var TASKORA_PUBLIC_URL https://essai.duckdns.org
  set_var TASKORA_ACME_EMAIL "$email"
  run
  refuses "certificat, $email" TASKORA_ACME_EMAIL
done
for domain in essai.duckdns.org vps-1234.hebergeur.net; do
  fresh
  unset_var TASKORA_DOMAINE_FICTIF
  set_var TASKORA_DOMAIN "$domain"
  set_var TASKORA_PUBLIC_URL "https://$domain"
  set_var TASKORA_ACME_EMAIL moi@monsite.fr
  run
  passes "nom gratuit ou de l'hébergeur, $domain"
done
fresh
set_var AWS_S3_PREFIX "taskora prod"
run
refuses "préfixe S3 invalide" AWS_S3_PREFIX

# Images par SHA : sans la surcouche, le serveur construirait les images.
fresh
set_var COMPOSE_FILE docker-compose.yml:docker-compose.attachment-s3.yml:docker-compose.prod.yml
run
refuses "surcouche des images absente" COMPOSE_FILE
for prefix in "" ghcr.io/Exemple/taskora ghcr.io/exemple/taskora:latest ghcr.io/change_me/taskora; do
  fresh
  set_var TASKORA_IMAGE_PREFIX "$prefix"
  run
  refuses "préfixe d’images « $prefix »" TASKORA_IMAGE_PREFIX
done

# Fichiers compose et profils.
fresh
set_var COMPOSE_FILE docker-compose.yml:docker-compose.attachment-s3.yml
run
refuses "surcouche de production absente" COMPOSE_FILE
for extra in docker-compose.legal.yml docker-compose.board-dev.yml docker-compose.attachment-ci.yml docker/compat-runner/e2e-doubles.yml; do
  fresh
  set_var COMPOSE_FILE "docker-compose.yml:$extra:docker-compose.attachment-s3.yml:docker-compose.prod.yml"
  run
  refuses "surcouche $extra" COMPOSE_FILE
done
fresh
set_var COMPOSE_FILE docker-compose.yml:docker-compose.prod.yml
run
refuses "s3 sans sa surcouche" COMPOSE_FILE
fresh
set_var COMPOSE_PROFILES identity,board,attachment,notification,import
run
refuses "profil gateway absent" COMPOSE_PROFILES
fresh
set_var COMPOSE_PROFILES identity,board,attachment,notification,import,gateway,quality
run
refuses "profil quality en production" COMPOSE_PROFILES
fresh
set_var API_GATEWAY_UPSTREAM legacy
run
refuses "secours sans la gateway (sans limite de connexion)" API_GATEWAY_UPSTREAM
fresh
set_var NOTIFICATION_VAPID_PUBLIC_KEY cle-publique-factice
run
refuses "paire VAPID incomplète" NOTIFICATION_VAPID_PRIVATE_KEY

# SC-PROD-510 : sauvegardes hors site et surveillance. Absentes : accepté, mais dit nettement.
backup_vars() {
  set_var BACKUP_S3_REPOSITORY s3:https://stockage.exemple.test/copies/taskora
  set_var BACKUP_S3_REGION region-1
  set_var BACKUP_S3_ACCESS_KEY_ID identifiant-factice
  set_var BACKUP_S3_SECRET_ACCESS_KEY "$(value BACKUP_S3_SECRET_ACCESS_KEY)"
  set_var BACKUP_PASSWORD "$(value BACKUP_PASSWORD)"
  set_var BACKUP_PING_URL https://battement.exemple.test/VALEUR-FACTICE-copies
  set_var MONITOR_PING_URL https://battement.exemple.test/VALEUR-FACTICE-surveillance
}
says() { # libellé, texte attendu
  case "$O" in *"$2"*) ok ;; *) bad "$1 : « $2 » absent : $O" ;; esac
}
fresh
run
passes "ni sauvegarde ni surveillance"
says "sauvegarde absente" "SANS SAUVEGARDE HORS SITE"
says "surveillance absente" "SANS ALERTE"
fresh
backup_vars
run
passes "sauvegarde et surveillance configurées"
case "$O" in *ATTENTION*) bad "avertissement alors que tout est configuré : $O" ;; *) ok ;; esac
for name in BACKUP_S3_REPOSITORY BACKUP_S3_ACCESS_KEY_ID BACKUP_S3_SECRET_ACCESS_KEY BACKUP_PASSWORD; do
  fresh
  backup_vars
  set_var "$name" ""
  run
  refuses "sauvegarde incomplète, $name vide" "$name"
done
fresh
backup_vars
set_var BACKUP_PING_URL ""
run
passes "sauvegarde sans signal"
says "sauvegarde sans signal" BACKUP_PING_URL
fresh
backup_vars
set_var BACKUP_PASSWORD "$(value DB_PASSWORD)"
run
refuses "mot de passe du dépôt déjà utilisé" BACKUP_PASSWORD
fresh
backup_vars
set_var BACKUP_S3_REPOSITORY https://stockage.exemple.test/copies
run
refuses "dépôt mal écrit" BACKUP_S3_REPOSITORY
for name in BACKUP_KEEP_DAILY BACKUP_KEEP_WEEKLY BACKUP_KEEP_MONTHLY BACKUP_LOCAL_KEEP BACKUP_LOCAL_MAX_DAYS \
  MONITOR_DISK_PERCENT MONITOR_MEMORY_PERCENT MONITOR_CERT_DAYS MONITOR_BACKUP_MAX_HOURS MONITOR_VERIFY_MAX_DAYS; do
  for wrong in 0 sept; do
    fresh
    set_var "$name" "$wrong"
    run
    refuses "$name à $wrong" "$name"
  done
done
for name in BACKUP_PING_URL MONITOR_PING_URL; do
  for wrong in http://battement.exemple.test/VALEUR-FACTICE 'https://battement.exemple.test/VALEUR-FACTICE?etat=1' \
    'https://battement.exemple.test/VALEUR-FACTICE"'; do
    fresh
    backup_vars
    set_var "$name" "$wrong"
    run
    refuses "$name « $wrong »" "$name"
  done
done
fresh
backup_vars
set_var BACKUP_PING_URL https://battement.exemple.test/VALEUR-FACTICE-surveillance
run
refuses "même URL pour les deux signaux" BACKUP_PING_URL

# SC-PROD-304 : informations légales complètes.
for field in editorName editorAddress contactEmail publicationDirector hostName hostAddress hostContact \
  logRetention backupRetention legalBasis supervisoryAuthority dataCountry requestDelay; do
  for case_ in absent vide acompleter; do
    fresh
    case "$case_" in
      absent) jq "del(.$field)" "$T/legal.json" > "$T/l" ;;
      vide) jq ".$field = \"  \"" "$T/legal.json" > "$T/l" ;;
      acompleter) jq ".$field = \"À compléter\"" "$T/legal.json" > "$T/l" ;;
    esac
    mv "$T/l" "$T/legal.json"
    run
    refuses "legal.json, $field $case_" "$field"
  done
done

# Éditeur non professionnel : son adresse, et elle seule, devient facultative.
edit_legal() { # filtre jq
  jq "$1" "$T/legal.json" > "$T/l" && mv "$T/l" "$T/legal.json"
}
for filter in 'del(.editorAddress)' '.editorAddress = "  "' '.editorAddress = null' '.'; do
  fresh
  edit_legal ".nonProfessionalEditor = true | $filter"
  run
  passes "éditeur non professionnel, $filter"
done
for filter in '.editorAddress = "À compléter"' '.editorAddress = "change_me"' '.editorAddress = 12'; do
  fresh
  edit_legal ".nonProfessionalEditor = true | $filter"
  run
  refuses "éditeur non professionnel, $filter" editorAddress
done
for flag in false '"true"' 1 null '{}'; do
  fresh
  edit_legal ".nonProfessionalEditor = $flag | del(.editorAddress)"
  run
  refuses "nonProfessionalEditor à $flag, sans adresse" editorAddress
done
for field in editorName contactEmail publicationDirector hostName hostAddress hostContact \
  logRetention backupRetention legalBasis supervisoryAuthority dataCountry requestDelay; do
  fresh
  edit_legal ".nonProfessionalEditor = true | del(.editorAddress, .$field)"
  run
  refuses "éditeur non professionnel, $field absent" "champ $field "
done

# L'exemple de la documentation est complet.
fresh
set_var TASKORA_LEGAL_FILE "$ROOT/docs/legal.example.json"
run
passes "docs/legal.example.json"
fresh
echo '{' > "$T/legal.json"
run
refuses "legal.json illisible" legal.json
fresh
rm -f "$T/legal.json"
run
refuses "legal.json absent" legal.json

O="$(env -i PATH="$PATH" /bin/bash "$CHECK" "$T/inexistant" 2>&1)"
R=$?
if [ "$R" != 0 ]; then ok; else bad "fichier de configuration absent accepté"; fi

echo "check-config : $N OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" -gt 0 ]
