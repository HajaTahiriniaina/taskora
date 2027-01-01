#!/usr/bin/env bash
# SC-PROD-202 et SC-PROD-206 : configuration de production résolue par « docker compose config ».
# Aucun conteneur, aucun .env lu (--env-file /dev/null, valeurs factices).
#   - seuls 80 et 443 de Caddy sont publiés, tous profils confondus (sonarqube compris) ;
#   - chaque service a une limite de mémoire et des journaux tournants ;
#   - web ne partage un réseau avec Caddy que sur « edge », adresse fixe de Caddy = adresse de confiance de
#     nginx ;
#   - la pile locale (sans la surcouche) garde ses ports ;
#   - legal.json : un seul montage, en lecture seule, en production comme avec docker-compose.legal.yml.
set -euo pipefail

cd "$(dirname "$0")/../.."

fail=0
bad() {
  echo "::error::$1"
  fail=1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else bad "$1 : « $2 », attendu « $3 »"; fi
}

export TASKORA_DOMAIN=taskora.exemple.test TASKORA_ACME_EMAIL=internal
export TASKORA_PUBLIC_URL=https://taskora.exemple.test TASKORA_LEGAL_FILE=/dev/null
export TASKORA_IMAGE_PREFIX=ghcr.io/exemple/taskora TASKORA_SHA=0000000000000000000000000000000000000000
for name in DB_PASSWORD DB_ROOT_PASSWORD IDENTITY_DB_PASSWORD BOARD_DB_PASSWORD ATTACHMENT_DB_PASSWORD \
  NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD JWT_PASSPHRASE SIGNUP_INVITE_SECRET; do
  export "$name=factice-$name"
done

PROFILES=(--profile identity --profile board --profile attachment --profile notification
  --profile import --profile gateway --profile quality)

LEGAL_MOUNTS='[.services[].volumes[]? | select(.target == "/usr/share/nginx/html/legal.json")
  | "\(.type) \(.source) \(.read_only)"] | join(" ; ")'

for storage in s3 local; do
  files=(-f docker-compose.yml)
  if [ "$storage" = s3 ]; then
    files+=(-f docker-compose.attachment-s3.yml)
  else
    files+=(-f docker-compose.attachment-local.yml)
  fi
  files+=(-f docker-compose.import-egress.yml -f docker-compose.notification-egress.yml -f docker-compose.prod.yml)
  if [ "$storage" = local ]; then files+=(-f docker-compose.prod.attachment-local.yml); fi
  files+=(-f docker-compose.images.yml)

  cfg="$(docker compose --env-file /dev/null "${files[@]}" "${PROFILES[@]}" config --format json)"
  q() { jq -r "$1" <<< "$cfg"; }

  check "[$storage] ports publiés" \
    "$(q '[.services | to_entries[] | .key as $s | .value.ports[]? | "\($s):\(.published)->\(.target)/\(.protocol)"] | sort | join(" ")')" \
    "caddy:443->443/tcp caddy:80->80/tcp"
  # Déploiement par images : plus rien à construire sur le serveur, chaque image portant le SHA demandé
  # figure dans la liste publiée (deploy/build-images.sh).
  check "[$storage] services encore construits sur place" \
    "$(q '[.services | to_entries[] | select(.value.build != null) | .key] | join(" ")')" ""
  published="$(deploy/build-images.sh --list | tr '\n' ' ')"
  for image in $(q '[.services[].image | select(startswith("ghcr.io/exemple/"))] | unique | .[]'); do
    name="${image#ghcr.io/exemple/taskora-}"
    check "[$storage] étiquette de $image" "${name#*:}" "$TASKORA_SHA"
    case " $published" in
      *" ${name%%:*} "*) ;;
      *) bad "[$storage] image ${name%%:*} jamais publiée" ;;
    esac
  done
  check "[$storage] aucun réseau hôte" \
    "$(q '[.services[] | select(.network_mode == "host")] | length')" 0
  check "[$storage] services sans mem_limit" \
    "$(q '[.services | to_entries[] | select((.value.mem_limit // "0" | tostring) == "0") | .key] | join(" ")')" ""
  check "[$storage] services sans journaux tournants" \
    "$(q '[.services | to_entries[] | select(.value.logging.driver != "json-file" or (.value.logging.options["max-size"] // "") == "" or (.value.logging.options["max-file"] // "") == "") | .key] | join(" ")')" ""
  check "[$storage] montages de legal.json" "$(q "$LEGAL_MOUNTS")" "bind /dev/null true"
  check "[$storage] réseaux de Caddy" "$(q '.services.caddy.networks | keys | join(" ")')" edge
  check "[$storage] réseaux de web" "$(q '.services.web.networks | keys | sort | join(" ")')" "backend edge"
  check "[$storage] réseaux de la base" "$(q '.services.database.networks | keys | join(" ")')" backend
  check "[$storage] services sur edge" \
    "$(q '[.services | to_entries[] | select(.value.networks.edge != null or (.value.networks // {} | has("edge"))) | .key] | sort | join(" ")')" \
    "caddy web"
  check "[$storage] adresse de Caddy = adresse de confiance de nginx" \
    "$(q '.services.caddy.networks.edge.ipv4_address')" \
    "$(sed -n 's/^set_real_ip_from \([0-9.]*\);$/\1/p' deploy/nginx/real-ip.conf)"
  # Sans adresse fixe, web démarré avant Caddy pourrait prendre la sienne : Caddy ne démarre plus, et
  # nginx croirait les en-têtes de web lui-même.
  check "[$storage] adresse fixe de web, différente de celle de Caddy" \
    "$(q '.services.web.networks.edge.ipv4_address // "" | . != "" and . != "10.213.80.2"')" true
  check "[$storage] limite de connexion à la création du fichier d'amonts" \
    "$(q '.services.web.environment.GATEWAY_LOGIN_LIMIT')" on
  check "[$storage] limite par IP de la gateway active" \
    "$(q '.services.gateway.environment.GATEWAY_LOGIN_LIMIT_MAX_FAILURES_PER_IP | tonumber > 0')" true
  # Petit serveur (SC-PROD-519) : jamais plus que mesuré par memoire-check.py. Dont 512 Mio pour web, presque tout
  # en cache de fichiers que le noyau reprend (SC-PROD-214).
  check "[$storage] limites des services permanents, 6,5 Gio au plus" \
    "$(q '[.services | to_entries[] | select(.value.restart != "no" and .key != "sonarqube") | .value.mem_limit | tonumber] | add <= 6656 * 1048576')" true
  check "[$storage] montée de version de MariaDB (SC-PROD-523)" "$(q '.services.database.environment.MARIADB_AUTO_UPGRADE')" 1
  check "[$storage] inscription par défaut" "$(q '.services.identity.environment.TASKORA_REGISTRATION')" invitation
  check "[$storage] secret d'invitation d'identity et de board" \
    "$(q '.services.identity.environment.SIGNUP_INVITE_SECRET == .services.board.environment.SIGNUP_INVITE_SECRET')" true
done

# SC-PROD-518 : nom d'hôte prêté par l'hébergeur ou DuckDNS : HSTS pour ce seul nom, sans préchargement.
check "HSTS" "$(sed -n 's/.*Strict-Transport-Security "\(.*\)".*/\1/p' deploy/Caddyfile)" "max-age=31536000"

# Sans la surcouche, la pile locale est inchangée.
cfg="$(docker compose --env-file /dev/null -f docker-compose.yml "${PROFILES[@]}" config --format json)"
check "pile locale : ports publiés" \
  "$(jq -r '[.services | to_entries[] | .key as $s | .value.ports[]? | "\($s):\(.published)"] | sort | join(" ")' <<< "$cfg")" \
  "database:3307 sonarqube:9000 web:8080"
check "pile locale : pas de Caddy" "$(jq -r '.services | has("caddy")' <<< "$cfg")" false
check "pile locale : legal.json non monté" "$(jq -r "$LEGAL_MOUNTS" <<< "$cfg")" ""

# Surcouche locale des informations légales : chemin par défaut, puis chemin donné.
legal_mounts() {
  docker compose --env-file /dev/null -f docker-compose.yml -f docker-compose.legal.yml "${PROFILES[@]}" \
    config --format json | jq -r "$LEGAL_MOUNTS"
}
check "legal.json en local, chemin par défaut" "$(unset TASKORA_LEGAL_FILE; legal_mounts)" "bind $PWD/legal.json true"
check "legal.json en local, chemin donné" "$(legal_mounts)" "bind /dev/null true"

exit "$fail"
