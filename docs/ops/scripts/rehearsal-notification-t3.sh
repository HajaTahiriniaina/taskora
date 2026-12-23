#!/bin/bash
# Répétition SC-NOTIF-039 (T3 de notification) sur PILE JETABLE, jamais « taskora » : étapes du §8 de
# docs/specs/phase-5-notification-workorder-t3.md dans l'ordre, une action de board par seconde, retour
# arrière et nouvelle bascule. Plan : docs/ops/plan-deploiement-notification-T3.md.
#
#   docs/ops/scripts/rehearsal-notification-t3.sh            (environ 35 min, dont le vidage complet)
#   FULL_DRAIN=0 docs/ops/scripts/rehearsal-notification-t3.sh   (sans attendre les nouveaux essais)
#
# Variables facultatives : OUT (dossier des mesures), LOCK (verrou Docker partagé), KEEP_IMAGES=1,
# REH_PROJECT (préfixe taskora-notif-t3-rehearsal obligatoire), REH_WEB_PORT, REH_API_PORT, REH_DB_PORT.
# Secrets et clés VAPID générés ici, jamais affichés ; aucun .env lu ; aucun service push réel joignable
# (notification sur le seul réseau interne, sans surcouche egress). « down -v » final, même en échec.
# Code de sortie : 0 tous les critères tenus, 1 sinon.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
set -u -o pipefail

P="${REH_PROJECT:-taskora-notif-t3-rehearsal}"
W_PORT="${REH_WEB_PORT:-19480}"
A_PORT="${REH_API_PORT:-19481}"
D_PORT="${REH_DB_PORT:-19307}"
FULL_DRAIN="${FULL_DRAIN:-1}"

refuse() { echo "REFUS : $*" >&2; exit 1; }
# ------------------------------------------------------------------ gardes, avant toute commande Docker
case "$P" in
  taskora-notif-t3-rehearsal | taskora-notif-t3-rehearsal-*) ;;
  *) refuse "projet « $P » : seul un projet taskora-notif-t3-rehearsal est admis (jamais « taskora »)" ;;
esac
for port in "$W_PORT" "$A_PORT" "$D_PORT"; do
  case "$port" in
    '' | *[!0-9]*) refuse "port non numérique" ;;
    8080 | 8081 | 8088 | 3307) refuse "port $port réservé à la pile d'exploitation" ;;
  esac
  if lsof -nP -iTCP:"$port" -sTCP:LISTEN > /dev/null 2>&1; then refuse "port $port déjà utilisé"; fi
done
for tool in docker jq curl openssl xxd perl lsof timeout; do
  command -v "$tool" > /dev/null || refuse "outil absent : $tool"
done

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$REPO" || exit 1
OUT="${OUT:-$(mktemp -d "${TMPDIR:-/tmp}/rehearsal-notification-t3.XXXXXX")}"
LOCK="${LOCK:-/private/tmp/claude-501/s/063802662890/scratchpad/docker-build.lock}"
mkdir -p "$OUT" "$(dirname "$LOCK")"
: > "$OUT/journal.txt"
: > "$OUT/actions.txt"
: > "$OUT/delays.txt"
: > "$OUT/probe-board.txt"
: > "$OUT/probe-notif.txt"
: > "$OUT/windows.txt"
FAILS=0
LOCKED=0
STARTED=0
PIDS=""

log() { echo "$(date -u +%H:%M:%S) $*" | tee -a "$OUT/journal.txt"; }
ok() { log "OK    $*"; }
ko() { log "ECHEC $*"; FAILS=$((FAILS + 1)); }
die() { ko "$* (arrêt)"; exit 1; }
expect() { # libellé obtenu attendu
  if [ "$2" = "$3" ]; then ok "$1 = $2"; else ko "$1 = $2, attendu $3"; fi
}
at_most() { # libellé obtenu maximum
  if awk -v a="$2" -v b="$3" 'BEGIN{exit !(a != "" && a + 0 <= b + 0)}'; then ok "$1 = $2 (max $3)"; else ko "$1 = $2, maximum $3"; fi
}
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }

FILES=(-f docker-compose.yml -f docker-compose.notification-vapid-ci.yml -f docs/ops/scripts/rehearsal-notification-t3.override.yml)
DC=(docker compose --env-file /dev/null -p "$P" "${FILES[@]}" --profile board --profile notification)

cleanup() {
  status=$?
  trap - EXIT INT TERM
  rm -f "$OUT/run"
  # Seulement les boucles lancées par ce script.
  for pid in $PIDS; do kill "$pid" 2> /dev/null; done
  rm -f "$OUT/h-owner" "$OUT/h-bob"
  if [ "$STARTED" = 1 ]; then
    [ "$status" -eq 0 ] || "${DC[@]}" logs --no-color --tail 300 > "$OUT/compose-logs.txt" 2>&1
    log "--- nettoyage : down -v de $P"
    rmi=()
    [ "${KEEP_IMAGES:-0}" = 1 ] || rmi=(--rmi local)
    "${DC[@]}" down -v --remove-orphans ${rmi[@]+"${rmi[@]}"} > "$OUT/down.log" 2>&1 || log "down -v en échec : voir $OUT/down.log"
    left="$(docker ps -aq --filter "label=com.docker.compose.project=$P" | wc -l | tr -d ' ')"
    vols="$(docker volume ls -q --filter "label=com.docker.compose.project=$P" | wc -l | tr -d ' ')"
    log "restes : conteneurs=$left volumes=$vols"
  fi
  [ "$LOCKED" = 1 ] && rmdir "$LOCK" 2> /dev/null
  log "mesures et journal : $OUT"
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

timeout 30 docker version > /dev/null || die "docker muet"
[ -z "$(docker ps -aq --filter "label=com.docker.compose.project=$P")" ] || die "des conteneurs du projet $P existent déjà"
avail="$(df -g /System/Volumes/Data 2> /dev/null | awk 'NR==2{print $4}')"
[ -z "$avail" ] || [ "$avail" -ge 15 ] || die "disque libre ${avail} Gio, 15 requis"
until mkdir "$LOCK" 2> /dev/null; do log "verrou Docker pris, attente"; sleep 15; done
LOCKED=1

# ------------------------------------------------------------------ secrets synthétiques
for n in APP_SECRET JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD NOTIFICATION_DB_PASSWORD; do
  export "$n=$(openssl rand -hex 32)"
done
b64u() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
keypair() { # pose PUB et PRIV (base64url sans remplissage)
  while :; do
    text="$(openssl ecparam -name prime256v1 -genkey -noout 2> /dev/null | openssl ec -text -noout 2> /dev/null)"
    priv="$(awk '/^priv:/{f=1;next} /^pub:/{f=0} f' <<< "$text" | tr -d ' :\n' | tail -c 64)"
    pub="$(awk '/^pub:/{f=1;next} /^ASN1/{f=0} f' <<< "$text" | tr -d ' :\n')"
    [ "${#pub}" -eq 130 ] && [ "${#priv}" -eq 64 ] && break
  done
  PUB="$(xxd -r -p <<< "$pub" | b64u)"
  PRIV="$(xxd -r -p <<< "$priv" | b64u)"
}
keypair
export NOTIFICATION_VAPID_PUBLIC_KEY="$PUB" NOTIFICATION_VAPID_PRIVATE_KEY="$PRIV" NOTIFICATION_VAPID_SUBJECT="mailto:repetition@example.test"
keypair
P256DH="$PUB"
AUTH="$(openssl rand 16 | b64u)"
unset PUB PRIV pub priv text

export WEB_PORT="$W_PORT" API_PORT="$A_PORT" DB_PORT="$D_PORT" WEB_BIND=127.0.0.1 API_BIND=127.0.0.1 DB_BIND=127.0.0.1
export BOARD_GRANT_COMMENT_FILES=on NOTIFICATION_PUSH_RELAY_ENABLED=true NOTIFICATION_ROUTING_MARKER=off BOARD_ROUTING_MARKER=off
# État d'avant T3 : board appelle Symfony, api ne connaît pas le second secret.
export NOTIFICATION_INTERNAL_URL="" REH_API_T3_SECRET=""
BASE="http://127.0.0.1:$W_PORT"

"${DC[@]}" config -q || die "configuration compose invalide"

# ------------------------------------------------------------------ outils de pile
sql() { "${DC[@]}" exec -T database sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -uroot -N -B -e "$1"' sh "$1"; }
health() { docker inspect -f '{{.State.Health.Status}}' "$("${DC[@]}" ps -q "$1")" 2> /dev/null; }
state() { docker inspect -f '{{.Id}} {{.State.StartedAt}} {{.RestartCount}}' "$("${DC[@]}" ps -q "$1")"; }
wait_healthy() {
  end=$((SECONDS + 600))
  for svc in "$@"; do
    until [ "$(health "$svc")" = healthy ]; do
      [ "$SECONDS" -lt "$end" ] || die "$svc pas « healthy » après 10 min"
      sleep 1
    done
  done
}
wait_route() { # chemin : cinq réponses 200 de suite par web (nginx peut garder l'ancienne adresse)
  end=$((SECONDS + 300))
  good=0
  auth=()
  [ -f "$OUT/h-bob" ] && auth=(-H @"$OUT/h-bob")
  while [ "$good" -lt 5 ]; do
    [ "$SECONDS" -lt "$end" ] || die "web ne répond pas en 200 sur $1"
    if [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' ${auth[@]+"${auth[@]}"} "$BASE$1")" = 200 ]; then good=$((good + 1)); else good=0; fi
    sleep 0.5
  done
}
upstream() { # CLE=valeur... : commutation chronométrée, fenêtre notée « switch »
  t0="$(now)"
  "${DC[@]}" exec -T web taskora-upstream set "$@" > /dev/null || die "taskora-upstream set $* refusé"
  t1="$(now)"
  d="$(awk -v a="$t0" -v b="$t1" 'BEGIN{printf "%.2f", b - a}')"
  echo "switch $t0 $(awk -v b="$t1" 'BEGIN{printf "%.3f", b + 3}')" >> "$OUT/windows.txt"
  at_most "durée de « set $* » (s)" "$d" 5
}
recreate() { # service : recréation chronométrée, fenêtre notée « recreate-<service> »
  svc="$1"
  t0="$(now)"
  "${DC[@]}" up -d --no-deps --force-recreate "$svc" > "$OUT/recreate-$svc.log" 2>&1 || die "recréation de $svc en échec"
  case "$svc" in
    board) wait_healthy board; wait_route /api/boards ;;
    notification) wait_healthy notification; wait_route /api/notifications/unread-count ;;
    api) wait_healthy api; wait_route /api/health ;;
    web) wait_route /api/health ;;
  esac
  t1="$(now)"
  echo "recreate-$svc $t0 $t1" >> "$OUT/windows.txt"
  log "recréation de $svc (jusqu'au retour par web) : $(awk -v a="$t0" -v b="$t1" 'BEGIN{printf "%.1f", b - a}') s"
}
probe() { # base : POST {} avec le nouveau secret depuis api ; affiche « statut corps »
  "${DC[@]}" exec -T -e S="$INTERNAL_SECRET_BOARD_TO_NOTIFICATION" api sh -c \
    'curl -s -m 10 -o /tmp/reh-probe -w "%{http_code}" -H "Content-Type: application/json" -H "X-Internal-Secret: $S" -d "{}" "$1/internal/notifications"; printf " "; cat /tmp/reh-probe' sh "$1"
}
relayed() { # port_amont depuis : appels internes servis en 200 par cet amont
  "${DC[@]}" logs --no-color --since "$2" web 2> /dev/null | grep -cE "\"POST /internal/notifications HTTP/1\.1\" 200 [0-9]+ upstream=[0-9.]+:$1/200"
}
outbox() { sql "SELECT COUNT(*) FROM board.outbox_message WHERE destination = 'symfony-notifications' AND $1"; }
pending() { sql "SELECT COUNT(*) FROM notification.push_delivery WHERE status = 'PENDING'"; }

# ------------------------------------------------------------------ étape 0 : pile d'avant T3
log "=== étape 0 : pile neuve $P (ports $W_PORT, $A_PORT, $D_PORT)"
STARTED=1
"${DC[@]}" up -d --build database api board web notification > "$OUT/up.log" 2>&1 || die "up -d --build en échec : $OUT/up.log"
wait_healthy database api board notification
wait_route /api/health
net="$(docker inspect -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$("${DC[@]}" ps -q notification)")"
[ "$net" = "${P}_backend " ] || die "notification attaché à « $net » : réseau interne seul attendu"
[ "$(docker network inspect -f '{{.Internal}}' "${P}_backend")" = true ] || die "réseau backend non interne"
# État de production attendu au moment de T3 : board et notification (T1, T2) déjà basculés.
upstream BOARD_T1_UPSTREAM=board:8080 BOARD_T2_UPSTREAM=board:8080 BOARD_T3_UPSTREAM=board:8080 BOARD_T4_UPSTREAM=board:8080 \
  NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080
: > "$OUT/windows.txt"

password="reh-$(openssl rand -hex 16)"
register() { # nom e-mail : réponse JSON
  curl -fsS -m 30 -H 'Content-Type: application/json' \
    --data "$(jq -nc --arg n "$1" --arg e "$2" --arg p "$password" '{name:$n,email:$e,password:$p}')" "$BASE/api/auth/register"
}
owner="$(register Alice alice-t3@exemple.test)" || die "inscription impossible"
bob="$(register Bruno bruno-t3@exemple.test)" || die "inscription impossible"
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$owner")" > "$OUT/h-owner")
(umask 077; echo "Authorization: Bearer $(jq -r .token <<< "$bob")" > "$OUT/h-bob")
BOB="$(jq -r .user.id <<< "$bob")"
api_as() { # fichier_en-tête chemin json
  curl -fsS -m 30 -H @"$1" -H 'Content-Type: application/json' --data "$3" "$BASE$2"
}
board="$(api_as "$OUT/h-owner" /api/boards '{"title":"Repetition"}' | jq -er .id)" || die "tableau non créé"
list="$(api_as "$OUT/h-owner" "/api/boards/$board/lists" '{"title":"Liste"}' | jq -er .id)" || die "liste non créée"
CARD="$(api_as "$OUT/h-owner" "/api/lists/$list/cards" '{"title":"Carte"}' | jq -er .id)" || die "carte non créée"
api_as "$OUT/h-owner" "/api/boards/$board/members" '{"email":"bruno-t3@exemple.test"}' > /dev/null || die "membre non ajouté"
api_as "$OUT/h-owner" "/api/cards/$CARD/assignees" "{\"userId\":$BOB}" > /dev/null || die "membre non assigné"
# Appareil synthétique de Bruno : hôte de la liste blanche, injoignable depuis la pile.
api_as "$OUT/h-bob" /api/push/subscriptions \
  "$(jq -nc --arg e "https://fcm.googleapis.com/fcm/send/reh-$(openssl rand -hex 12)" --arg k "$P256DH" --arg a "$AUTH" '{endpoint:$e,keys:{p256dh:$k,auth:$a},device:"repetition"}')" \
  > /dev/null || die "abonnement refusé"

# ------------------------------------------------------------------ une action par seconde et sondes
follow() { # numéro début : délai action → notification visible par le destinataire
  end=$((SECONDS + 15))
  while [ "$SECONDS" -lt "$end" ]; do
    if [[ "$(curl -s -m 2 -H @"$OUT/h-bob" "$BASE/api/notifications")" == *"reh-$1-fin"* ]]; then
      echo "$1 $2 $(awk -v a="$2" -v b="$(now)" 'BEGIN{printf "%d", (b - a) * 1000}')" >> "$OUT/delays.txt"
      return
    fi
    sleep 0.1
  done
  echo "$1 $2 15000" >> "$OUT/delays.txt"
}
actions_loop() {
  n=0
  while [ -f "$OUT/run" ]; do
    n=$((n + 1))
    t0="$(now)"
    code="$(curl -s -m 10 -o /dev/null -w '%{http_code}' -H @"$OUT/h-owner" -H 'Content-Type: application/json' \
      --data "{\"content\":\"reh-$n-fin\"}" "$BASE/api/cards/$CARD/comments")"
    echo "$n $t0 $code" >> "$OUT/actions.txt"
    [ "$code" = 201 ] && follow "$n" "$t0" &
    sleep "$(awk -v a="$t0" -v b="$(now)" 'BEGIN{d = 1 - (b - a); if (d < 0) d = 0; printf "%.3f", d}')"
  done
  wait
}
read_loop() { # chemin fichier : environ 5 requêtes par seconde
  while [ -f "$OUT/run" ]; do
    t0="$(now)"
    echo "$t0 $(curl -s -m 2 -o /dev/null -w '%{http_code}' -H @"$OUT/h-bob" "$BASE$1")" >> "$2"
    sleep 0.2
  done
}
touch "$OUT/run"
RUN_SINCE="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
actions_loop &
ACTIONS_PID=$!
PIDS="$PIDS $ACTIONS_PID"
read_loop /api/boards "$OUT/probe-board.txt" &
PIDS="$PIDS $!"
read_loop /api/notifications/unread-count "$OUT/probe-notif.txt" &
PIDS="$PIDS $!"
sleep 30
[ "$(outbox "1 = 1")" -gt 0 ] || die "les actions ne passent pas par board (outbox vide)"

# ------------------------------------------------------------------ étapes 1 à 3
log "=== étape 1 : image T3 de notification (réseau interne seul : surcouche egress NON attachée)"
recreate notification
log "=== contre-épreuve : api sans le nouveau secret, la sonde doit refuser d'avancer"
expect "sonde api:80 sans le second secret" "$(probe http://api:80 | cut -d' ' -f1)" 401
log "=== étape 2 : api avec le second secret"
export REH_API_T3_SECRET="$INTERNAL_SECRET_BOARD_TO_NOTIFICATION"
recreate api
log "=== étape 3 : web avec l'emplacement 8088, amont T3 à api:80"
recreate web
shown="$("${DC[@]}" exec -T web taskora-upstream show | grep '^NOTIFICATION_' | tr '\n' ' ')"
expect "amonts après recréation de web" "$shown" "NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T2_UPSTREAM=notification:8080 NOTIFICATION_T3_UPSTREAM=api:80 "

log "=== étape 4 : sondes sans écriture"
for base in http://api:80 http://notification:8080 http://web:8088; do
  answer="$(probe "$base")"
  case "$answer" in
    400\ *eventId*obligatoire*) ok "sonde $base : 400 eventId obligatoire" ;;
    *) die "sonde $base : « $answer » (401 ou 404 = ne pas recréer board)" ;;
  esac
done

log "=== étape 5 : recréation unique de board"
export NOTIFICATION_INTERNAL_URL=http://web:8088
recreate board

log "=== étape 6 : action réelle par la nouvelle adresse, amont Symfony"
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
sleep 30
[ "$(relayed 80 "$since")" -gt 0 ] && ok "board → web:8088 → api:80 en 200" || ko "aucun appel interne servi par api"
expect "outbox FAILED" "$(outbox "status = 'FAILED'")" 0

log "=== étape 7 : référence V-N, puis bascule T3"
mkdir -p "$OUT/verify"
chmod 777 "$OUT/verify"
"${DC[@]}" run --rm --no-deps -T -v "$OUT/verify:/verify" notification --notification.verify=baseline \
  --notification.verify.baseline-file=/verify/baseline.json > "$OUT/verify-baseline.log" 2>&1
expect "verify=baseline, code" "$?" 0
STABLE=""
for svc in database api web notification board; do STABLE="$STABLE$(state "$svc");"; done
rows0="$(sql "SELECT COUNT(*) FROM notification.push_delivery")"
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
upstream NOTIFICATION_T3_UPSTREAM=notification:8080
sleep 90
[ "$(relayed 8080 "$since")" -gt 0 ] && ok "appels internes servis par notification" || ko "aucun appel interne servi par notification"
rows1="$(sql "SELECT COUNT(*) FROM notification.push_delivery")"
[ "$rows1" -gt "$rows0" ] && ok "file push alimentée : $((rows1 - rows0)) lignes" || ko "file push vide après la bascule"

log "=== retour arrière : amont T3 à api:80, rien d'autre"
# Lignes en attente dues dans la minute : le relais doit toutes les reprendre après le retour.
sql "SELECT id, attempts FROM notification.push_delivery WHERE status = 'PENDING' AND available_at <= UTC_TIMESTAMP(6) + INTERVAL 60 SECOND" > "$OUT/pending-at-rollback.txt"
snap="$(wc -l < "$OUT/pending-at-rollback.txt" | tr -d ' ')"
[ "$snap" -gt 0 ] && ok "bannières en attente au retour : $(pending) (dont $snap dues sous 60 s)" || ko "aucune bannière en attente au retour : mesure sans objet"
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
upstream NOTIFICATION_T3_UPSTREAM=api:80
sleep 100
[ "$(relayed 80 "$since")" -gt 0 ] && ok "appels internes de nouveau servis par api" || ko "aucun appel interne servi par api après le retour"
stuck=0
while read -r id attempts; do
  [ -n "$id" ] || continue
  left="$(sql "SELECT COUNT(*) FROM notification.push_delivery WHERE id = $id AND status = 'PENDING' AND attempts <= $attempts" < /dev/null)"
  stuck=$((stuck + left))
done < "$OUT/pending-at-rollback.txt"
expect "bannières dues non reprises 100 s après le retour" "$stuck" 0

log "=== nouvelle bascule"
since="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
upstream NOTIFICATION_T3_UPSTREAM=notification:8080
sleep 60
[ "$(relayed 8080 "$since")" -gt 0 ] && ok "appels internes servis par notification" || ko "aucun appel interne servi par notification"

# ------------------------------------------------------------------ fin des actions, comptes
rm -f "$OUT/run"
wait "$ACTIONS_PID" 2> /dev/null
sleep 2
t0="$SECONDS"
until [ "$(outbox "status = 'PENDING'")" = 0 ]; do
  [ $((SECONDS - t0)) -lt 300 ] || break
  sleep 5
done
expect "outbox PENDING (5 min au plus)" "$(outbox "status = 'PENDING'")" 0
expect "outbox FAILED" "$(outbox "status = 'FAILED'")" 0
since_state=""
for svc in database api web notification board; do since_state="$since_state$(state "$svc");"; done
expect "conteneurs recréés ou redémarrés entre la bascule et la fin" "$([ "$since_state" = "$STABLE" ] && echo 0 || echo 1)" 0

sql "SELECT SUBSTRING(message, LOCATE('reh-', message)), COUNT(*) FROM taskora.notification WHERE recipient_id = $BOB AND message LIKE '%reh-%-fin' GROUP BY 1" > "$OUT/notifications.txt"
read -r sent accepted lost dup <<< "$(awk '
  FNR == NR { split($1, m, "-"); count[m[2]] = $2; next }
  { sent++; c = count[$1] + 0; if ($3 == 201) { ok++; if (c == 0) lost++ } if (c > 1) dup++ }
  END { print sent + 0, ok + 0, lost + 0, dup + 0 }' "$OUT/notifications.txt" "$OUT/actions.txt")"
log "actions envoyées=$sent acceptées=$accepted"
[ "$accepted" -ge 200 ] && ok "au moins 200 actions acceptées" || ko "seulement $accepted actions acceptées (200 attendues)"
expect "notifications perdues (action acceptée sans notification)" "$lost" 0
expect "notifications en double" "$dup" 0
expect "notifications hors destinataire" "$(sql "SELECT COUNT(*) FROM taskora.notification WHERE recipient_id <> $BOB AND message LIKE '%reh-%-fin'")" 0

"${DC[@]}" run --rm --no-deps -T -v "$OUT/verify:/verify" notification --notification.verify=check \
  --notification.verify.baseline-file=/verify/baseline.json > "$OUT/verify-check.log" 2>&1
expect "verify=check (V-N5 et V-N6 sans hausse), code" "$?" 0

# Erreurs vues par le client, rangées par fenêtre : commutation, recréation, ou hors de toute fenêtre.
classify() { # fichier colonne_temps colonne_code
  awk -v tc="$2" -v cc="$3" '
    FNR == NR { n++; w[n] = $1; a[n] = $2 - 1; b[n] = $3; next }
    $cc ~ /^(5|000)/ { k = "hors-fenetre"; for (i = 1; i <= n; i++) if ($tc >= a[i] && $tc <= b[i]) { k = w[i]; if (k ~ /^recreate/) break } print k }
  ' "$OUT/windows.txt" "$1"
}
{ classify "$OUT/actions.txt" 2 3; classify "$OUT/probe-board.txt" 1 2; classify "$OUT/probe-notif.txt" 1 2; } | sort | uniq -c > "$OUT/errors-by-window.txt"
log "erreurs (5xx ou sans réponse) par fenêtre : $(tr -s ' \n' ' ' < "$OUT/errors-by-window.txt")"
count_in() { awk -v k="$1" '$2 == k {n += $1} END{print n + 0}' "$OUT/errors-by-window.txt"; }
expect "erreurs pendant les commutations" "$(count_in switch)" 0
expect "erreurs hors de toute fenêtre" "$(count_in hors-fenetre)" 0
expect "5xx de l'écoute interne" "$("${DC[@]}" logs --no-color --since "$RUN_SINCE" web 2> /dev/null | grep -cE '"POST /internal/notifications HTTP/1\.1" 5[0-9]{2} ')" 0

cut_board="$(cat "$OUT/actions.txt" "$OUT/probe-board.txt" | awk -v w="$(awk '$1 == "recreate-board" {print $2, $3}' "$OUT/windows.txt")" '
  BEGIN { split(w, x, " ") }
  { t = (NF == 3) ? $2 : $1; c = (NF == 3) ? $3 : $2 }
  t >= x[1] - 1 && t <= x[2] && c !~ /^2/ { if (!min || t < min) min = t; if (t > max) max = t }
  END { printf "%.1f", min ? max - min : 0 }')"
at_most "coupure de board vue par le client (s)" "$cut_board" 30

# Délai action → notification hors recréations.
awk 'FNR == NR { if ($1 ~ /^recreate/) { n++; a[n] = $2 - 5; b[n] = $3 + 5 } next }
  { for (i = 1; i <= n; i++) if ($2 >= a[i] && $2 <= b[i]) next; print $3 }' "$OUT/windows.txt" "$OUT/delays.txt" | sort -n > "$OUT/delays-sorted.txt"
read -r nd p50 p95 max <<< "$(awk '{v[NR] = $1} END {if (NR) print NR, v[int((NR + 1) * 0.5)], v[int(NR * 0.95)], v[NR]; else print 0, 0, 0, 0}' "$OUT/delays-sorted.txt")"
log "délai action → notification : n=$nd p50=$p50 ms p95=$p95 ms max=$max ms"
[ "$nd" -gt 0 ] && at_most "délai action → notification p95 (ms)" "$p95" 2000 || ko "aucun délai mesuré"

# ------------------------------------------------------------------ vidage de la file au retour
log "=== push-drain=send (sans sortie réseau : 0 = file vide, 2 = lignes en attente d'un nouvel essai)"
"${DC[@]}" run --rm --no-deps -T notification --notification.push-drain=send --notification.push-drain.timeout=PT30S > "$OUT/drain-send.log" 2>&1
code=$?
case "$code" in 0 | 2) ok "push-drain=send, code $code" ;; *) ko "push-drain=send, code $code" ;; esac
log "=== retour final à api:80 et vidage de la file par le relais"
upstream NOTIFICATION_T3_UPSTREAM=api:80
log "lignes en attente : $(pending)"
if [ "$FULL_DRAIN" = 1 ]; then
  t0="$SECONDS"
  until [ "$(pending)" = 0 ]; do
    [ $((SECONDS - t0)) -lt 1380 ] || break
    sleep 15
  done
  log "vidage de la file : $((SECONDS - t0)) s (essais +1, +5, +15 min ; aucun service push joignable : fin en FAILED)"
  expect "lignes PENDING après 23 min au plus" "$(pending)" 0
else
  log "FULL_DRAIN=0 : durée de vidage NON mesurée ; arrêt du service puis abandon"
  "${DC[@]}" stop notification > /dev/null 2>&1
  "${DC[@]}" run --rm --no-deps -T notification --notification.push-drain=abandon > "$OUT/drain-abandon.log" 2>&1
  expect "push-drain=abandon, code" "$?" 0
  expect "lignes PENDING après abandon" "$(pending)" 0
fi

log "=== fin : $FAILS critère(s) en échec"
[ "$FAILS" = 0 ]
