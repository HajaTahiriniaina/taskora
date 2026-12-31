#!/usr/bin/env bash
# Contrôles compose qui étaient dans board-compat (U14, purge de la corbeille), plus ceux du retrait de
# Symfony (phase 8 §1.1 et §2) : sur « docker compose config », sans construction ni démarrage, sans PHP.
# Aucune valeur secrète n'est affichée : valeurs de contrôle posées ici, seules des empreintes sont comparées.
# Usage (depuis la racine du dépôt) : .github/scripts/retrait-compose-check.sh
set -euo pipefail

DC=(docker compose --env-file /dev/null -p taskora-ci-retrait-cfg)
ALL=(--profile identity --profile board --profile attachment --profile notification --profile import --profile gateway)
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
for v in $(compgen -v | grep -E '_UPSTREAM$|^IDENTITY_WRITE_FREEZE$|^TRASH_PURGE_OWNER$|^INVITATION_CLAIM_|^INTERNAL_|^SYMFONY_' || true); do unset "$v"; done

cfg="$("${DC[@]}" "${ALL[@]}" config --format json)"
a() { jq -r "$1" <<< "$cfg"; }

# 1. Symfony retiré.
check "aucun service api" "$(a '.services | has("api")')" "false"
check "aucune construction depuis backend/" "$(a '[.services[] | select((.build.context // "") | endswith("/backend"))] | length')" "0"
check "aucun service n'attend api" "$(a '[.services[] | select((.depends_on // {}) | has("api"))] | length')" "0"
check "8081 non publiée" "$(a '[.services[].ports[]? | select(.published == "8081")] | length')" "0"
# 2. Défauts Java de web.
check "web ne reçoit que les trois clés d'amonts (D-AMONTS-FIXES, gel retiré)" \
  "$(a '.services.web.environment | keys | sort | join(",")')" "API_GATEWAY_UPSTREAM,GATEWAY_LOGIN_LIMIT,TRASH_PURGE_OWNER"
check "API_GATEWAY_UPSTREAM par défaut" "$(a .services.web.environment.API_GATEWAY_UPSTREAM)" "gateway:8080"
check "TRASH_PURGE_OWNER par défaut" "$(a .services.web.environment.TRASH_PURGE_OWNER)" "board"
# 3. Clés JWT.
check "jwt-keys : aucun réseau" "$(a '.services["jwt-keys"].network_mode')" "none"
check "seul jwt-keys écrit jwt_keys" \
  "$(a '[.services | to_entries[] | select([.value.volumes[]? | select(.source == "jwt_keys" and (.read_only // false) == false)] | length > 0) | .key] | join(",")')" "jwt-keys"
for s in identity board jwt-public; do
  check "$s attend jwt-keys" "$(a ".services[\"$s\"].depends_on[\"jwt-keys\"].condition")" "service_completed_successfully"
done
# uploads n'est monté que par la surcouche attachment-local (stockage local) : sans elle, compose ne le rend pas.
local_="$("${DC[@]}" -f docker-compose.yml -f docker-compose.attachment-local.yml "${ALL[@]}" config --format json)"
check "volumes gardés (noms)" "$(jq -r '[.volumes | keys[] | select(. == "db_data" or . == "jwt_keys" or . == "uploads" or . == "web_upstreams")] | sort | join(",")' <<< "$local_")" "db_data,jwt_keys,uploads,web_upstreams"

# 4. U14 : identity ne référence aucune variable de bascule.
hash() { "${DC[@]}" "${ALL[@]}" config --hash identity; }
ref="$(hash)"
for variant in BOARD_T1_UPSTREAM=api:80 TRASH_PURGE_OWNER=none IDENTITY_UPSTREAM=x:1 IDENTITY_WRITE_FREEZE=on \
  BOARD_PURGE_ENABLED=off BOARD_GRANT_COMMENT_FILES=on; do
  check "identity inchangé avec $variant" "$(export "${variant?}"; hash)" "$ref"
done
check "INVITATION_CLAIM_URL" "$(a .services.identity.environment.INVITATION_CLAIM_URL)" "http://web:8088"
claim() { "${DC[@]}" "${ALL[@]}" config --format json | jq -r .services.identity.environment.INVITATION_CLAIM_SECRET; }
check "secret du claim" "$(INTERNAL_SECRET_IDENTITY_TO_BOARD=sonde-board INTERNAL_API_SECRET=sonde-api claim)" "sonde-board"
# R6 : plus aucun repli ni variable de Symfony ; une ancienne variable encore posée est sans effet.
check "aucun repli du secret du claim" "$(INTERNAL_SECRET_IDENTITY_TO_BOARD='' INTERNAL_API_SECRET=sonde-api claim)" ""
check "aucun service ne reçoit une variable de Symfony" \
  "$(a '[.services[].environment // {} | keys[] | select(IN("SYMFONY_INTERNAL_URL","INTERNAL_API_SECRET","INTERNAL_SECRET_BOARD_TO_SYMFONY","APP_SECRET"))] | length')" "0"
tous="$("${DC[@]}" "${ALL[@]}" config --hash '*' | sort)"
for variant in SYMFONY_INTERNAL_URL=http://x:1 INTERNAL_API_SECRET=sonde INTERNAL_SECRET_BOARD_TO_SYMFONY=sonde; do
  check "aucun service changé avec ${variant%%=*}" "$(export "${variant?}"; "${DC[@]}" "${ALL[@]}" config --hash '*' | sort)" "$tous"
done

# D-AMONTS-FIXES : un .env qui porte encore les clés supprimées (adresses, gel), même à api:80, ne change
# aucun service.
supprimees=(IDENTITY_UPSTREAM BOARD_T1_UPSTREAM BOARD_T2_UPSTREAM BOARD_T3_UPSTREAM BOARD_T4_UPSTREAM BOARD_T5_UPSTREAM
  ATTACHMENT_T1_UPSTREAM ATTACHMENT_T2_UPSTREAM ATTACHMENT_T3_UPSTREAM ATTACHMENT_T4_UPSTREAM NOTIFICATION_T1_UPSTREAM
  NOTIFICATION_T2_UPSTREAM NOTIFICATION_T3_UPSTREAM IMPORT_T1_UPSTREAM IMPORT_T2_UPSTREAM
  IDENTITY_WRITE_FREEZE)
for v in "${supprimees[@]}"; do
  check "aucun service changé avec $v=api:80" "$(export "$v=api:80"; "${DC[@]}" "${ALL[@]}" config --hash '*' | sort)" "$tous"
done

# 5. Purge planifiée : board lit l'interrupteur, en lecture seule.
check "board monte web_upstreams en lecture seule" \
  "$(a '[.services.board.volumes[] | select(.source == "web_upstreams" and .target == "/run/taskora-switches" and .read_only == true)] | length')" "1"
check "BOARD_PURGE_SWITCH_FILE" "$(a .services.board.environment.BOARD_PURGE_SWITCH_FILE)" "/run/taskora-switches/upstreams.conf"
check "8088 non publiée" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"
dev="$("${DC[@]}" -f docker-compose.yml -f docker-compose.board-dev.yml "${ALL[@]}" config --format json)"
check "board-dev publie 8088 sur 127.0.0.1 seulement" "$(jq -r '[.services.web.ports[]? | select(.target == 8088) | .host_ip] | join(",")' <<< "$dev")" "127.0.0.1"

# Inscription (SC-PROD-105, 106) : invitation par défaut, secret sans valeur par défaut, le même pour les deux.
check "inscription sur invitation par défaut" "$(a .services.identity.environment.TASKORA_REGISTRATION)" "invitation"
check "secret d'inscription sans valeur par défaut" \
  "$(a '[.services.identity, .services.board | .environment.SIGNUP_INVITE_SECRET] | join(",")')" ","
secret_inscription="$(SIGNUP_INVITE_SECRET=sonde-inscription "${DC[@]}" "${ALL[@]}" config --format json \
  | jq -r '[.services[] | .environment.SIGNUP_INVITE_SECRET? // empty] | join(",")')"
check "secret d'inscription : identity et board seulement" "$secret_inscription" "sonde-inscription,sonde-inscription"

# 6. .env.example : installation neuve complète.
neuf="$(docker compose --env-file .env.example -p taskora-ci-retrait-cfg config --format json)"
n() { jq -r "$1" <<< "$neuf"; }
check ".env.example : services démarrés" \
  "$(n '[.services | keys[] | select(. == "gateway" or . == "identity" or . == "board" or . == "attachment" or . == "notification" or . == "import")] | length')" "6"
check ".env.example : adresse des notifications" "$(n .services.board.environment.NOTIFICATION_INTERNAL_URL)" "http://web:8088"
check ".env.example : adresse du stockage" "$(n .services.board.environment.STORAGE_INTERNAL_URL)" "http://web:8088"
check ".env.example : droits de db-init" \
  "$(n '.services["db-init"].environment | [.BOARD_GRANT_COMMENT_FILES, .BOARD_GRANT_TRELLO_IMPORT, .ATTACHMENT_GRANT_TRELLO_FILES] | join(",")')" "on,on,on"

echo "retrait-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
