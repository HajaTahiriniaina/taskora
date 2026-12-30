#!/usr/bin/env bash
# SC-IMPORT-036 (docs/ci/requests/import-t0.md IC2, job import-compose-check) : contrôles du service
# compose « import » sur « docker compose config », SANS construction ni démarrage, avec et sans la
# surcouche import-egress. Aucune valeur n'est affichée : seuls des clés, des booléens, des valeurs non
# secrètes et des empreintes sont comparés.
# Usage (depuis la racine du dépôt) : .github/scripts/import-compose-check.sh
# --env-file /dev/null : aucun .env n'est lu (valeurs par défaut de compose ou environnement du job).
set -euo pipefail

PROJECT="${IMPORT_COMPOSE_CHECK_PROJECT:-taskora-ci-import-cfg}"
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
json() { "${DC[@]}" -f docker-compose.yml "$@" --profile import config --format json; }

# 1. Les combinaisons de surcouches et de profils sont valides.
for combo in "" "-f docker-compose.import-egress.yml" \
  "-f docker-compose.import-egress.yml -f docker-compose.notification-egress.yml"; do
  for profiles in "--profile import" "--profile identity --profile board --profile attachment --profile notification --profile import"; do
    checks=$((checks + 1))
    # shellcheck disable=SC2086 # listes d'options volontairement découpées
    if ! "${DC[@]}" -f docker-compose.yml $combo $profiles config -q > /dev/null; then
      errors=$((errors + 1))
      note "docker compose config invalide : [$combo] [$profiles]"
    fi
  done
done

# 2. Conditions communes, avec et sans la surcouche d'egress.
a() { jq -r "$1" <<< "$cfg"; }
hardening() { # libellé de la combinaison
  check "$1 : non root (user)" "$(a .services.import.user)" "10005:10005"
  check "$1 : système de fichiers en lecture seule" "$(a .services.import.read_only)" "true"
  check "$1 : tmpfs /tmp borné à 210m" "$(a '.services.import.tmpfs | join(",")')" "/tmp:size=210m"
  check "$1 : mem_limit 1536m" "$(a .services.import.mem_limit)" "1610612736"
  check "$1 : aucun swap (memswap_limit égal à mem_limit)" "$(a '.services.import | .memswap_limit == .mem_limit')" "true"
  check "$1 : cap_drop" "$(a '.services.import.cap_drop | join(",")')" "ALL"
  check "$1 : cap_add absent" "$(a '.services.import.cap_add // [] | length')" "0"
  check "$1 : privileged absent" "$(a '.services.import.privileged // false')" "false"
  check "$1 : no-new-privileges" "$(a '.services.import.security_opt | join(",")')" "no-new-privileges:true"
  check "$1 : pids_limit" "$(a .services.import.pids_limit)" "256"
  check "$1 : aucun port publié" "$(a '.services.import.ports // [] | length')" "0"
  check "$1 : jwt_public en lecture seule, seul volume" "$(a '[.services.import.volumes[] | "\(.source):\(.target):\(.read_only)"] | join(",")')" "jwt_public:/run/taskora/jwt:true"
  check "$1 : aucun env_file" "$(a '.services.import.env_file // [] | length')" "0"
  check "$1 : aucune variable interdite (I-ADR-6)" "$(a '[.services.import.environment | keys[] | select(IN("INTERNAL_API_SECRET","INTERNAL_SECRET_BOARD_TO_SYMFONY","INTERNAL_SECRET_IDENTITY_TO_BOARD","INTERNAL_SECRET_BOARD_TO_ATTACHMENT","INTERNAL_SECRET_BOARD_TO_NOTIFICATION","JWT_PASSPHRASE","JWT_SECRET_KEY","JWT_PRIVATE_KEY_PATH","VAPID_PRIVATE_KEY","APP_SECRET","DATABASE_URL") or test("^(AWS|STORAGE|TRELLO)_"))] | length')" "0"
  check "$1 : santé sur le port de gestion 8092" "$(a '.services.import.healthcheck.test | join(" ") | test("/dev/tcp/127.0.0.1/8092")')" "true"
  check "$1 : 8088 non publiée" "$(a '[.services.web.ports[]? | select(.target == 8088)] | length')" "0"
}

cfg="$(json)"
hardening "base"
check "base : réseau backend seul" "$(a '.services.import.networks | keys | join(",")')" "backend"
check "base : backend interne" "$(a .networks.backend.internal)" "true"
check "base : pas de réseau import-egress" "$(a '.networks | has("import-egress")')" "false"
check "noms des variables du service" "$(a '.services.import.environment | keys | sort | join(",")')" \
  "ATTACHMENT_INTERNAL_URL,BOARD_INTERNAL_URL,IMPORT_DB_PASSWORD,IMPORT_DB_URL,IMPORT_DB_USER,IMPORT_ROUTING_MARKER,INTERNAL_SECRET_IMPORT_TO_ATTACHMENT,INTERNAL_SECRET_IMPORT_TO_BOARD,JWT_PUBLIC_KEY_PATH,LEGACY_ZONE"
check "jwt-public : profil import" "$(a '.services["jwt-public"].profiles | index("import") != null')" "true"
check "db-init : profil import" "$(a '.services["db-init"].profiles | index("import") != null')" "true"
check "database et db-init reçoivent IMPORT_DB_PASSWORD" "$(a '[.services.database.environment, .services["db-init"].environment | has("IMPORT_DB_PASSWORD")] | all')" "true"
check "web reçoit IMPORT_T1 et IMPORT_T2 (défaut import:8080)" "$(a '.services.web.environment | "\(.IMPORT_T1_UPSTREAM) \(.IMPORT_T2_UPSTREAM)"')" "import:8080 import:8080"

cfg="$(json -f docker-compose.import-egress.yml)"
hardening "egress"
check "egress : réseaux" "$(a '.services.import.networks | keys | sort | join(",")')" "backend,import-egress"
check "egress : import-egress non interne" "$(a '.networks["import-egress"].internal // false')" "false"
check "egress : seul import sur import-egress" "$(a '[.services | to_entries[] | select((.value.networks // {}) | has("import-egress")) | .key] | join(",")')" "import"

# 3. Sans profil import : le service n'existe pas.
cfg="$("${DC[@]}" -f docker-compose.yml config --format json)"
check "profil import inactif par défaut" "$(a '[.services | keys[] | select(IN("import","jwt-public"))] | length')" "0"
unset cfg

# 4. La définition des autres services ne change pas quand les variables IMPORT_* varient
#    (IMPORT_DB_PASSWORD excepté : database et db-init le reçoivent). Empreintes seulement. Seule autre
#    exception, nommée (T1) : board reçoit INTERNAL_SECRET_IMPORT_TO_BOARD, et rien d'autre ; (T2)
#    attachment reçoit INTERNAL_SECRET_IMPORT_TO_ATTACHMENT, et rien d'autre.
all=(-f docker-compose.yml --profile identity --profile board --profile attachment --profile notification --profile import)
for svc in identity board attachment notification database web db-init converter; do
  ref="$("${DC[@]}" "${all[@]}" config --hash "$svc")"
  for variant in IMPORT_T1_UPSTREAM=variante:1 IMPORT_T2_UPSTREAM=variante:1 IMPORT_ROUTING_MARKER=on \
    INTERNAL_SECRET_IMPORT_TO_BOARD=variante INTERNAL_SECRET_IMPORT_TO_ATTACHMENT=variante; do
    case "$svc:$variant" in
      # web lit les amonts initiaux (fichier persistant d'un volume neuf seulement) : variation attendue.
      web:IMPORT_T*) continue ;;
      # Contrôlé exactement au §5 (T1).
      board:INTERNAL_SECRET_IMPORT_TO_BOARD=*) continue ;;
      # Contrôlé exactement au §6 (T2).
      attachment:INTERNAL_SECRET_IMPORT_TO_ATTACHMENT=*) continue ;;
    esac
    check "$svc inchangé avec $variant" "$(env "$variant" "${DC[@]}" "${all[@]}" config --hash "$svc")" "$ref"
  done
done

# 5. T1 : board reçoit le secret d'import, seule différence de sa définition ; aucun autre IMPORT_* ;
#    droit INSERT sur trello_import_file fermé par défaut. Booléens et noms seulement.
board_json() { "${DC[@]}" "${all[@]}" config --format json | jq -cS '.services.board'; }
ref="$(INTERNAL_SECRET_IMPORT_TO_BOARD='' board_json)"
with="$(INTERNAL_SECRET_IMPORT_TO_BOARD=variante board_json)"
check "board : secret d'import vide par défaut" "$(jq -r '.environment.INTERNAL_SECRET_IMPORT_TO_BOARD == ""' <<< "$ref")" "true"
check "board : reçoit INTERNAL_SECRET_IMPORT_TO_BOARD" "$(jq -r '.environment.INTERNAL_SECRET_IMPORT_TO_BOARD == "variante"' <<< "$with")" "true"
check "board : rien d'autre ne change avec ce secret" \
  "$(jq -cS 'del(.environment.INTERNAL_SECRET_IMPORT_TO_BOARD)' <<< "$with" | sha256sum)" \
  "$(jq -cS 'del(.environment.INTERNAL_SECRET_IMPORT_TO_BOARD)' <<< "$ref" | sha256sum)"
check "board : aucune autre variable IMPORT_*" \
  "$(jq -r '[.environment | keys[] | select(test("IMPORT")) ] | join(",")' <<< "$with")" "INTERNAL_SECRET_IMPORT_TO_BOARD"
cfg="$(BOARD_GRANT_TRELLO_IMPORT='' "${DC[@]}" "${all[@]}" config --format json)"
for svc in database db-init; do
  check "$svc : BOARD_GRANT_TRELLO_IMPORT off par défaut" "$(a ".services[\"$svc\"].environment.BOARD_GRANT_TRELLO_IMPORT")" "off"
done
unset cfg ref with

# 6. T2 : attachment reçoit le secret d'import, seule différence de sa définition ; aucun autre IMPORT_* ;
#    droits SQL de la copie fermés par défaut.
attachment_json() { "${DC[@]}" "${all[@]}" config --format json | jq -cS '.services.attachment'; }
ref="$(INTERNAL_SECRET_IMPORT_TO_ATTACHMENT='' attachment_json)"
with="$(INTERNAL_SECRET_IMPORT_TO_ATTACHMENT=variante attachment_json)"
check "attachment : secret d'import vide par défaut" "$(jq -r '.environment.INTERNAL_SECRET_IMPORT_TO_ATTACHMENT == ""' <<< "$ref")" "true"
check "attachment : reçoit INTERNAL_SECRET_IMPORT_TO_ATTACHMENT" "$(jq -r '.environment.INTERNAL_SECRET_IMPORT_TO_ATTACHMENT == "variante"' <<< "$with")" "true"
check "attachment : rien d'autre ne change avec ce secret" \
  "$(jq -cS 'del(.environment.INTERNAL_SECRET_IMPORT_TO_ATTACHMENT)' <<< "$with" | sha256sum)" \
  "$(jq -cS 'del(.environment.INTERNAL_SECRET_IMPORT_TO_ATTACHMENT)' <<< "$ref" | sha256sum)"
check "attachment : aucune autre variable IMPORT_*" \
  "$(jq -r '[.environment | keys[] | select(test("IMPORT")) ] | join(",")' <<< "$with")" "INTERNAL_SECRET_IMPORT_TO_ATTACHMENT"
cfg="$(ATTACHMENT_GRANT_TRELLO_FILES='' "${DC[@]}" "${all[@]}" config --format json)"
for svc in database db-init; do
  check "$svc : ATTACHMENT_GRANT_TRELLO_FILES off par défaut" "$(a ".services[\"$svc\"].environment.ATTACHMENT_GRANT_TRELLO_FILES")" "off"
done
unset cfg ref with

echo "import-compose-check : $checks contrôles, $errors en échec."
[ "$errors" -eq 0 ]
