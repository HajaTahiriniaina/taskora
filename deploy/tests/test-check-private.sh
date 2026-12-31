#!/bin/bash
# SC-PROD-301 : tests de deploy/check-private.sh avec un faux curl (aucun réseau). Compatible bash 3.2.
# Usage : deploy/tests/test-check-private.sh ; code 0 si tout est vert.
set -u -o pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
T="$(mktemp -d)" || exit 1
trap 'rm -rf "${T:?}"' EXIT
N=0
K=0

# Faux curl : TOKEN_CODE pour /token, MANIFEST_CODE pour le manifeste ; FAUX_ECHEC = réseau en panne.
cat > "$T/curl" << 'FIN'
#!/bin/sh
[ -z "${FAUX_ECHEC:-}" ] || exit 7
out=/dev/null
url=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    -o) out="$2"; shift ;;
    -u | --user) echo "identifiants transmis" >&2; exit 99 ;;
    https://*) url="$1" ;;
  esac
  shift
done
case "$url" in
  https://ghcr.io/token\?*)
    echo '{"token":"jeton-factice"}' > "$out"
    printf '%s' "${TOKEN_CODE:-200}" ;;
  https://ghcr.io/v2/exemple/taskora-web/manifests/*)
    printf '%s' "${MANIFEST_CODE:-200}" ;;
  *) exit 98 ;;
esac
FIN
chmod +x "$T/curl"

expect() { # libellé, code attendu, variables du faux curl...
  local label="$1" want="$2" code
  shift 2
  env PATH="$T:$PATH" "$@" /bin/bash "$ROOT/deploy/check-private.sh" \
    ghcr.io/exemple/taskora-web 0000000000000000000000000000000000000000 > "$T/out" 2>&1
  code=$?
  if [ "$code" = "$want" ]; then
    N=$((N + 1))
  else
    K=$((K + 1))
    echo "ECHEC $label : code $code, attendu $want : $(cat "$T/out")"
  fi
}

expect "paquet public" 1 TOKEN_CODE=200 MANIFEST_CODE=200
expect "jeton anonyme refusé (401)" 0 TOKEN_CODE=401
expect "jeton anonyme refusé (403)" 0 TOKEN_CODE=403
expect "manifeste refusé" 0 MANIFEST_CODE=401
expect "manifeste invisible" 0 MANIFEST_CODE=404
# Lecture en échec : rouge, jamais « privé ».
expect "réseau en panne" 2 FAUX_ECHEC=1
expect "réponse inattendue au jeton" 2 TOKEN_CODE=500
expect "réponse inattendue au manifeste" 2 MANIFEST_CODE=429

echo "check-private : $N OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" = 8 ]
