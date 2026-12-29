#!/bin/bash
# Les blocs à coller de docs/ops/commandes-apres-dc.md : une commande par bloc, rien qu'un zsh interactif ne
# comprenne autrement (mêmes règles que test-dc-plan.sh), puis collage réel dans « zsh -i » avec des bouchons
# pour docker, git et bash : aucun script n'est exécuté. Usage : test-commandes-apres-dc.sh   ; code 0 si vert.
set -u -o pipefail
# Locale fixée : en « C », un libellé avec « û » ou « ë » échappe au relevé des « … » (vert ici, rouge en CI).
export LC_ALL=en_US.UTF-8
OPS=$(cd "$(dirname "$0")" && pwd)
PLAN="$OPS/../commandes-apres-dc.md"
T=$(mktemp -d "${TMPDIR:-/tmp}/test-apres-dc.XXXXXX") || exit 1
ko=0
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
command -v zsh > /dev/null || { echo "ECHEC zsh absent : collage non vérifié"; exit 1; }
[ -f "$PLAN" ] || { echo "ECHEC $PLAN absent"; exit 1; }

awk -v d="$T" '/^```bash$/ { n++; f = sprintf("%s/bloc-%03d", d, n); dans = 1; next } /^```/ { dans = 0 } dans { print > f }' "$PLAN" || exit 1
blocs=("$T"/bloc-*)
[ -f "${blocs[0]}" ] || { echo "ECHEC aucun bloc bash"; exit 1; }
for b in "${blocs[@]}"; do
  n=${b##*/}
  l=$(cat "$b")
  [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || bad "$n : plus d'une ligne"
  case "$l" in *'#'*) bad "$n : « # » dans un bloc à coller" ;; esac
  case "$l" in *'<'* | *'>'*) bad "$n : chevrons" ;; esac
  for q in "'" '"'; do
    s=${l//[!$q]/}
    [ $((${#s} % 2)) = 0 ] || bad "$n : « $q » isolé"
  done
  # Chaque script nommé existe dans le dépôt.
  for s in $(grep -oE 'docs/ops/scripts/[A-Za-z0-9_-]+\.sh' "$b"); do
    [ -f "$OPS/${s##*/}" ] || bad "$n : script absent : $s"
  done
done
[ "$ko" = 0 ] && ok "${#blocs[@]} blocs : une ligne chacun, sans commentaire, chevron ni apostrophe isolée"

S="$T/Sites"
mkdir -p "$T/shims" "$S/wt-dc-go" "$S/TrelloScoplan" "$T/home"
for c in docker git bash; do
  printf '#!/bin/sh\nprintf "%%s\\n" "%s $*" >> "%s"\n' "$c" "$T/appels" > "$T/shims/$c"
  chmod +x "$T/shims/$c"
done
: > "$T/appels"
cat "${blocs[@]}" | sed "s|/Users/macos/Sites|$S|g" > "$T/colle"
G=$(cd "$T/home" && env -i HOME="$T/home" ZDOTDIR="$T/home" PATH="$T/shims:/usr/bin:/bin" TERM=dumb zsh -f -i < "$T/colle" 2>&1)
for e in 'command not found' 'parse error' 'no matches found' 'no such file' 'unmatched' 'bad pattern'; do
  case "$G" in *"$e"*) bad "collage : « $e »" ;; esac
done

# Les bascules, dans l'ordre de la chaîne : première apparition de chaque go et de son contrôle d'essai.
ordre=$(sed -nE 's#^bash .*/docs/ops/scripts/((go|check)-[a-z0-9-]+)\.sh( essai)?$#\1#p' "$T/appels" | awk '!vu[$0]++' | tr '\n' ' ')
attendu="go-notification-t3 check-notification-t3 go-attachment-t1 check-attachment-t1 go-attachment-t2 check-attachment-t2 go-attachment-t3 check-attachment-t3 go-attachment-t4 check-attachment-t4 go-import-t1 check-import-t1 go-import-t2 check-import-t2 "
if [ "$ordre" = "$attendu" ]; then ok "bascules et contrôles dans l'ordre de la chaîne"; else bad "ordre : « $ordre »"; fi
for k in NOTIFICATION_T3 ATTACHMENT_T1 ATTACHMENT_T2 ATTACHMENT_T3 ATTACHMENT_T4 IMPORT_T1 IMPORT_T2; do
  n=$(grep -c "taskora-upstream set ${k}_UPSTREAM=api:80\$" "$T/appels")
  [ "$n" -ge 1 ] || bad "retour de $k absent"
done
grep -qx "bash $S/wt-dc-go/docs/ops/scripts/mesures-attachment-t1.sh" "$T/appels" && ok "mesures de T1 présentes" || bad "mesures de T1 absentes"

# Libellés : tout « … » de la page, du §5 du plan d'import et de l'écho final du go doit exister tel quel dans le
# code du front (ou les messages d'import-service). Ce qui n'est pas un libellé de l'application est listé ici.
REPO="$OPS/../../.."
a_plat() { tr '\n' ' ' | tr -s ' '; }
find "$REPO/frontend/src/app" "$REPO/services/import-service/src/main/java" -type f \
  \( -name '*.ts' -o -name '*.html' -o -name '*.java' \) ! -name '*.spec.ts' -exec cat {} + | a_plat > "$T/code"
[ -s "$T/code" ] || bad "code du front illisible"
a_plat < "$PLAN" > "$T/page"
awk '/^## 5\./ { f = 1 } /^## 6\./ { f = 0 } f' "$OPS/../plan-deploiement-import-T1.md" | a_plat > "$T/plan5"
awk '/T1 D.IMPORT BASCULEE/ { f = 1 } f' "$OPS/go-import-t1.sh" | sed -E 's/^echo "//; s/"$//' | a_plat > "$T/echo"
hors_front="Recette|Recette privée|CONTROLE essai : CONFORME|avec l'essai|relancer après |tableau ouvert"
for d in page plan5 echo; do
  cites=$(grep -oE '« [^«»]+ »' "$T/$d" | sed -E 's/^« //; s/ »$//; s/…$//' | sort -u)
  [ -n "$cites" ] || bad "$d : aucun libellé relevé"
  while IFS= read -r l; do
    [[ "|$hors_front|" == *"|$l|"* ]] && continue
    grep -qF -- "$l" "$T/code" || bad "$d : « $l » absent du code du front"
  done <<< "$cites"
  for l in 'Importer depuis Trello' 'Copier les pièces jointes dans Taskora' 'Importer'; do
    grep -qF -- "« $l »" "$T/$d" || bad "$d : « $l » non cité"
  done
  grep -qF 'décocher' "$T/$d" || bad "$d : la case cochée par défaut n'est pas à décocher"
done
grep -qF 'copyFiles = signal(true)' "$T/code" || bad "la case n'est plus cochée par défaut : revoir les essais d'import"
for l in 'Mon profil' 'Activer les notifications' 'Ajouter' 'Télécharger' 'Utiliser comme couverture' 'Supprimer' \
  'Enregistrer' 'Supprimer la carte' 'Mettre à la corbeille' 'Supprimer définitivement'; do
  grep -qF -- "« $l »" "$T/page" || bad "page : « $l » non cité"
done
[ "$ko" = 0 ] && ok "libellés cités : ceux du code du front"

# Import T2 : Q-T2-3 (bloc zsh du plan, à l'identique) avant le go ; gestes de l'écran ; consigne de retour unique.
PLAN2="$OPS/../plan-deploiement-import-T2.md"
zsh_bloc() { awk '/^```zsh$/ { f = 1; next } /^```/ { f = 0 } f' "$1"; }
zsh_bloc "$PLAN2" > "$T/q-plan"
zsh_bloc "$PLAN" > "$T/q-page"
if [ -s "$T/q-plan" ] && cmp -s "$T/q-plan" "$T/q-page" && zsh -n "$T/q-page"; then ok "Q-T2-3 : bloc du plan, à l'identique"
else bad "Q-T2-3 : bloc zsh absent de la page, différent de celui du plan ou mal formé"; fi
q=$(awk '/^```zsh$/ { print NR; exit }' "$PLAN")
g=$(awk '/go-import-t2\.sh/ { print NR; exit }' "$PLAN")
[ -n "$q" ] && [ -n "$g" ] && [ "$q" -lt "$g" ] || bad "Q-T2-3 doit précéder le go d'import T2"

# Plan T2 : blocs « bash » d'une commande, chemins absolus, DRY et vrai go séparés.
awk -v d="$T" '/^```/ { if (dans) { dans = 0; next } dans = 1; bash = ($0 == "```bash")
    if (!bash && $0 != "```zsh") print "nue" > (d "/nue"); if (bash) f = sprintf("%s/t2-%03d", d, ++n); next }
  dans && bash { print > f }' "$PLAN2" || exit 1
[ ! -f "$T/nue" ] || bad "plan T2 : bloc sans langage"
for b in "$T"/t2-*; do
  [ -f "$b" ] || { bad "plan T2 : aucun bloc bash"; break; }
  [ "$(wc -l < "$b" | tr -d ' ')" = 1 ] || bad "plan T2 ${b##*/} : plus d'une ligne"
  l=$(cat "$b")
  case "$l" in *'#'*) bad "plan T2 ${b##*/} : « # »" ;; esac
  case "$l" in
    'cd /Users/macos/Sites/TrelloScoplan && docker '* | *'bash /Users/macos/Sites/wt-dc-go/docs/ops/scripts/'* | 'git -C /Users/macos/Sites/'*) ;;
    *) bad "plan T2 ${b##*/} : sans « cd » ni chemin absolu : $l" ;;
  esac
done
n=$(cat "$T"/t2-* 2> /dev/null | grep -c '^DRY=1 .*/go-import-t2\.sh$')
[ "$n" = 1 ] || bad "plan T2 : un bloc DRY, et un seul"
n=$(cat "$T"/t2-* 2> /dev/null | grep -c '^TRELLO_REDIRECTION=verifiee bash .*/go-import-t2\.sh$')
[ "$n" = 1 ] || bad "plan T2 : un bloc du vrai go, et un seul"

a_plat < "$PLAN2" > "$T/plan2"
awk '/^## 8\. Import T2/ { f = 1; print; next } /^## / { f = 0 } f' "$PLAN" | a_plat > "$T/page2"
cat "$T/code" > "$T/code2"
cat "$REPO"/services/board-service/src/main/java/com/taskora/board/domain/model/LeftOnTrelloSection.java | a_plat >> "$T/code2"
for d in plan2 page2; do
  cites=$(grep -oE '« [^«»]+ »' "$T/$d" | sed -E 's/^« //; s/ »$//; s/ ?…$//' | sort -u)
  [ -n "$cites" ] || bad "$d : aucun libellé relevé"
  while IFS= read -r l; do
    [[ "|$hors_front|" == *"|$l|"* ]] && continue
    case "$l" in 'CONTROLE '* | 'CONFORME '*) continue ;; esac
    grep -qF -- "$l" "$T/code2" || bad "$d : « $l » absent du code"
  done <<< "$cites"
  for l in 'Importer depuis Trello' 'Copier les pièces jointes dans Taskora' 'Importer' 'Pause' 'Laisser sur Trello' \
    'Laisser les fichiers sur Trello ?' 'Réessayer'; do
    grep -qF -- "« $l »" "$T/$d" || bad "$d : « $l » non cité"
  done
  grep -qF 'décocher' "$T/$d" || bad "$d : la case cochée par défaut n'est pas à décocher"
  ! grep -qF 'fermer le transfert' "$T/$d" || bad "$d : « fermer le transfert » n'existe pas dans l'application"
  ! grep -qF 'au plus un fichier copié deux fois' "$T/$d" || bad "$d : borne non garantie"
done

# La consigne après un retour : une seule source, affichée par le go et le contrôle, reprise dans les deux pages.
consigne=""
[ ! -f "$OPS/commun-import-t2.sh" ] || consigne=$(. "$OPS/commun-import-t2.sh" && printf '%s' "${CONSIGNE_RETOUR_I2:-}")
if [ -z "$consigne" ]; then bad "consigne de retour absente (commun-import-t2.sh)"
else
  for m in '2 minutes' 'ne pas relancer la copie' 'ne pas recharger le tableau'; do
    case "$consigne" in *"$m"*) ;; *) bad "consigne : « $m » absent" ;; esac
  done
  for d in plan2 page2; do grep -qF -- "$consigne" "$T/$d" || bad "$d : consigne de retour absente"; done
  for s in go-import-t2 check-import-t2; do
    grep -qF '/commun-import-t2.sh"' "$OPS/$s.sh" || bad "$s : commun-import-t2.sh non chargé"
    grep -qE 'echo "\$CONSIGNE_RETOUR_I2"' "$OPS/$s.sh" || bad "$s : consigne non affichée"
  done
fi
[ "$ko" = 0 ] && ok "import T2 : Q-T2-3, gestes, commandes et consigne"

rm -rf "${T:?}"
[ "$ko" = 0 ] && echo "commandes-apres-dc : tout vert" || echo "commandes-apres-dc : ROUGE"
exit "$ko"
