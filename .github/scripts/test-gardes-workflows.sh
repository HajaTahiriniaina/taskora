#!/bin/bash
# Gardes des workflows, sans Docker ni secret : .env.example déclenche la zone des contrôles (ci.yml), et le journal
# des services en échec (controles.yml) n'est jamais affiché s'il porte un secret. Repris tel quel des gardes du
# retrait de Symfony. Usage : test-gardes-workflows.sh ; code 0 si tout est vert.
# shellcheck disable=SC2016 # variables développées par le script joué
# shellcheck disable=SC2015 # « test && ok || bad » : ok et bad réussissent toujours
set -u -o pipefail
T=$(mktemp -d) || exit 1
trap 'rm -rf "${T:?}"' EXIT
mkdir -p "$T/shims"
W="$(cd "$(dirname "$0")/../workflows" && pwd)"
N=0
K=0
ok() { N=$((N + 1)); }
bad() { K=$((K + 1)); echo "ECHEC $1"; }
expect() { [ "$2" = "$3" ] && ok || bad "$1 : « $2 », attendu « $3 »"; }
dit() { case "$2" in *"$3"*) ok ;; *) bad "$1 : « $3 » absent" ;; esac; }
tait() { case "$2" in *"$3"*) bad "$1 : « $3 » présent" ;; *) ok ;; esac; }

re=$(sed -n "s/^ *controles=\"\$(match '\(.*\)')\"\$/\1/p" "$W/ci.yml")
expect ".env.example déclenche les contrôles" "$([ -n "$re" ] && grep -E "$re" <<< .env.example)" .env.example
# Un fichier du dépôt lu par les tests d'un service déclenche ce service : sinon le modifier seul casse main sans que
# la PR le voie (frontend/nginx.conf, lu par board).
R="$(cd "$(dirname "$0")/../.." && pwd)"
for service in identity board attachment notification import gateway; do
  dir="services/$service-service"
  zone="${service}_service"
  [ "$service" != gateway ] || { dir=services/gateway; zone=gateway; }
  re=$(sed -n "s/^ *$zone=\"\$(match '\(.*\)')\"\$/\1/p" "$W/ci.yml")
  [ -n "$re" ] && ok || bad "zone $zone illisible dans ci.yml"
  lus=$(grep -rhoE '"\.\./\.\./[A-Za-z0-9_./-]+"' "$R/$dir/src/test/java" | sed 's#^"\.\./\.\./##; s#"$##' | sort -u)
  for lu in $lus; do
    [ -e "$R/$lu" ] || continue # chemin d'attaque d'un test, pas un fichier du dépôt
    expect "$lu, lu par les tests de $service, le déclenche" "$(grep -E "$re" <<< "$lu")" "$lu"
  done
done
re=$(sed -n "s/^ *gateway=\"\$(match '\(.*\)')\"\$/\1/p" "$W/ci.yml")
for lu in frontend/nginx.conf frontend/docker/taskora-upstream docs/contracts/openapi/board-service.yaml; do
  expect "$lu, lu par les tests de gateway, le déclenche" "$(grep -E "$re" <<< "$lu")" "$lu"
done
awk '/- name: Journaux des services Java en échec/ { f = 1 }
  f && /^        run:/ { sub(/^        run: *\|?/, ""); print; g = 1; next }
  g && /^          / { print substr($0, 11); next }
  g && NF { exit }' "$W/controles.yml" > "$T/journal-ci.sh"
printf '#!/bin/sh\necho "ligne de journal ${FUITE:-sans rien}"\n' > "$T/shims/compose-journal"
chmod +x "$T/shims/compose-journal"
journal_ci() { # journal_ci [valeur que le journal porte]
  local n e=()
  for n in INTERNAL_API_SECRET JWT_PASSPHRASE INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT \
    INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY IMPORT_DB_PASSWORD BOARD_DB_PASSWORD \
    IDENTITY_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD; do e+=("$n=secret-factice-$n"); done
  O=$(env -i PATH=/usr/bin:/bin RUNNER_TEMP="$T" COMPOSE="$T/shims/compose-journal" FUITE="${1:-}" "${e[@]}" \
    /bin/bash -eo pipefail "$T/journal-ci.sh" 2>&1)
  R=$?
}
journal_ci
expect "journal sans secret : code" "$R" 0
dit "journal sans secret : affiché" "$O" "ligne de journal"
for n in DB_ROOT_PASSWORD INTERNAL_API_SECRET; do
  journal_ci "secret-factice-$n"
  expect "journal avec $n : code" "$R" 1
  tait "journal avec $n : valeur jamais affichée" "$O" "secret-factice"
done

echo "gardes des workflows : $N OK, $K échec(s)"
# 31 gardes le 01/01/2027. Un fichier lu en plus par un test en ajoute ; moins, c'est une garde qui n'est plus jouée.
[ "$K" = 0 ] && [ "$N" -ge 31 ]
