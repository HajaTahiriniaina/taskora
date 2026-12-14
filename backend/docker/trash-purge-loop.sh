#!/bin/bash
# Boucle de la purge planifiée côté Symfony (T5, B-ADR-17 point 8), lancée en arrière-plan par
# entrypoint.sh depuis /app. Un tic toutes les TRASH_PURGE_TICK_SECONDS : relit l'interrupteur (le
# fichier d'amonts de `web`), signale chaque changement d'état (« app:trash:purge-pass --status »),
# puis joue une passe quand elle est due. Première passe TRASH_PURGE_FIRST_DELAY_SECONDS après le
# démarrage puis après chaque activation, ensuite toutes les TRASH_PURGE_INTERVAL_SECONDS ; une passe
# due est toujours lancée (la commande décide, et journalise « sautée » si l'état n'est pas actif).
# La sortie des commandes n'est jamais jetée : elle va au journal du conteneur.

TICK="${TRASH_PURGE_TICK_SECONDS:-60}"
FIRST_DELAY="${TRASH_PURGE_FIRST_DELAY_SECONDS:-300}"
INTERVAL="${TRASH_PURGE_INTERVAL_SECONDS:-21600}"
SWITCH_FILE="${TRASH_PURGE_SWITCH_FILE:-/run/taskora-switches/upstreams.conf}"

LINE_PATTERN='^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$'

# Propriétaire de la purge : api, board, none ou unreadable (fichier absent, ligne absente, double
# ou non conforme), comme App\Service\TrashPurgeSwitch.
read_owner() {
  local mentions line
  if [ ! -f "$SWITCH_FILE" ] || [ ! -r "$SWITCH_FILE" ]; then
    echo unreadable
    return
  fi
  mentions=$(grep -sc 'trash_purge_owner' "$SWITCH_FILE")
  if [ "$mentions" = "1" ]; then
    line=$(grep -s 'trash_purge_owner' "$SWITCH_FILE")
    if [[ "$line" =~ $LINE_PATTERN ]]; then
      echo "${BASH_REMATCH[1]}"
      return
    fi
  fi
  echo unreadable
}

# Purge active de ce côté : autorisation locale (seul « off » la désactive) et interrupteur = api.
is_active() {
  [ "${TRASH_PURGE_ENABLED:-on}" != "off" ] && [ "$1" = "api" ]
}

report_status() {
  php bin/console app:trash:purge-pass --status --no-interaction || echo "trash-purge loop: état illisible"
}

owner="$(read_owner)"
if is_active "$owner"; then active=1; else active=0; fi
state="$owner"
report_status
next_pass=$(( $(date +%s) + FIRST_DELAY ))

while true; do
  sleep "$TICK"
  now=$(date +%s)
  owner="$(read_owner)"
  if is_active "$owner"; then now_active=1; else now_active=0; fi

  if [ "$owner" != "$state" ]; then
    state="$owner"
    report_status
  fi
  # Inactif puis actif : la première passe repart de l'activation, pas du démarrage.
  if [ "$now_active" = "1" ] && [ "$active" = "0" ]; then
    next_pass=$(( now + FIRST_DELAY ))
  elif [ "$now" -ge "$next_pass" ]; then
    php bin/console app:trash:purge-pass --no-interaction || echo "trash-purge loop: passe en échec"
    next_pass=$(( $(date +%s) + INTERVAL ))
  fi
  active="$now_active"
done
