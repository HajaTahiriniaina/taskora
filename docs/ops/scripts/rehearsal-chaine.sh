#!/bin/bash
# Répétition ENCHAINEE de la séance qui suit le déploiement commun, sur UNE pile jetable, avec les vrais
# scripts, dans l'ordre et sans remise à zéro : DC, notification T3, attachment T1 à T4, import T1, puis retour
# de la dernière tranche et reprise ; puis la gateway (import T2 encore sur Symfony), son retour et sa reprise.
# s3 (émulateur), avec import. CI : .github/workflows/rehearsal-chaine.yml
#
# L'état de départ est celui de rehearsal-deploiement-commun.sh (RB0), dont le début est repris tel quel :
# il est extrait puis sourcé, avec une seule ligne ajoutée après la surcouche de répétition. Les services push
# et Trello sont simulés. Aucune porte n'est dispensée : les comptes rendus du dépôt doivent porter sur le commit
# gelé déployé (REH_COMMIT). Les seuls gestes en plus des scripts sont ceux de l'utilisateur.
# Variables : REH_COMMIT (16946a8, le commit gelé), OUT, KEEP=1.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
# shellcheck disable=SC2154 # variables posées par le début de répétition sourcé
# shellcheck disable=SC2034 # ARGS et REP sont lus par « gs », fonction du début sourcé
set -u -o pipefail

ICI="$(cd "$(dirname "$0")" && pwd)"
export REH_PROJECT="${REH_PROJECT:-taskora-dc-rehearsal-chaine}" REH_STOCKAGE=s3 REH_IMPORT=avec-import
export REH_COMMIT="${REH_COMMIT:-16946a84b529a5e5fc88320e845e84dbbf310c60}"
SOCLE="$ICI/rehearsal-deploiement-commun.sh"
DEBUT="$(mktemp "${TMPDIR:-/tmp}/rehearsal-chaine-debut.XXXXXX")" || exit 1
awk '/^# -+ RB1 : variables/ { fin = 1; exit } { print }
  /^} > "\$PROD\/docker-compose.reh.yml"$/ { print "chaine_surcouche"; pose = 1 }
  END { exit !(fin && pose) }' "$SOCLE" > "$DEBUT" || { echo "REFUS : repères introuvables dans $SOCLE" >&2; exit 1; }

# Surcouche de répétition : s3mock, service push et Trello simulés (adresses d'allure publique, réseaux sans
# sortie), magasin de confiance de test. Ecrite AVANT le premier « up » : les réseaux naissent avec elle.
chaine_surcouche() {
  local t="$OUT/tls" h
  mkdir -p "$t" || die "dossier des certificats"
  TK="$(openssl rand -hex 16)"
  printf '%s\n' "$TK" >> "$PRIVE/secrets"
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$PRIVE/ca.key" -out "$t/ca.crt" -days 2 -subj /CN=reh-ca 2> /dev/null || die "autorité de test"
  for h in fcm.googleapis.com api.trello.com; do
    openssl req -newkey rsa:2048 -nodes -keyout "$t/$h.key" -out "$PRIVE/$h.csr" -subj "/CN=$h" 2> /dev/null &&
      printf 'subjectAltName=DNS:%s\n' "$h" > "$PRIVE/san" &&
      openssl x509 -req -in "$PRIVE/$h.csr" -CA "$t/ca.crt" -CAkey "$PRIVE/ca.key" -set_serial "$RANDOM" -out "$t/$h.crt" -days 2 -extfile "$PRIVE/san" 2> /dev/null ||
      die "certificat de $h"
  done
  chmod 755 "$t" && chmod 644 "$t"/* || die "droits des certificats"
  # Comme en production : Symfony a ses clés VAPID dans backend/.env, les mêmes que notification.
  printf 'VAPID_PUBLIC_KEY=%s\nVAPID_PRIVATE_KEY=%s\nVAPID_SUBJECT=mailto:repetition@exemple.test\n' "$VPUB" "$VPRIV" >> "$PROD/backend/.env"
  docker run --rm -u 0 -v "$t:/w" --entrypoint keytool eclipse-temurin:25-jre -importcert -noprompt -alias reh \
    -file /w/ca.crt -keystore /w/truststore.p12 -storetype PKCS12 -storepass changeit > "$OUT/logs/keytool.log" 2>&1 &&
    docker run --rm -u 0 -v "$t:/w" --entrypoint chmod eclipse-temurin:25-jre 644 /w/truststore.p12 || die "magasin de confiance de test"
  cat > "$t/push.conf" << 'EOF'
events {}
http {
  server {
    listen 443 ssl;
    ssl_certificate /reh/fcm.googleapis.com.crt;
    ssl_certificate_key /reh/fcm.googleapis.com.key;
    location / { return 201; }
  }
}
EOF
  sed "s/__CLE__/$TK/" > "$t/trello.conf" << 'EOF'
events {}
http {
  map $http_authorization $connu {
    default 0;
    "~oauth_consumer_key=\"__CLE__\"" 1;
  }
  server {
    listen 443 ssl;
    ssl_certificate /reh/api.trello.com.crt;
    ssl_certificate_key /reh/api.trello.com.key;
    default_type application/json;
    location = /1/members/me {
      if ($connu = 0) { return 401 '{}'; }
      return 200 '{"fullName":"Compte simulé","username":"simule"}';
    }
    location / { return 404 '{}'; }
  }
}
EOF
  local ssl="-Djavax.net.ssl.trustStore=/reh/truststore.p12 -Djavax.net.ssl.trustStoreType=PKCS12 -Djavax.net.ssl.trustStorePassword=changeit"
  cat > "$PROD/docker-compose.reh.yml" << EOF
services:
  s3:
    image: adobe/s3mock:5.2.3@sha256:ab01a6946750f451ca215a47e91030695b260e4003b8a5a6201d25029b8fca92
    environment:
      COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS: taskora-ci
      COM_ADOBE_TESTING_S3MOCK_STORE_REGION: eu-west-3
    networks: [backend]
  notification:
    environment:
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError $ssl
    volumes:
      - $t/truststore.p12:/reh/truststore.p12:ro
  api:
    # Symfony envoie les bannières avant T3 : jamais vers le vrai service push (il supprimerait l'abonnement).
    extra_hosts:
      - "fcm.googleapis.com:127.0.0.1"
  push-sim:
    image: $P-web
    entrypoint: ["nginx", "-c", "/reh/push.conf", "-g", "daemon off;"]
    healthcheck:
      disable: true
    volumes:
      - $t:/reh:ro
    networks:
      push_egress:
        aliases: [fcm.googleapis.com]
networks:
  push_egress:
    internal: true
    ipam:
      config:
        - subnet: 11.213.9.0/24
  storage_egress: {internal: true}
  import-egress:
    internal: true
    ipam:
      config:
        - subnet: 11.214.7.0/24
EOF
  # Ajoutée au COMPOSE_FILE après le DC : le commit de départ n'a pas de service « import ».
  cat > "$PROD/docker-compose.reh-import.yml" << EOF
services:
  import:
    environment:
      JAVA_TOOL_OPTIONS: -XX:MaxRAMPercentage=37 -XX:+ExitOnOutOfMemoryError $ssl
    volumes:
      - $t/truststore.p12:/reh/truststore.p12:ro
  trello-sim:
    image: $P-web
    entrypoint: ["nginx", "-c", "/reh/trello.conf", "-g", "daemon off;"]
    healthcheck:
      disable: true
    volumes:
      - $t:/reh:ro
    networks:
      import-egress:
        ipv4_address: 11.214.7.10
        aliases: [api.trello.com, trello.com]
EOF
}

t_total=$SECONDS
# shellcheck source=/dev/null
. "$DEBUT"
rm -f "${DEBUT:?}"

# ------------------------------------------------------------------ outils de la chaîne
DA="$OUT/home/taskora-backups/bascule-attachment"
DN="$OUT/home/taskora-backups/bascule-notification"
DB="$OUT/home/taskora-backups/bascule-board-2026-12"
DI="$OUT/home/taskora-backups/bascule-import"
mkdir -p "$DA" "$DN" "$DB" "$DI" && chmod 700 "$DA" "$DN" "$DB" "$DI" || die "dossiers des bascules"
UA="Mozilla/5.0 (repetition)" # les contrôles d'essai écartent les requêtes « curl »
api() { curl -fsS -m 120 -A "$UA" -H @"$PRIVE/h-a" "$@"; }
code() { curl -s -m 120 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h-a" "$@"; }
code_b() { curl -s -m 60 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h-b" "$@"; }
json() { api -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
carte() { json "/api/lists/$list/cards" "{\"title\":\"$1\"}" | jq -er .id; }
joindre() { api -F "file=@$OUT/files/$2" "$BASE/api/cards/$1/attachments"; } # joindre CARTE FICHIER
affiche() { case "$2" in 200 | 302) ok "$1 = $2" ;; *) ko "$1 = $2, attendu 200 ou 302" ;; esac; }
duree() { log "DUREE $1 : $((SECONDS - $2)) s"; }
dans_env() { printf '%s\n' "$1" >> "$PROD/.env"; } # « Aligner .env (vous seul) »
# porte SCRIPT [REPONSES] : un go, tel que l'utilisateur le lance. Une porte qui demande d'attendre (« relancer
# après ») est notée, attendue puis relancée : c'est du temps que l'utilisateur perdrait aussi.
porte() {
  local s=$1 reponses=${2:-} quand essais=0 t0=$SECONDS
  while :; do
    REP=$reponses
    gs "$s"
    quand=$(sed -nE 's/.*relancer après ([0-9TZ:-]+).*/\1/p' "$G" | head -n 1)
    [ "$RC" != 0 ] && [ -n "$quand" ] && [ "$essais" -lt 3 ] || break
    essais=$((essais + 1))
    log "ATTENTE $s : « relancer après $quand »"
    until [[ "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$quand" ]]; do sleep 10; done
  done
  [ "$RC" = 0 ] || die "$s : code $RC (chaîne interrompue : la suite dépend de cette tranche)"
  ok "$s : vert"
  duree "$s" "$t0"
}
controle() { # controle SCRIPT : contrôle d'après essai
  local t0=$SECONDS
  ARGS=(essai)
  gs "$1"
  expect "$1 essai, code" "$RC" 0
  dit "$1 essai" "CONTROLE essai : CONFORME"
  [ "$RC" = 0 ] || die "$1 non conforme"
  duree "$1 essai" "$t0"
}

# ------------------------------------------------------------------ AVANT : ce que la production a déjà
etape AVANT "données, abonnement push, référence de board, mesures (avant le DC)"
dc up -d --no-deps --no-build push-sim > "$OUT/logs/up-push.log" 2>&1 || { tail -20 "$OUT/logs/up-push.log"; die "service push simulé"; }
mkdir -p "$OUT/files" "$OUT/exports" || die "dossiers"
CORPUS="$OUT/outils/services/attachment-service/src/test/resources/corpus"
cp "$CORPUS/document.docx" "$CORPUS/pdf-minimal.pdf" "$OUT/files/" || die "corpus"
python3 -I - "$OUT/files/grande.png" << 'EOF' || die "image de recette"
import struct, sys, zlib
w, h = 1200, 900
def bloc(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
lignes = b"".join(b"\0" + bytes((x * 7 + y * 3) % 256 for x in range(w * 3)) for y in range(h))
open(sys.argv[1], "wb").write(b"\x89PNG\r\n\x1a\n" + bloc(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
                              + bloc(b"IDAT", zlib.compress(lignes)) + bloc(b"IEND", b""))
EOF
printf 'a;b\n1;2\n' > "$OUT/files/tableur.csv"
(umask 077; echo "Authorization: Bearer $(register Carla carla-dc@exemple.test | jq -r .token)" > "$PRIVE/h-c")
list2="$(json "/api/boards/$board/lists" '{"title":"Suite"}' | jq -er .id)" || die "seconde liste"
ANCIENNE="$(joindre "$CARD" grande.png)" || die "pièce jointe par Symfony"
CSV="$(joindre "$CARD" tableur.csv)" || die "CSV par Symfony"
AVANT_URL="$(jq -r .url <<< "$ANCIENNE")"
CSV_URL="$(jq -r .url <<< "$CSV")"
CSV_ID="$(jq -r .id <<< "$CSV")"
# Abonnement push de Bruno, fait depuis T2 (notification) ; l'instant tient lieu de la bascule de T2.
date -u +%Y-%m-%dT%H:%M:%SZ > "$DN/nt2-T0.txt"
p256="$(openssl ecparam -name prime256v1 -genkey -noout | openssl ec -pubout -outform DER 2> /dev/null | tail -c 65 | b64u)"
auth="$(openssl rand 16 | b64u)"
printf '%s\n' "$auth" >> "$PRIVE/secrets"
(umask 077; jq -nc --arg e "https://fcm.googleapis.com/fcm/send/reh-$(openssl rand -hex 12)" --arg k "$p256" --arg a "$auth" \
  '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:"Chrome"}' > "$PRIVE/sub.json")
c=$(code_b -X POST -H 'Content-Type: application/json' --data @"$PRIVE/sub.json" "$BASE/api/push/subscriptions")
expect "abonnement push de B" "$c" 201
"${GOENV[@]}" D="$DB" bash -c '. "$1/session.sh" && verify_baseline t5' sh "$OPS" > "$OUT/logs/board-baseline.log" 2>&1
grep -qx 'exit=0' "$OUT/logs/board-baseline.log" && [ -s "$DB/verify-t5/baseline.json" ] && ok "référence verify de board (T5)" || { tail -20 "$OUT/logs/board-baseline.log"; die "référence verify de board"; }
t0=$SECONDS
gs mesures-attachment-t1.sh
expect "mesures de T1, code" "$RC" 0
duree "mesures de T1" "$t0"

# ------------------------------------------------------------------ DC
etape DC "déploiement commun, sans dispense de répétition"
t_dc=$SECONDS
ARGS=("$STOCKAGE" "$IMPORT")
gs dc-variables.sh
expect "dc-variables, code" "$RC" 0
sed -nE 's/^(ATTACHMENT|IMPORT)_DB_PASSWORD=//p; s/^INTERNAL_SECRET_[A-Z_]+=//p' "$PROD/.env" >> "$PRIVE/secrets"
{
  echo "AWS_S3_BUCKET=taskora-ci"; echo "AWS_S3_REGION=eu-west-3"; echo "AWS_S3_ENDPOINT=http://s3:9090"; echo "AWS_S3_PREFIX=/ci-pref/"
  echo "ATTACHMENT_AWS_ACCESS_KEY_ID=ci-attachment-access-key-factice"; echo "ATTACHMENT_AWS_SECRET_ACCESS_KEY=ci-attachment-secret-key-factice"
} >> "$PROD/.env"
t0=$SECONDS
ARGS=("$COMMIT")
gs dc-construire.sh
expect "construction, code" "$RC" 0
duree "construction des images" "$t0"
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
gs dc-precontrole.sh
expect "pré-contrôle du DC, code" "$RC" 0
t0=$SECONDS
ARGS=("$COMMIT" "$STOCKAGE" "$IMPORT")
REP=OUI,OUI,OUI,OUI
gs dc-deployer.sh
[ "$RC" = 0 ] || die "dc-deployer : code $RC"
duree "dc-deployer.sh" "$t0"
# « A FAIRE MAINTENANT (vous seul) » : la ligne COMPOSE_FILE du .env.
liste="$(sed -n 's/^compose_apres=//p' "$D_DC/dc-etat.txt" | tail -n 1)"
liste="${liste//"$PROD"\//}"
sed "s|^COMPOSE_FILE=.*|COMPOSE_FILE=$liste|" "$PROD/.env" > "$PRIVE/env" && cat "$PRIVE/env" > "$PROD/.env" || die "COMPOSE_FILE"
dit "ligne COMPOSE_FILE demandée par le script" "COMPOSE_FILE=$liste"
# Répétition seulement : Trello simulé et magasin de confiance d'import.
sed "s|^COMPOSE_FILE=.*|&:docker-compose.reh-import.yml|" "$PROD/.env" > "$PRIVE/env" && cat "$PRIVE/env" > "$PROD/.env" || die "COMPOSE_FILE de répétition"
(cd "$PROD" && "${GOENV[@]}" docker compose --profile import up -d --no-deps --no-build import trello-sim) > "$OUT/logs/up-trello.log" 2>&1 || { tail -20 "$OUT/logs/up-trello.log"; die "Trello simulé"; }
wait_healthy import
duree "DC complet (variables, construction, déploiement)" "$t_dc"

# ------------------------------------------------------------------ N3
etape N3 "notification T3"
t_tr=$SECONDS
# Geste exigé par la porte : un appel de board par web:8088 depuis la fin du DC.
expect "geste avant N3 : commentaire sur une carte assignée à B" "$(comment avant-n3)" 201
sleep 15
porte go-notification-t3.sh OUI
dans_env "NOTIFICATION_T3_UPSTREAM=notification:8080"
C="$(carte "Essai N3")" || die "carte d'essai"
expect "essai : assigner B" "$(code -H 'Content-Type: application/json' --data "{\"userId\":$BOB}" "$BASE/api/cards/$C/assignees")" 200
expect "essai : commenter" "$(code -H 'Content-Type: application/json' --data '{"content":"essai"}' "$BASE/api/cards/$C/comments")" 201
expect "essai : déplacer" "$(code -H 'Content-Type: application/json' --data "{\"listId\":$list2,\"position\":0}" "$BASE/api/cards/$C/move")" 200
sleep 45
controle check-notification-t3.sh
duree "tranche N3" "$t_tr"

# ------------------------------------------------------------------ A1
etape A1 "attachment T1"
t_tr=$SECONDS
porte go-attachment-t1.sh
dans_env "ATTACHMENT_T1_UPSTREAM=attachment:8080"
affiche "essai : image affichée" "$(code "$BASE$AVANT_URL")"
expect "essai : aperçu d'un fichier" "$(code "$BASE/api/attachments/$CSV_ID/content")" 200
affiche "essai : téléchargement" "$(code "$BASE$CSV_URL?download=1")"
expect "essai : non membre refusé" "$(curl -s -m 30 -o /dev/null -w '%{http_code}' -A "$UA" -H @"$PRIVE/h-c" "$BASE/api/attachments/$CSV_ID/content")" 404
controle check-attachment-t1.sh
duree "tranche A1" "$t_tr"

# ------------------------------------------------------------------ A2
etape A2 "attachment T2"
t_tr=$SECONDS
porte go-attachment-t2.sh
dans_env "ATTACHMENT_T2_UPSTREAM=attachment:8080"
img="$(joindre "$CARD" grande.png)" && pdf="$(joindre "$CARD" pdf-minimal.pdf)" && doc="$(joindre "$CARD" document.docx)" || die "A2 : envois"
T2_IMG_ID="$(jq -r .id <<< "$img")"
affiche "essai : aperçu d'image" "$(code "$BASE$(jq -r .url <<< "$img")")"
affiche "essai : aperçu de PDF" "$(code "$BASE$(jq -r .url <<< "$pdf")")"
expect "essai : suppression du PDF" "$(code -X DELETE "$BASE/api/attachments/$(jq -r .id <<< "$pdf")")" 204
expect "essai : couverture" "$(code -X PATCH -H 'Content-Type: application/json' --data "{\"coverAttachmentId\":$T2_IMG_ID}" "$BASE/api/cards/$CARD")" 200
controle check-attachment-t2.sh
duree "tranche A2" "$t_tr"

# ------------------------------------------------------------------ A3
etape A3 "attachment T3"
t_tr=$SECONDS
porte go-attachment-t3.sh
dans_env "ATTACHMENT_T3_UPSTREAM=attachment:8080"
img="$(joindre "$CARD" grande.png)" && pdf="$(joindre "$CARD" pdf-minimal.pdf)" && doc="$(joindre "$CARD" document.docx)" || die "A3 : envois"
apercu="$(api "$BASE/api/attachments/$(jq -r .id <<< "$doc")/preview" | jq -er .url)" || die "A3 : aperçu du document"
affiche "essai : PDF converti" "$(code "$BASE$apercu")"
affiche "essai : aperçu d'image" "$(code "$BASE$(jq -r .url <<< "$img")")"
affiche "essai : aperçu de PDF" "$(code "$BASE$(jq -r .url <<< "$pdf")")"
expect "essai : suppression du document" "$(code -X DELETE "$BASE/api/attachments/$(jq -r .id <<< "$doc")")" 204
controle check-attachment-t3.sh
duree "tranche A3" "$t_tr"

# ------------------------------------------------------------------ A4
etape A4 "attachment T4"
t_tr=$SECONDS
porte go-attachment-t4.sh
dans_env "ATTACHMENT_T4_UPSTREAM=attachment:8080"
C="$(carte "Essai T4")" || die "carte d'essai"
u="$(api -F "file=@$OUT/files/grande.png" "$BASE/api/uploads" | jq -er .url)" || die "A4 : image"
r="$(json "/api/cards/$C/comments" "$(jq -nc --arg u "$u" '{content:("<p><a href=\"" + $u + "\">image</a></p>")}')")" || die "A4 : commentaire"
piece="$(jq -er '.attachments[0].id' <<< "$r")" || die "A4 : pièce du commentaire"
expect "essai : couverture avec l'image du commentaire" "$(code -X PATCH -H 'Content-Type: application/json' --data "{\"coverAttachmentId\":$piece}" "$BASE/api/cards/$C")" 200
expect "essai : carte à la corbeille" "$(code -X DELETE "$BASE/api/cards/$C")" 204
expect "essai : suppression définitive" "$(code -X DELETE "$BASE/api/trash/cards/$C")" 204
end=$((SECONDS + 360))
until [ "$(sql "SELECT COUNT(*) FROM board.outbox_message WHERE destination='symfony-storage' AND status='PENDING'")" = 0 ]; do
  [ "$SECONDS" -lt "$end" ] || break
  sleep 5
done
controle check-attachment-t4.sh
duree "tranche A4" "$t_tr"

# ------------------------------------------------------------------ I1
etape I1 "import T1"
t_tr=$SECONDS
cp "$OUT/outils/services/import-service/src/test/resources/php-oracle/exports/reference.json" "$OUT/exports/export.json" || die "export de référence"
echo '{}' > "$OUT/exports/refuse.json"
(umask 077; jq -nc '{key:("0" * 32), token:("0" * 64)}' > "$PRIVE/faux.json")
essai_i1() {
  local r
  r="$(api -F "file=@$OUT/exports/export.json;type=application/json" "$BASE/api/import/trello")" || { ko "essai : import"; return; }
  ok "essai : export importé"
  expect "essai : tableau ouvert" "$(code "$BASE/api/boards/$(jq -r .boardId <<< "$r")")" 200
  expect "essai : export refusé" "$(code -F "file=@$OUT/exports/refuse.json;type=application/json" "$BASE/api/import/trello")" 400
  expect "essai : faux identifiants" "$(code -H 'Content-Type: application/json' --data-binary @"$PRIVE/faux.json" "$BASE/api/import/trello/check")" 422
}
porte go-import-t1.sh
dans_env "IMPORT_T1_UPSTREAM=import:8080"
essai_i1
controle check-import-t1.sh
duree "tranche I1" "$t_tr"

# ------------------------------------------------------------------ retour de la dernière tranche et reprise
etape RETOUR "retour d'import T1 (commande affichée par le go), Symfony sert, puis reprise"
t_tr=$SECONDS
(cd "$PROD" && "${GOENV[@]}" docker compose exec -T web taskora-upstream set IMPORT_T1_UPSTREAM=api:80 < /dev/null) || die "retour d'import T1"
dans_env "IMPORT_T1_UPSTREAM=api:80"
expect "amont d'import après retour" "$(show | grep -cx 'IMPORT_T1_UPSTREAM=api:80')" 1
sleep 12
expect "après retour : import par Symfony" "$(code -F "file=@$OUT/exports/export.json;type=application/json" "$BASE/api/import/trello")" 201
porte go-import-t1.sh
dans_env "IMPORT_T1_UPSTREAM=import:8080"
essai_i1
controle check-import-t1.sh
duree "retour et reprise d'I1" "$t_tr"

# ------------------------------------------------------------------ preuve d'identity et de board-T1
etape PREUVE "essai identity et board-T1, puis contrôle en lecture seule"
t_tr=$SECONDS
login() { curl -s -m 30 -o /dev/null -w '%{http_code}' -A "$UA" -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg p "$password" '{email:"alice-dc@exemple.test",password:$p}')" "$BASE/api/auth/login"; }
patch() { code -X PATCH -H 'Content-Type: application/json' --data "$2" "$BASE$1"; }
expect "preuve : connexion" "$(login)" 200
expect "preuve : profil" "$(patch /api/me '{"name":"Alice"}')" 200
expect "preuve : accueil" "$(code "$BASE/api/boards")" 200
expect "preuve : tableau ouvert" "$(code "$BASE/api/boards/$board")" 200
expect "preuve : tableau renommé" "$(patch "/api/boards/$board" '{"title":"Repetition renommee"}')" 200
ARGS=(10)
gs check-preuve-t1.sh
expect "check-preuve-t1, code" "$RC" 0
dit "check-preuve-t1" "PREUVE identity et board-T1 : CONFORME"
duree "preuve identity et board-T1" "$t_tr"

# ------------------------------------------------------------------ GATEWAY
etape GATEWAY "registre de conformité, puis go-gateway (import T2 sur Symfony)"
t_tr=$SECONDS
expect "import T2 encore sur Symfony" "$(show | grep -cx 'IMPORT_T2_UPSTREAM=api:80')" 1
# Geste de l'équipe après les essais : les lignes du registre, avec le T0 de chaque bascule. N1 et T2 datent
# d'avant le DC (état de départ) ; T3 et I1 viennent d'être écrits par leurs go.
[ -s "$DN/n1-T0.txt" ] || date -u +%Y-%m-%dT%H:%M:%SZ > "$DN/n1-T0.txt"
{
  for n in identity board-T1 board-T2 board-T3 board-T4 board-T5; do echo "CONFORME $n repetition"; done
  echo "CONFORME notification-T1 T0=$(cat "$DN/n1-T0.txt") repetition"
  echo "CONFORME notification-T2 T0=$(cat "$DN/nt2-T0.txt") repetition"
  echo "CONFORME notification-T3 T0=$(cat "$DN/nt3-T0.txt") repetition"
  echo "CONFORME import-T1 T0=$(cat "$DI/i1-T0.txt") repetition"
} > "$OUT/outils/docs/ops/conformite-tranches.md"
GOENV+=(COMMIT_ATTENDU="$COMMIT")
# Les 502 des recréations et retours précédents sortent de la fenêtre jugée (en production : attendre 1 h).
porte_gw() {
  sleep 2
  GW_PORTE_DEPUIS="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  export GW_PORTE_DEPUIS
  sleep 1
  porte go-gateway.sh
}
essai_gw() { # suffixe : les gestes exigés par check-gateway.sh essai
  local c att point
  expect "essai $1 : connexion" "$(login)" 200
  expect "essai $1 : profil" "$(patch /api/me '{"name":"Alice"}')" 200
  expect "essai $1 : accueil" "$(code "$BASE/api/boards")" 200
  c="$(carte "Essai gateway $1")" || { ko "essai $1 : carte"; return; }
  expect "essai $1 : étiquette" "$(code -H 'Content-Type: application/json' --data "{\"name\":\"GW $1\",\"color\":\"#61bd4f\"}" "$BASE/api/boards/$board/labels")" 201
  expect "essai $1 : commenter" "$(code -H 'Content-Type: application/json' --data '{"content":"essai"}' "$BASE/api/cards/$c/comments")" 201
  att="$(joindre "$CARD" document.docx | jq -er .id)" || { ko "essai $1 : document"; return; }
  affiche "essai $1 : télécharger" "$(code "$BASE/api/attachments/$att/content")"
  expect "essai $1 : aperçu" "$(code "$BASE/api/attachments/$att/preview")" 200
  expect "essai $1 : corbeille" "$(code -X DELETE "$BASE/api/cards/$c")" 204
  expect "essai $1 : suppression définitive" "$(code -X DELETE "$BASE/api/trash/cards/$c")" 204
  expect "essai $1 : tout lire" "$(code_b -X POST "$BASE/api/notifications/read-all")" 200
  point="https://fcm.googleapis.com/fcm/send/reh-gw-$1-$(openssl rand -hex 8)"
  (umask 077; jq -c --arg e "$point" '.endpoint=$e' "$PRIVE/sub.json" > "$PRIVE/sub-gw.json")
  expect "essai $1 : appareil" "$(code_b -X POST -H 'Content-Type: application/json' --data @"$PRIVE/sub-gw.json" "$BASE/api/push/subscriptions")" 201
  expect "essai $1 : appareil désactivé" "$(code_b -X DELETE -H 'Content-Type: application/json' --data "{\"endpoint\":\"$point\"}" "$BASE/api/push/subscriptions")" 204
  expect "essai $1 : import" "$(code -F "file=@$OUT/exports/export.json;type=application/json" "$BASE/api/import/trello")" 201
}
porte_gw
dit "gateway basculée" "GATEWAY BASCULEE, contrôles à chaud verts"
dit "porte de répétition réelle" "répétition : réussie sur"
dans_env "API_GATEWAY_UPSTREAM=gateway:8080"
essai_gw aller
controle check-gateway.sh
duree "gateway" "$t_tr"

etape RETOUR_GW "retour de la gateway, Symfony et les services servis par nginx, puis reprise"
t_tr=$SECONDS
gs retour-gateway.sh
expect "retour de la gateway, code" "$RC" 0
dans_env "API_GATEWAY_UPSTREAM=legacy"
expect "amont après retour" "$(show | grep -cx 'API_GATEWAY_UPSTREAM=legacy')" 1
essai_gw direct
porte_gw
dit "reprise" "GATEWAY BASCULEE, contrôles à chaud verts"
dans_env "API_GATEWAY_UPSTREAM=gateway:8080"
essai_gw reprise
controle check-gateway.sh
duree "retour et reprise de la gateway" "$t_tr"

etape FIN "état final"
expect "gateway routée" "$(show | grep -cx 'API_GATEWAY_UPSTREAM=gateway:8080')" 1
expect "import T2 toujours sur Symfony" "$(show | grep -cx 'IMPORT_T2_UPSTREAM=api:80')" 1
for k in NOTIFICATION_T3 ATTACHMENT_T1 ATTACHMENT_T2 ATTACHMENT_T3 ATTACHMENT_T4 IMPORT_T1; do
  expect "$k basculée" "$(show | grep -cE "^${k}_UPSTREAM=(notification|attachment|import):8080$")" 1
done
rm -f "${OUT:?}/gardien"
duree "CHAINE entière (images de départ comprises)" "$t_total"
