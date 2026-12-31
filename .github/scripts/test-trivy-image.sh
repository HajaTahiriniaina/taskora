#!/usr/bin/env bash
# SC-PROD-207 et 208 : décisions de trivy-image.sh, avec un faux « docker » (aucune image, aucun réseau).
# Usage : test-trivy-image.sh ; code 0 si tout est vert. Prérequis : jq.
set -u -o pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
T="$(mktemp -d)" || exit 1
trap 'rm -rf "${T:?}"' EXIT
mkdir "$T/bin"
# Compte par image : N_LOCAL, N_EPINGLE, N_AMONT ; « panne » = analyse en échec, « vide » = rapport sans résultat.
cat > "$T/bin/docker" << 'S'
#!/usr/bin/env bash
last="${*: -1}"
case "$1" in
  pull) [ "$last" != "${PULL_KO:-aucune}" ] ;;
  save) echo "$last" > "$3" ;;
  image) case "$last" in *@*) echo id-epingle ;; *) echo "${ID_AMONT:-id-epingle}" ;; esac ;;
  run)
    case "$*" in
      *--download*) [ -z "${BASE_KO:-}" ] ;;
      *" convert "*) : > "$TRIVY_WORK/$(sed 's/.*--output \/work\/\([^ ]*\).*/\1/' <<< "$*")" ;;
      *)
        tar="$(sed 's/.*--input \/work\/\([^ ]*\).*/\1/' <<< "$*")"
        out="$TRIVY_WORK/$(sed 's/.*--output \/work\/\([^ ]*\).*/\1/' <<< "$*")"
        case "$(cat "$TRIVY_WORK/$tar")" in
          *@*) n="$N_EPINGLE" ;;
          tiers:*) n="$N_AMONT" ;;
          *) n="$N_LOCAL" ;;
        esac
        [ "$n" != panne ] || exit 1
        [ "$n" != vide ] || { echo '{}' > "$out"; exit 0; }
        jq -n --argjson n "$n" '{Results: [{Vulnerabilities: [range($n) | {PkgName: "p\(.)", InstalledVersion: "1"}]}]}' > "$out"
        ;;
    esac
    ;;
esac
S
chmod +x "$T/bin/docker"
K=0
N=0
essai() { # libellé, code attendu, texte attendu, variables… -- arguments
  local label="$1" want="$2" text="$3" vars=() out code=0
  shift 3
  while [ "$1" != -- ]; do vars+=("$1"); shift; done
  shift
  N=$((N + 1))
  out="$(env PATH="$T/bin:$PATH" TRIVY_WORK="$T/work-$N" TRIVY_CACHE="$T/cache" TRIVY_PAUSE=0 \
    N_LOCAL=0 N_EPINGLE=0 N_AMONT=0 ${vars[@]+"${vars[@]}"} "$HERE/trivy-image.sh" "$@" 2>&1)" || code=$?
  if [ "$code" != "$want" ] || [[ "$out" != *"$text"* ]]; then
    K=$((K + 1))
    echo "ECHEC $label : code $code (attendu $want), « $out »"
  fi
}
PIN="tiers:1@sha256:abc"
essai "image saine" 0 "OK : web" -- web taskora-web:x
essai "vulnérabilité corrigeable : bloquante" 1 "2 vulnérabilité(s)" N_LOCAL=2 -- web taskora-web:x
essai "analyse en panne : rouge" 1 "analyse en échec" N_LOCAL=panne -- web taskora-web:x
essai "rapport sans résultat : rouge" 1 "rapport illisible" N_LOCAL=vide -- web taskora-web:x
essai "bases indisponibles : rouge" 1 "indisponible" BASE_KO=1 -- web taskora-web:x
essai "tierce saine" 0 "OK : caddy" -- --tiers caddy "$PIN"
essai "tierce, étiquette inchangée : signalée" 0 "::warning::" N_EPINGLE=3 -- --tiers caddy "$PIN"
essai "tierce, étiquette plus saine : rouge" 1 "mettre à jour l'empreinte" N_EPINGLE=3 N_AMONT=1 ID_AMONT=autre -- --tiers caddy "$PIN"
essai "tierce, étiquette aussi touchée : signalée" 0 "::warning::" N_EPINGLE=3 N_AMONT=3 ID_AMONT=autre -- --tiers caddy "$PIN"
essai "tierce, étiquette illisible : rouge" 1 "illisible" N_EPINGLE=3 PULL_KO=tiers:1 -- --tiers caddy "$PIN"
essai "tierce, analyse en panne : rouge" 1 "analyse en échec" N_EPINGLE=panne -- --tiers caddy "$PIN"
essai "tierce sans empreinte : refusée" 1 "sans empreinte" -- --tiers caddy tiers:1
echo "trivy-image : $((N - K)) OK, $K échec(s)"
[ "$K" = 0 ] && [ "$N" = 12 ]
