#!/usr/bin/env bash
# Surveillance du serveur, lancée toutes les 5 minutes par systemd (docs/production.md, §11) : conteneurs,
# disque, mémoire, site et API en HTTPS, certificat, âge des copies hors site, messages d'outbox.
# Usage : deploy/surveillance.sh [--sans-envoi]
# Résultat envoyé à MONITOR_PING_URL : succès sur l'URL, échec sur URL/fail. L'absence de signal alerte
# aussi : c'est le service qui reçoit les signaux qui la constate. Sans URL : refus, sauf --sans-envoi.
# Code 0 : tout va bien ; 1 : problème, ou signal non envoyé. Une lecture en échec est un problème.
set -euo pipefail

# Lue par commun.sh.
# shellcheck disable=SC2034
TOOL=surveillance
# shellcheck source=deploy/commun.sh
. "$(dirname "$0")/commun.sh"

SEND=oui
URL=""
SENT=""
PROBLEMS=""
NOTES=""
problem() { PROBLEMS="${PROBLEMS:+$PROBLEMS ; }$1"; }
note() { NOTES="${NOTES:+$NOTES ; }$1"; }

# Arrêt imprévu : signalé comme un échec, jamais passé sous silence.
on_exit() {
  local code=$?
  trap '' INT TERM HUP
  if [ -n "$SEND" ] && [ -n "$URL" ] && [ -z "$SENT" ]; then
    ping_url "$URL" echec "surveillance interrompue" || true
  fi
  exit "$code"
}

# Déploiement, restauration ou copie en cours depuis moins de 30 minutes : les services peuvent être arrêtés.
operation_running() {
  local code=0
  (exec 8>> "$STATE/operation.lock" && flock -s -n 8) || code=$?
  [ "$code" -ne 0 ] && [ -n "$(find "$STATE/operation" -mmin -30 2> /dev/null)" ]
}

seconds_since() { # date ISO ; vide si illisible
  jq -rn --arg d "$1" '$d | sub("\\.[0-9]+"; "") | fromdateiso8601 | now - . | floor' 2> /dev/null || true
}

containers() {
  local config services service id line status health restarts started age known seen=""
  config="$(docker compose config --format json)" || { problem "configuration compose illisible"; return 0; }
  services="$(jq -r '.services | to_entries[] | select(.value.restart != "no") | .key' <<< "$config")" || services=""
  [ -n "$services" ] || { problem "aucun service attendu"; return 0; }
  for service in $services; do
    id="$(docker compose ps -aq "$service")" || id=""
    [ -n "$id" ] || { problem "service $service absent"; continue; }
    line="$(docker inspect -f '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{else}}healthy{{end}} {{.RestartCount}} {{.State.StartedAt}}' "$id")" \
      || { problem "service $service illisible"; continue; }
    read -r status health restarts started <<< "$line"
    seen="$seen$id $restarts
"
    known="$(read_state redemarrages | awk -v id="$id" '$1 == id { print $2 }')"
    if [ "$status" != running ]; then
      problem "service $service arrêté ($status)"
    elif [ "$((restarts - ${known:-$restarts}))" -ge 2 ]; then
      problem "service $service redémarre en boucle"
    elif [ "$health" = starting ]; then
      age="$(seconds_since "$started")"
      [ "${age:-9999}" -lt 300 ] || problem "service $service ne finit pas de démarrer"
    elif [ "$health" != healthy ]; then
      problem "service $service en mauvaise santé"
    fi
  done
  write_state redemarrages "$seen"
}

disk() {
  local limit dir used worst=0
  limit="$(number MONITOR_DISK_PERCENT 80)" || { problem "MONITOR_DISK_PERCENT invalide"; return 0; }
  # Sauvegardes d'un côté, base et images de l'autre : parfois deux disques.
  for dir in "$STATE" "$(docker info -f '{{.DockerRootDir}}' 2> /dev/null || true)"; do
    used="$(df -P "${dir:-/introuvable}" 2> /dev/null | awk 'NR == 2 { sub("%", "", $5); print $5 }')" || used=""
    [[ "$used" =~ ^[0-9]+$ ]] || { problem "occupation du disque illisible"; return 0; }
    [ "$used" -le "$worst" ] || worst="$used"
  done
  [ "$worst" -lt "$limit" ] || problem "disque occupé à $worst % (seuil $limit %)"
}

memory() {
  local limit used
  limit="$(number MONITOR_MEMORY_PERCENT 90)" || { problem "MONITOR_MEMORY_PERCENT invalide"; return 0; }
  used="$(awk '$1 == "MemTotal:" { t = $2 } $1 == "MemAvailable:" { a = $2; ok = 1 }
    END { if (!ok || t <= 0) exit 1; printf "%d", 100 - a * 100 / t }' "${TASKORA_MEMINFO:-/proc/meminfo}" 2> /dev/null)" \
    || { problem "mémoire illisible"; return 0; }
  [ "$used" -lt "$limit" ] || problem "mémoire occupée à $used % (seuil $limit %)"
}

site() {
  local domain days target certificate options=(-fsS --max-time 15 --retry 2 --retry-delay 3 -o /dev/null)
  domain="$(get TASKORA_DOMAIN)"
  target="$domain"
  days="$(number MONITOR_CERT_DAYS 10)" || { problem "MONITOR_CERT_DAYS invalide"; return 0; }
  # Autorité locale (piles jetables) : ni DNS, ni certificat reconnu, et il ne dure que quelques heures.
  if [ "$(get TASKORA_ACME_EMAIL)" = internal ]; then
    options+=(-k --resolve "$domain:443:127.0.0.1")
    target=127.0.0.1
    days=0
  fi
  curl "${options[@]}" "https://$domain/api/health" 2> /dev/null || problem "l'API ne répond pas en HTTPS"
  curl "${options[@]}" "https://$domain/" 2> /dev/null || { problem "le site ne répond pas en HTTPS"; return 0; }
  certificate="$(openssl s_client -connect "$target:443" -servername "$domain" < /dev/null 2> /dev/null)" || certificate=""
  openssl x509 -noout -checkend "$((days * 86400))" <<< "$certificate" > /dev/null 2>&1 \
    || problem "certificat illisible ou expiré dans moins de $days jours"
}

age_of() { # fichier d'état ; secondes, vide si absent ou illisible
  local stamp
  stamp="$(read_state "$1")"
  if [[ "$stamp" =~ ^[0-9]+$ ]]; then echo "$(($(date +%s) - stamp))"; fi
}

backups() {
  local hours days age
  if [ -z "$(get BACKUP_S3_REPOSITORY)" ]; then
    # Rappel et non alerte : une alerte permanente cacherait la panne suivante.
    note "AUCUNE sauvegarde hors site configurée"
    return 0
  fi
  hours="$(number MONITOR_BACKUP_MAX_HOURS 13)" || { problem "MONITOR_BACKUP_MAX_HOURS invalide"; return 0; }
  days="$(number MONITOR_VERIFY_MAX_DAYS 35)" || { problem "MONITOR_VERIFY_MAX_DAYS invalide"; return 0; }
  age="$(age_of derniere-copie)"
  if [ -z "$age" ]; then
    problem "aucune copie hors site réussie"
  elif [ "$age" -gt "$((hours * 3600))" ]; then
    problem "dernière copie hors site il y a $((age / 3600)) h (seuil $hours h)"
  fi
  age="$(age_of derniere-verification)"
  if [ -z "$age" ]; then
    problem "aucune vérification réussie des copies"
  elif [ "$age" -gt "$((days * 86400))" ]; then
    problem "dernière vérification des copies il y a $((age / 86400)) jours (seuil $days)"
  fi
}

# Par base : messages en échec depuis moins de 24 h, tous les échecs, messages en attente depuis plus de
# 15 min. Les HELD, que rien ne consomme encore, sont normaux.
# shellcheck disable=SC2016 # développé dans le conteneur
OUTBOX='set -e
export MYSQL_PWD="$MARIADB_ROOT_PASSWORD"
q() { mariadb -uroot -N -B -e "$1"; }
for s in $(q "SELECT table_schema FROM information_schema.tables WHERE table_name = \"outbox_message\""); do
  q "SELECT \"$s\", COALESCE(SUM(status = \"FAILED\" AND available_at > UTC_TIMESTAMP() - INTERVAL 24 HOUR), 0),
    COALESCE(SUM(status = \"FAILED\"), 0),
    COALESCE(SUM(status = \"PENDING\" AND occurred_at < UTC_TIMESTAMP() - INTERVAL 15 MINUTE), 0) FROM $s.outbox_message"
done'
outbox() {
  local rows schema recent failed stuck
  rows="$(docker compose exec -T database sh -c "$OUTBOX" 2> /dev/null)" || rows=""
  [ -n "$rows" ] || { problem "outbox illisible"; return 0; }
  while read -r schema recent failed stuck; do
    if ! [[ "$recent$failed$stuck" =~ ^[0-9]+$ ]]; then
      problem "outbox $schema illisible"
      continue
    fi
    [ "$stuck" -eq 0 ] || problem "outbox $schema : $stuck message(s) en attente depuis plus de 15 min"
    if [ "$recent" -gt 0 ]; then
      problem "outbox $schema : $recent message(s) en échec depuis moins de 24 h"
    elif [ "$failed" -gt 0 ]; then
      note "outbox $schema : $failed ancien(s) message(s) en échec à traiter"
    fi
  done <<< "$rows"
}

main() {
  local status=ok text
  case "${1:-}" in
    '') ;;
    --sans-envoi) SEND="" ;;
    *) die "usage : deploy/surveillance.sh [--sans-envoi]" ;;
  esac
  cd "$ROOT"
  umask 077
  mkdir -p "$STATE"
  need_tools docker jq curl openssl flock
  [ -f "$ROOT/.env" ] || die ".env absent"
  load_env "$ROOT/.env"
  if [ -n "$SEND" ]; then
    URL="$(get MONITOR_PING_URL)"
    if [ -z "$URL" ] || ! ping_url_valid "$URL"; then
      URL=""
      die "MONITOR_PING_URL absente ou invalide : personne ne serait prévenu (contrôle à la main : --sans-envoi)"
    fi
  fi
  trap on_exit EXIT
  trap 'exit 130' INT TERM HUP
  if [ -z "$(read_state courant)" ]; then
    if [ -n "$(read_state echec)" ]; then problem "premier déploiement non abouti"; else problem "aucun déploiement réussi"; fi
  elif in_service && operation_running; then
    note "$(read_state operation) en cours, services non contrôlés"
  else
    containers
    site
    outbox
  fi
  disk
  memory
  backups
  text="${PROBLEMS:-tout va bien}${NOTES:+ (rappel : $NOTES)}"
  [ -z "$PROBLEMS" ] || status=echec
  say "$status : $text"
  if [ -n "$SEND" ]; then
    SENT=oui
    ping_url "$URL" "$status" "$text" || die "signal non reçu par le service d'alerte"
  fi
  [ "$status" = ok ]
}

main "$@"; exit
