#!/usr/bin/env bash
# SC-NOTIF-019 (docs/ci/requests/backend.md NT2, job notification-compose-check) : contrôles du service
# compose « notification » sur « docker compose config », SANS construction ni démarrage, avec et sans
# les surcouches notification-dev et notification-egress. Aucune valeur n'est affichée : seules des clés,
# des booléens et des empreintes sont comparés.
# Usage (depuis la racine du dépôt) : .github/scripts/notification-compose-check.sh
# --env-file /dev/null : aucun .env n'est lu (valeurs par défaut de compose ou environnement du job).
set -euo pipefail

PROJECT="${NOTIFICATION_COMPOSE_CHECK_PROJECT:-taskora-ci-notification-cfg}"
DC=(docker compose --env-file /dev/null -p "$PROJECT")
errors=0
checks=0
note() { if [ -n "${GITHUB_ACTIONS:-}" ]; then echo "::error::$1"; else echo "KO : $1"; fi; }
check() { # libellé, obtenu, attendu
  checks=$((checks + 1))
  if [ "$2" != "$3" ]; then
    errors=$((errors + 1))
    note "$1 : obtenu « $2 », attendu « $3 »"
  fi
}
json() { "${DC[@]}" -f docker-compose.yml "$@" --profile notification config --format json; }

# 1. Toutes les combinaisons de surcouches et de profils sont valides.
for combo in "" "-f docker-compose.notification-dev.yml" "-f docker-compose.notification-egress.yml" \
  "-f docker-compose.notification-dev.yml -f docker-compose.notification-egress.yml" \
  "-f docker-compose.board-dev.yml -f docker-compose.attachment-dev.yml -f docker-compose.attachment-ci.yml -f docker-compose.notification-dev.yml"; do
  for profiles in "" "--profile notification" "--profile identity --profile board --profile attachment --profile notification" "--profile quality"; do
    checks=$((checks + 1))
    # shellcheck disable=SC2086 # listes d'options volontairement découpées
    if ! "${DC[@]}" -f docker-compose.yml $combo $profiles config -q > /dev/null; then
      errors=$((errors + 1))
      note "docker compose config invalide : [$combo] [$profiles]"
    fi
  done
done

# 2. Conditions communes à toutes les combinaisons.
a() { jq -r "$1" <<< "$cfg"; }
hardening() { # libellé de la combinaison
  check "$1 : non root (user)" "$(a .services.notification.user)" "10004:10004"
  check "$1 : système de fichiers en lecture seule" "$(a .services.notification.read_only)" "true"
  check "$1 : tmpfs sur /tmp" "$(a '.services.notification.tmpfs | join(",")')" "/tmp:size=64m"
  check "$1 : mem_limit 512m" "$(a .services.notification.mem_limit)" "536870912"
  check "$1 : aucun swap (memswap_limit égal à mem_limit)" "$(a '.services.notification | .memswap_limit == .mem_limit')" "true"
  check "$1 : cap_drop" "$(a '.services.notification.cap_drop | join(",")')" "ALL"
  check "$1 : cap_add absent" "$(a '.services.notification.cap_add // [] | length')" "0"
  check "$1 : no-new-privileges" "$(a '.services.notification.security_opt | join(",")')" "no-new-privileges:true"
  check "$1 : pids_limit" "$(a .services.notification.pids_limit)" "256"
  check "$1 : jwt_public en lecture seule, seul volume" "$(a '[.services.notification.volumes[] | "\(.source):\(.target):\(.read_only)"] | join(",")')" "jwt_public:/run/taskora/jwt:true"
  check "$1 : aucun env_file" "$(a '.services.notification.env_file // [] | length')" "0"
  check "$1 : aucune variable interdite (N-ADR-7)" "$(a '[.services.notification.environment | keys[] | select(IN("INTERNAL_API_SECRET","INTERNAL_SECRET_BOARD_TO_SYMFONY","INTERNAL_SECRET_IDENTITY_TO_BOARD","INTERNAL_SECRET_BOARD_TO_ATTACHMENT","JWT_PASSPHRASE","JWT_SECRET_KEY","JWT_PRIVATE_KEY_PATH","AWS_SECRET_ACCESS_KEY","APP_SECRET","DATABASE_URL"))] | length')" "0"
  check "$1 : santé sur le port de gestion 8091" "$(a '.services.notification.healthcheck.test | join(" ") | test("/dev/tcp/127.0.0.1/8091")')" "true"
  # Sauf « compat » : board-dev y publie 8088 sur la boucle locale (compatibilité board).
  [ "$1" = compat ] || check "$1 : 8088 non publiée" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"
}

# 3. Sans surcouche.
cfg="$(json)"
hardening "base"
check "base : réseau backend seul" "$(a '.services.notification.networks | keys | join(",")')" "backend"
check "base : backend interne" "$(a .networks.backend.internal)" "true"
check "base : aucun port publié" "$(a '.services.notification.ports // [] | length')" "0"
check "base : pas de réseau push_egress" "$(a '.networks | has("push_egress")')" "false"
check "noms des variables du service" "$(a '.services.notification.environment | keys | sort | join(",")')" \
  "INTERNAL_SECRET_BOARD_TO_NOTIFICATION,JWT_PUBLIC_KEY_PATH,LEGACY_ZONE,NOTIFICATION_DB_PASSWORD,NOTIFICATION_DB_URL,NOTIFICATION_DB_USER,NOTIFICATION_PUSH_RELAY_ENABLED,NOTIFICATION_ROUTING_MARKER,VAPID_PRIVATE_KEY,VAPID_PUBLIC_KEY,VAPID_SUBJECT"
check "jwt-public : profil notification" "$(a '.services["jwt-public"].profiles | index("notification") != null')" "true"
check "jwt-public : aucun réseau" "$(a '.services["jwt-public"].network_mode')" "none"
check "db-init : profil notification" "$(a '.services["db-init"].profiles | index("notification") != null')" "true"
check "database et db-init reçoivent NOTIFICATION_DB_PASSWORD" "$(a '[.services.database.environment, .services["db-init"].environment | has("NOTIFICATION_DB_PASSWORD")] | all')" "true"

# 4. Surcouches.
cfg="$(json -f docker-compose.notification-dev.yml)"
hardening "dev"
check "dev : réseaux backend et default, exactement (NT3 point 2)" "$(a '.services.notification.networks | keys | sort | join(",")')" "backend,default"
check "dev : 8080 publié sur 127.0.0.1:8085 seulement" "$(a '[.services.notification.ports[] | "\(.host_ip):\(.published):\(.target)"] | join(",")')" "127.0.0.1:8085:8080"
check "dev : 8091 jamais publié" "$(a '[.services.notification.ports[] | select(.target == 8091)] | length')" "0"
check "dev : pas de réseau push_egress" "$(a '.networks | has("push_egress")')" "false"
cfg="$(json -f docker-compose.notification-egress.yml)"
hardening "egress"
check "egress : réseaux" "$(a '.services.notification.networks | keys | sort | join(",")')" "backend,push_egress"
check "egress : push_egress non interne" "$(a '.networks.push_egress.internal // false')" "false"
check "egress : seul notification sur push_egress" "$(a '[.services | to_entries[] | select((.value.networks // {}) | has("push_egress")) | .key] | join(",")')" "notification"
check "egress : aucun port publié" "$(a '.services.notification.ports // [] | length')" "0"

# Configuration EXACTE de notification-compat (mêmes surcouches et profils que COMPOSE dans
# .github/workflows/notification-compat.yml, à modifier ensemble) : attachment-ci donne des AWS_* et STORAGE_*
# factices à api et attachment, jamais à notification (NT3 point 6).
cfg="$(json -f docker-compose.board-dev.yml -f docker-compose.attachment-dev.yml \
  -f docker-compose.attachment-ci.yml -f docker-compose.notification-dev.yml \
  --profile identity --profile board --profile attachment)"
hardening "compat"
check "compat : réseaux backend et default, exactement" "$(a '.services.notification.networks | keys | sort | join(",")')" "backend,default"
check "compat : aucune variable AWS_* ni STORAGE_* sur notification" "$(a '[.services.notification.environment | keys[] | select(test("^(AWS|STORAGE)_"))] | length')" "0"
# Témoin : la surcouche attachment-ci est bien appliquée (le contrôle précédent n'est pas vide de sens).
check "compat : attachment-ci appliquée (STORAGE_DRIVER sur api et attachment)" "$(a '[.services.api.environment, .services.attachment.environment | has("STORAGE_DRIVER")] | all')" "true"

# 5. Sans profil notification : le service n'existe pas.
cfg="$("${DC[@]}" -f docker-compose.yml config --format json)"
check "profil notification inactif par défaut" "$(a '[.services | keys[] | select(IN("notification","jwt-public"))] | length')" "0"
unset cfg

# 6. T3 (docs/ci/requests/notification-t3.md NT0-T3) : secret et adresse de board dans les seuls services
#    prévus, vides par défaut ; variables posées ici à des valeurs synthétiques, ôtées de l'environnement
#    pour les contrôles « à vide » (le job de CI ou le shell peut les définir).
all=(-f docker-compose.yml --profile identity --profile board --profile attachment --profile notification)
empty=(env -u INTERNAL_SECRET_BOARD_TO_NOTIFICATION -u NOTIFICATION_INTERNAL_URL -u NOTIFICATION_PUSH_RELAY_ENABLED)
who() { a "[.services | to_entries[] | select((.value.environment // {}) | has(\"$1\")) | .key] | sort | join(\",\")"; }
value() { a ".services[\"$1\"].environment[\"$2\"]"; }
synthetic=synthetique-controle-compose-0123456789abcdef
url=http://web:8088

cfg="$("${empty[@]}" "${DC[@]}" "${all[@]}" config --format json)"
check "T3 : porteurs de INTERNAL_SECRET_BOARD_TO_NOTIFICATION" "$(who INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" "api,board,notification"
check "T3 : porteurs de NOTIFICATION_INTERNAL_URL" "$(who NOTIFICATION_INTERNAL_URL)" "board"
check "T3 : porteurs de NOTIFICATION_PUSH_RELAY_ENABLED" "$(who NOTIFICATION_PUSH_RELAY_ENABLED)" "notification"
for svc in api board notification; do
  check "T3 à vide : secret vide sur $svc" "$(value "$svc" INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" ""
done
check "T3 à vide : adresse vide sur board" "$(value board NOTIFICATION_INTERNAL_URL)" ""
check "T3 à vide : relais actif par défaut" "$(value notification NOTIFICATION_PUSH_RELAY_ENABLED)" "true"
check "T3 : web ne publie que 80" "$(a '[.services.web.ports[]?.target] | join(",")')" "80"

# Secret déjà posé pour notification (T0), adresse vide : board ne le reçoit pas (comportement inchangé).
cfg="$("${empty[@]}" INTERNAL_SECRET_BOARD_TO_NOTIFICATION="$synthetic" "${DC[@]}" "${all[@]}" config --format json)"
check "T3 secret seul : board ne reçoit pas le secret" "$(value board INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" ""
check "T3 secret seul : api le reçoit" "$(value api INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" "$synthetic"
check "T3 secret seul : notification le reçoit" "$(value notification INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" "$synthetic"
# Adresse seule : transmise telle quelle, board refuse de démarrer (SC-NOTIF-037, vérifié par ses tests).
cfg="$("${empty[@]}" NOTIFICATION_INTERNAL_URL="$url" "${DC[@]}" "${all[@]}" config --format json)"
check "T3 adresse seule : adresse sur board" "$(value board NOTIFICATION_INTERNAL_URL)" "$url"
check "T3 adresse seule : secret vide sur board" "$(value board INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" ""
cfg="$("${empty[@]}" NOTIFICATION_INTERNAL_URL="$url" INTERNAL_SECRET_BOARD_TO_NOTIFICATION="$synthetic" "${DC[@]}" "${all[@]}" config --format json)"
check "T3 les deux : adresse sur board" "$(value board NOTIFICATION_INTERNAL_URL)" "$url"
check "T3 les deux : secret sur board" "$(value board INTERNAL_SECRET_BOARD_TO_NOTIFICATION)" "$synthetic"
unset cfg

# 7. La définition des autres services ne change pas quand les variables NOTIFICATION_* varient.
#    Empreintes seulement, aucune valeur affichée.
for svc in identity board attachment api database web db-init converter; do
  ref="$("${DC[@]}" "${all[@]}" config --hash "$svc")"
  for variant in NOTIFICATION_T1_UPSTREAM=notification:8080 NOTIFICATION_T3_UPSTREAM=notification:8080 \
    NOTIFICATION_ROUTING_MARKER=on NOTIFICATION_VAPID_PUBLIC_KEY=variante NOTIFICATION_VAPID_PRIVATE_KEY=variante \
    NOTIFICATION_VAPID_SUBJECT=variante INTERNAL_SECRET_BOARD_TO_NOTIFICATION=variante; do
    case "$svc:$variant" in
      # T3 : api et board (ce dernier si l'adresse est posée) reçoivent le secret, contrôlé au point 6.
      api:INTERNAL_SECRET_BOARD_TO_NOTIFICATION=*) continue ;;
      board:INTERNAL_SECRET_BOARD_TO_NOTIFICATION=*) [ -z "${NOTIFICATION_INTERNAL_URL:-}" ] || continue ;;
      # web lit les amonts initiaux (fichier persistant d'un volume neuf seulement) : variation attendue.
      web:NOTIFICATION_T*) continue ;;
    esac
    check "$svc inchangé avec $variant" "$(env "$variant" "${DC[@]}" "${all[@]}" config --hash "$svc")" "$ref"
  done
done

echo "notification-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
