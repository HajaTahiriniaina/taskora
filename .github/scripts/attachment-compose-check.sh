#!/usr/bin/env bash
# SC-ATTACH-033 (docs/ci/requests/backend.md AT2, job attachment-compose-check) : contrôles du service
# compose « attachment » sur « docker compose config », SANS construction ni démarrage, avec et sans
# les surcouches attachment-s3, attachment-local, attachment-dev et attachment-ci. Aucune valeur n'est
# affichée : seules des clés, des booléens et des empreintes sont comparés.
# Usage (depuis la racine du dépôt) : .github/scripts/attachment-compose-check.sh
# --env-file /dev/null : aucun .env n'est lu (valeurs par défaut de compose ou environnement du job).
set -euo pipefail

PROJECT="${ATTACHMENT_COMPOSE_CHECK_PROJECT:-taskora-ci-attachment-cfg}"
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
# Référence des points 5 et 6 : ni secret ni adresse du port de stockage hérités de l'environnement.
unset INTERNAL_SECRET_BOARD_TO_ATTACHMENT STORAGE_INTERNAL_URL
json() { "${DC[@]}" -f docker-compose.yml "$@" --profile attachment config --format json; }

# 1. Toutes les combinaisons de surcouches et de profils sont valides.
for combo in "" "-f docker-compose.attachment-s3.yml" "-f docker-compose.attachment-local.yml" \
  "-f docker-compose.attachment-dev.yml" "-f docker-compose.attachment-s3.yml -f docker-compose.attachment-dev.yml" \
  "-f docker-compose.board-dev.yml -f docker-compose.attachment-dev.yml -f docker-compose.attachment-ci.yml" \
  "-f docker-compose.board-dev.yml -f docker-compose.attachment-dev.yml -f docker-compose.attachment-ci.yml -f docker-compose.attachment-local.yml" \
  "-f docker-compose.identity-dev.yml" "-f docker-compose.board-dev.yml"; do
  for profiles in "" "--profile attachment" "--profile identity --profile board --profile attachment" "--profile quality"; do
    checks=$((checks + 1))
    # shellcheck disable=SC2086 # listes d'options volontairement découpées
    if ! "${DC[@]}" -f docker-compose.yml $combo $profiles config -q > /dev/null; then
      errors=$((errors + 1))
      note "docker compose config invalide : [$combo] [$profiles]"
    fi
  done
done

# 2. Service attachment sans surcouche.
cfg="$(json)"
a() { jq -r "$1" <<< "$cfg"; }
check "non root (user)" "$(a .services.attachment.user)" "10003:10003"
check "système de fichiers en lecture seule" "$(a .services.attachment.read_only)" "true"
check "aucun tmpfs (dossier temporaire sur disque)" "$(a '.services.attachment.tmpfs // "absent"')" "absent"
check "/tmp sur le volume disque attachment_tmp" "$(a '[.services.attachment.volumes[] | select(.target=="/tmp") | "\(.type):\(.source)"] | join(",")')" "volume:attachment_tmp"
check "mem_limit 1g" "$(a .services.attachment.mem_limit)" "1073741824"
check "cap_drop" "$(a '.services.attachment.cap_drop | join(",")')" "ALL"
check "cap_add absent" "$(a '.services.attachment.cap_add // [] | length')" "0"
check "no-new-privileges" "$(a '.services.attachment.security_opt | join(",")')" "no-new-privileges:true"
check "pids_limit" "$(a .services.attachment.pids_limit)" "256"
check "réseaux sans surcouche" "$(a '.services.attachment.networks | keys | join(",")')" "backend,converter"
check "aucun port publié" "$(a '.services.attachment.ports // [] | length')" "0"
check "uploads non monté sans surcouche locale" "$(a '[.services.attachment.volumes[] | select(.source=="uploads")] | length')" "0"
check "jwt_keys jamais monté" "$(a '[.services.attachment.volumes[] | select(.source=="jwt_keys")] | length')" "0"
check "jwt_public en lecture seule" "$(a '[.services.attachment.volumes[] | select(.source=="jwt_public" and .target=="/run/taskora/jwt" and .read_only==true)] | length')" "1"
check "aucun env_file" "$(a '.services.attachment.env_file // [] | length')" "0"
check "aucun secret d'un autre service" "$(a '[.services.attachment.environment | keys[] | select(IN("INTERNAL_API_SECRET","INTERNAL_SECRET_BOARD_TO_SYMFONY","INTERNAL_SECRET_IDENTITY_TO_BOARD","JWT_PASSPHRASE","JWT_SECRET_KEY","APP_SECRET","DATABASE_URL"))] | length')" "0"
check "santé sur le port de gestion 8091" "$(a '.services.attachment.healthcheck.test | join(" ") | test("/dev/tcp/127.0.0.1/8091")')" "true"
check "jwt-public : aucun réseau" "$(a '.services["jwt-public"].network_mode')" "none"
check "jwt-public : lecture seule de jwt_keys" "$(a '[.services["jwt-public"].volumes[] | select(.source=="jwt_keys" and .read_only==true)] | length')" "1"
check "db-init : profil attachment" "$(a '.services["db-init"].profiles | index("attachment") != null')" "true"
check "database et db-init reçoivent ATTACHMENT_DB_PASSWORD" "$(a '[.services.database.environment, .services["db-init"].environment | has("ATTACHMENT_DB_PASSWORD")] | all')" "true"
check "amonts ATTACHMENT_T1..T4 de web" "$(a '[.services.web.environment | to_entries[] | select(.key|test("^ATTACHMENT_T[1-4]_UPSTREAM$")) | .value] | "\(length):\(unique | join(","))"')" "4:api:80"
check "8088 non publiée par docker-compose.yml" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"

# 3. Surcouches.
cfg="$(json -f docker-compose.attachment-s3.yml)"
check "s3 : réseaux" "$(a '.services.attachment.networks | keys | join(",")')" "backend,converter,storage_egress"
check "s3 : storage_egress non interne" "$(a '.networks.storage_egress.internal // false')" "false"
check "s3 : seul attachment sur storage_egress" "$(a '[.services | to_entries[] | select((.value.networks // {}) | has("storage_egress")) | .key] | join(",")')" "attachment"
check "s3 : uploads non monté" "$(a '[.services.attachment.volumes[] | select(.source=="uploads")] | length')" "0"
cfg="$(json -f docker-compose.attachment-local.yml)"
check "local : uploads monté sur /srv/uploads" "$(a '[.services.attachment.volumes[] | select(.source=="uploads" and .target=="/srv/uploads")] | length')" "1"
check "local : réseaux inchangés" "$(a '.services.attachment.networks | keys | join(",")')" "backend,converter"
check "local : ACL avant attachment" "$(a '.services.attachment.depends_on["uploads-acl"].condition')" "service_completed_successfully"
check "local : uploads-acl sans réseau" "$(a '.services["uploads-acl"].network_mode')" "none"
check "local : uploads-acl capacités" "$(a '[.services["uploads-acl"].cap_drop, (.services["uploads-acl"].cap_add | sort)] | map(join(",")) | join(" ; ")')" "ALL ; DAC_READ_SEARCH,FOWNER"
cfg="$(json -f docker-compose.attachment-dev.yml)"
check "dev : 8080 publié sur 127.0.0.1:8084 seulement" "$(a '[.services.attachment.ports[] | "\(.host_ip):\(.published):\(.target)"] | join(",")')" "127.0.0.1:8084:8080"
check "dev : 8091 jamais publié" "$(a '[.services.attachment.ports[] | select(.target == 8091)] | length')" "0"
check "dev : 8088 non publiée par les surcouches attachment" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"
cfg="$(json -f docker-compose.attachment-s3.yml -f docker-compose.attachment-local.yml -f docker-compose.attachment-dev.yml)"
check "toutes surcouches : 8088 non publiée" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"
check "toutes surcouches : user, read_only, mem_limit inchangés" "$(a '[.services.attachment.user, .services.attachment.read_only, .services.attachment.mem_limit] | map(tostring) | join(" ")')" "10003:10003 true 1073741824"

# 4. Sans profil attachment : aucun service du profil.
cfg="$("${DC[@]}" -f docker-compose.yml config --format json)"
check "profil attachment inactif par défaut" "$(a '[.services | keys[] | select(IN("attachment","jwt-public","uploads-acl","s3"))] | length')" "0"
unset cfg

# 5. U14 et R-ATT9 : la définition des autres services ne change pas quand les variables ATTACHMENT_*
#    (ou la clé AWS d'attachment) varient. Empreintes seulement, aucune valeur affichée.
#    Exception T4 (D-ATT-T4-1) : « api » reçoit INTERNAL_SECRET_BOARD_TO_ATTACHMENT, et elle seule change
#    chez lui (vérifié ci-dessous ; porteurs exacts au point 6).
all=(-f docker-compose.yml --profile identity --profile board --profile attachment)
for svc in identity board api database web db-init converter; do
  ref="$("${DC[@]}" "${all[@]}" config --hash "$svc")"
  for variant in ATTACHMENT_T1_UPSTREAM=attachment:8080 ATTACHMENT_T4_UPSTREAM=attachment:8080 ATTACHMENT_ROUTING_MARKER=on \
    ATTACHMENT_AWS_ACCESS_KEY_ID=variante ATTACHMENT_AWS_SECRET_ACCESS_KEY=variante STORAGE_DRIVER=s3 AWS_S3_BUCKET=variante \
    INTERNAL_SECRET_BOARD_TO_ATTACHMENT=variante ATTACHMENT_UPLOAD_CONCURRENCY=2; do
    case "$svc:$variant" in
      # web lit les amonts initiaux (fichier persistant d'un volume neuf seulement) : variation attendue.
      web:ATTACHMENT_T*) continue ;;
      api:INTERNAL_SECRET_BOARD_TO_ATTACHMENT=*) continue ;;
    esac
    check "$svc inchangé avec $variant" "$(env "$variant" "${DC[@]}" "${all[@]}" config --hash "$svc")" "$ref"
  done
done

without_secret() { jq -S 'del(.services.api.environment.INTERNAL_SECRET_BOARD_TO_ATTACHMENT) | .services.api' | cksum; }
check "api : seul le second secret de stockage varie" \
  "$(INTERNAL_SECRET_BOARD_TO_ATTACHMENT=variante "${DC[@]}" "${all[@]}" config --format json | without_secret)" \
  "$("${DC[@]}" "${all[@]}" config --format json | without_secret)"

# 6. T4 (A-ATT-26) : porteurs exacts du secret et de l'adresse fixe du port de stockage, dans les quatre
#    états. Seuls des noms de services et des booléens sont comparés.
carriers() { # nom de variable → services où elle est non vide
  jq -r --arg v "$1" '[.services | to_entries[] | select((.value.environment[$v] // "") != "") | .key] | sort | join(",")'
}
declared() { jq -r --arg v "$1" '[.services | to_entries[] | select((.value.environment // {}) | has($v)) | .key] | sort | join(",")'; }
state() { # libellé, secret, adresse, porteurs attendus du secret, porteurs attendus de l'adresse
  local cfg6
  cfg6="$(INTERNAL_SECRET_BOARD_TO_ATTACHMENT="$2" STORAGE_INTERNAL_URL="$3" "${DC[@]}" "${all[@]}" config --format json)"
  check "T4 $1 : porteurs du secret" "$(carriers INTERNAL_SECRET_BOARD_TO_ATTACHMENT <<< "$cfg6")" "$4"
  check "T4 $1 : porteurs de l'adresse" "$(carriers STORAGE_INTERNAL_URL <<< "$cfg6")" "$5"
  check "T4 $1 : services déclarant le secret" "$(declared INTERNAL_SECRET_BOARD_TO_ATTACHMENT <<< "$cfg6")" "api,attachment,board"
  check "T4 $1 : services déclarant l'adresse" "$(declared STORAGE_INTERNAL_URL <<< "$cfg6")" "board"
}
state "à vide" "" "" "" ""
state "secret seul" variante "" "api,attachment" ""
state "adresse seule" "" http://web:8088 "" "board"
state "secret et adresse" variante http://web:8088 "api,attachment,board" "board"
for svc in identity api database web db-init converter attachment; do
  check "$svc inchangé avec STORAGE_INTERNAL_URL" \
    "$(STORAGE_INTERNAL_URL=http://web:8088 "${DC[@]}" "${all[@]}" config --hash "$svc")" \
    "$("${DC[@]}" "${all[@]}" config --hash "$svc")"
done

echo "attachment-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
