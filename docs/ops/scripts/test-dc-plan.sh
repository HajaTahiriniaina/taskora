#!/bin/bash
# Les blocs à coller du plan du déploiement commun : une commande par bloc, rien qu'un zsh interactif ne
# comprenne autrement (« # » n'y est pas un commentaire), puis collage réel dans « zsh -i » avec des bouchons
# pour docker, git et bash : aucun script du plan n'est exécuté. Usage : test-dc-plan.sh   ; code 0 si vert.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
PLAN="$OPS/../plan-deploiement-commun.md"
T=$(mktemp -d "${TMPDIR:-/tmp}/test-dc-plan.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
expect() { if [ "$2" = "$3" ]; then ok "$1"; else bad "$1 : « $2 », attendu « $3 »"; fi; }
command -v zsh > /dev/null || { echo "ECHEC zsh absent : collage non vérifié"; exit 1; }

# Un fichier par bloc « ```bash » ; l'indentation n'est pas admise (elle serait collée avec).
awk -v d="$T" '/^```bash$/ { n++; f = sprintf("%s/bloc-%02d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PLAN" || exit 1
blocs=("$T"/bloc-*)
[ -f "${blocs[0]}" ] || { echo "ECHEC aucun bloc bash dans le plan"; exit 1; }
for b in "${blocs[@]}"; do
  n=${b##*/}
  l=$(cat "$b")
  [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || bad "$n : plus d'une ligne"
  case "$l" in *'#'*) bad "$n : « # » dans un bloc à coller" ;; esac
  case "$l" in *'<'* | *'>'*) bad "$n : chevrons (redirection en zsh)" ;; esac
  for q in "'" '"'; do
    s=${l//[!$q]/}
    [ $((${#s} % 2)) = 0 ] || bad "$n : « $q » isolé"
  done
done
[ "$ko" = 0 ] && ok "${#blocs[@]} blocs : une ligne chacun, sans commentaire, chevron ni apostrophe isolée"

# Collage : les chemins du Mac sont remplacés par le dossier temporaire ; un compte rendu factice y porte la ligne.
C=0123456789abcdef0123456789abcdef01234567
S="$T/Sites"
mkdir -p "$T/shims" "$S/wt-dc-go/docs/reviews" "$T/home"
printf 'REPETITION_DC=REUSSIE %s\n' "$C" > "$S/wt-dc-go/docs/reviews/2026-01-01-repetition-deploiement-commun.md"
for c in docker git bash; do
  printf '#!/bin/sh\nprintf "%%s\\n" "%s $*" >> "%s"\n[ "%s $1" != "docker info" ] || echo 10737418240\n' \
    "$c" "$T/appels" "$c" > "$T/shims/$c"
  chmod +x "$T/shims/$c"
done
coller() { # coller FICHIER : comme au clavier, dans un zsh interactif sans réglages personnels
  (cd "$T/home" && env -i HOME="$T/home" ZDOTDIR="$T/home" PATH="$T/shims:/usr/bin:/bin" TERM=dumb zsh -f -i < "$1" 2>&1)
}
# Témoin : ce zsh ne traite pas « # » en commentaire, sinon le collage ne prouverait rien.
printf 'echo temoin # commentaire\n' > "$T/temoin"
case "$(coller "$T/temoin")" in *'temoin # commentaire'*) ok "témoin : « # » n'est pas un commentaire" ;; *) bad "témoin : zsh a ignoré « # »" ;; esac

: > "$T/appels"
cat "${blocs[@]}" | sed "s|/Users/macos/Sites|$S|g" > "$T/colle"
G=$(coller "$T/colle")
for e in 'command not found' 'parse error' 'no matches found' 'no such file' 'unmatched' 'bad pattern'; do
  case "$G" in *"$e"*) bad "collage : « $e »" ;; esac
done
case "$G" in *"commit $C"*) ok "le commit gelé est lu dans le compte rendu" ;; *) bad "commit gelé non affiché" ;; esac
R="$S/wt-dc-go/docs/ops/scripts"
attendu="git -C $S/TrelloScoplan fetch origin
git -C $S/TrelloScoplan worktree add --detach $S/wt-dc-go origin/main
bash $R/dc-variables.sh s3 avec-import
docker info --format {{.MemTotal}}
bash $R/dc-construire.sh $C
bash $R/dc-precontrole.sh $C s3 avec-import
bash $R/dc-deployer.sh $C s3 avec-import
bash $R/dc-retour.sh"
expect "commandes reçues, dans l'ordre" "$(cat "$T/appels")" "$attendu"

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "dc-plan : tout vert" || echo "dc-plan : ROUGE"
exit "$ko"
