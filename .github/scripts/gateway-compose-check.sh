#!/usr/bin/env bash
# SC-GW-014, 015, 020, 022, 025 (docs/ci/requests/gateway-g1.md GG1-2 et GG1-3 ; G-ADR-9, 10, 14, 15) :
# contrôles des services compose « gateway » et « web » sur « docker compose config », SANS construction
# ni démarrage. Aucune valeur secrète n'est affichée : seuls des clés, des booléens et des valeurs non
# secrètes sont comparés.
# Usage (depuis la racine du dépôt) : .github/scripts/gateway-compose-check.sh
# --env-file /dev/null : aucun .env n'est lu ; les clés contrôlées sont retirées de l'environnement, pour
# vérifier les valeurs par défaut de compose.
set -euo pipefail

unset API_GATEWAY_UPSTREAM GATEWAY_LOGIN_LIMIT GATEWAY_LOGIN_LIMIT_ENABLED GATEWAY_LOGIN_LIMIT_MAX_FAILURES_PER_IP

PROJECT="${GATEWAY_COMPOSE_CHECK_PROJECT:-taskora-ci-gateway-cfg}"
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

# 1. Les combinaisons de profils sont valides.
for profiles in "" "--profile gateway" \
  "--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway"; do
  checks=$((checks + 1))
  # shellcheck disable=SC2086 # listes d'options volontairement découpées
  if ! "${DC[@]}" -f docker-compose.yml $profiles config -q > /dev/null; then
    errors=$((errors + 1))
    note "docker compose config invalide : [$profiles]"
  fi
done

cfg="$("${DC[@]}" -f docker-compose.yml --profile gateway config --format json)"
a() { jq -r "$1" <<< "$cfg"; }

# 2. Dormant par défaut.
default_services="$("${DC[@]}" -f docker-compose.yml config --services)"
check "SC-GW-014 : gateway absente sans son profil" "$(grep -cx gateway <<< "$default_services" || true)" "0"
check "SC-GW-014 : profil de la gateway" "$(a '.services.gateway.profiles | join(",")')" "gateway"

# 3. Durcissement du service.
check "non root (user)" "$(a '.services.gateway.user')" "10001"
check "système de fichiers en lecture seule" "$(a '.services.gateway.read_only')" "true"
check "tmpfs sur /tmp seul" "$(a '.services.gateway.tmpfs | join(",") | split(":")[0]')" "/tmp"
check "cap_drop" "$(a '.services.gateway.cap_drop | join(",")')" "ALL"
check "cap_add absent" "$(a '.services.gateway.cap_add // [] | length')" "0"
check "privileged absent" "$(a '.services.gateway.privileged // false')" "false"
check "no-new-privileges" "$(a '.services.gateway.security_opt | join(",")')" "no-new-privileges:true"
check "pids_limit" "$(a '.services.gateway.pids_limit')" "256"
check "SC-GW-022 : mem_limit posé" "$(a '.services.gateway.mem_limit != null')" "true"
check "SC-GW-022 : aucun swap (memswap_limit égal à mem_limit)" "$(a '.services.gateway | .memswap_limit == .mem_limit')" "true"
check "SC-GW-027 : stop_grace_period" "$(a '.services.gateway.stop_grace_period')" "35s"
check "santé sur /actuator/health" "$(a '.services.gateway.healthcheck.test | join(" ") | test("/actuator/health")')" "true"
check "options de la JVM laissées à l'image" "$(a '.services.gateway.environment | has("JAVA_TOOL_OPTIONS")')" "false"

# 4. Réseau, ports, volumes.
check "réseau backend seul" "$(a '.services.gateway.networks | keys | join(",")')" "backend"
check "backend interne" "$(a '.networks.backend.internal')" "true"
check "aucun port publié" "$(a '.services.gateway.ports // [] | length')" "0"
check "network_mode absent" "$(a '.services.gateway.network_mode // ""')" ""
check "volumes : clé publique et amonts, en lecture seule" \
  "$(a '[.services.gateway.volumes[] | "\(.source):\(.target):\(.read_only // false)"] | sort | join(",")')" \
  "jwt_public:/run/taskora/jwt:true,web_upstreams:/etc/taskora-upstreams:true"

# 5. Aucun secret reçu : liste EXACTE des variables, ni env_file, ni secrets, ni configs.
check "noms des variables du service" "$(a '.services.gateway.environment | keys | sort | join(",")')" \
  "GATEWAY_LOGIN_LIMIT_ENABLED,GATEWAY_LOGIN_LIMIT_MAX_FAILURES_PER_IP,GATEWAY_UPSTREAMS_FILE,JWT_PUBLIC_KEY_PATH"
check "aucun env_file" "$(a '.services.gateway.env_file // [] | length')" "0"
check "aucun secret compose" "$(a '.services.gateway.secrets // [] | length')" "0"
check "aucune config compose" "$(a '.services.gateway.configs // [] | length')" "0"
check "chemin du fichier d'amonts" "$(a '.services.gateway.environment.GATEWAY_UPSTREAMS_FILE')" "/etc/taskora-upstreams/upstreams.conf"
check "SC-GW-025 : limite autorisée par la configuration" "$(a '.services.gateway.environment.GATEWAY_LOGIN_LIMIT_ENABLED')" "true"
check "SC-GW-025 : compteur par IP coupé" "$(a '.services.gateway.environment.GATEWAY_LOGIN_LIMIT_MAX_FAILURES_PER_IP')" "0"

# 6. web : sans dépendance vers gateway, clés à « gateway:8080 » et « off » par défaut.
check "SC-GW-020 : web ne dépend pas de gateway" "$(a '.services.web.depends_on // {} | has("gateway")')" "false"
check "SC-GW-015 : API_GATEWAY_UPSTREAM par défaut" "$(a '.services.web.environment.API_GATEWAY_UPSTREAM')" "gateway:8080"
check "SC-GW-015 : GATEWAY_LOGIN_LIMIT par défaut" "$(a '.services.web.environment.GATEWAY_LOGIN_LIMIT')" "off"
check "web écrit le volume des amonts" "$(a '[.services.web.volumes[] | select(.source == "web_upstreams") | .read_only // false] | join(",")')" "false"

if [ "$errors" != 0 ]; then
  echo "gateway-compose-check : $errors contrôle(s) en échec sur $checks."
  exit 1
fi
echo "gateway-compose-check : $checks contrôles réussis (SC-GW-014, 015, 020, 022, 025, 027)."
