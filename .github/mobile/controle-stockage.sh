#!/usr/bin/env bash
# SC-MOB-050 et 043 : contrôle, en administrateur sur l'émulateur, ce que l'application a laissé sur le téléphone.
# Usage : controle-stockage.sh <present|efface> <dossier de travail, créé>
#   present : base chiffrée présente, journaux compris, sans aucun texte connu en clair ; fichiers gardés dans le
#             stockage privé ; rien sur le stockage partagé ; sauvegarde Android refusée.
#   efface  : plus de base, de fichier gardé ni de texte connu.
# TASKORA_EMAIL et TASKORA_NAME : compte synthétique, cherché en clair. Toute lecture en échec est rouge.
set -eu -o pipefail

mode=$1
work=$2
app=com.taskora.app
adb="${ANDROID_HOME:?}/platform-tools/adb"
: "${TASKORA_EMAIL:?}" "${TASKORA_NAME:?}"

stop() {
  echo "::error::$*"
  exit 1
}

[ "$mode" = present ] || [ "$mode" = efface ] || stop "mode inconnu : $mode"
mkdir -p "$work/data"
"$adb" root >/dev/null
"$adb" wait-for-device
[ "$("$adb" shell id -u | tr -d '\r')" = 0 ] || stop "émulateur sans accès administrateur"

# Arrêt brutal : les journaux de la base restent tels qu'un vol du téléphone les trouverait.
"$adb" shell am force-stop "$app"
"$adb" exec-out tar -cf - -C /data/data "$app" >"$work/data.tar"
tar -xf "$work/data.tar" -C "$work/data"
root="$work/data/$app"
[ -d "$root" ] || stop "stockage de l'application illisible"
(cd "$root" && find . -type f -exec ls -ln {} + | awk '{ print $5, $9 }' | sort -k2) | tee "$work/fichiers.txt"

# Textes des tableaux, du compte et du serveur factice (.github/mobile/donnees-factices.mjs).
printf '%s\n' repere-en-clair-4217 'Chantier Horizon' 'Poser le tableau' 'mur porteur' "$TASKORA_EMAIL" \
  "$TASKORA_NAME" >"$work/textes.txt"

# Fichiers qui contiennent un de ces textes, en UTF-8 ou en UTF-16. 1 de grep : rien trouvé.
search() {
  local status=0
  grep -rlaF -f "$work/textes.txt" "$1" || status=$?
  [ "$status" -le 1 ] || stop "recherche impossible dans $1"
  python3 -I - "$1" "$work/textes.txt" <<'PYTHON'
import pathlib, sys
needles = [t.encode('utf-16-le') for t in open(sys.argv[2], encoding='utf-8').read().splitlines()]
for path in pathlib.Path(sys.argv[1]).rglob('*'):
    if path.is_file() and any(n in path.read_bytes() for n in needles):
        print(f'{path} (UTF-16)')
PYTHON
}

databases=$(find "$root/databases" -type f -size +0c 2>/dev/null || true)
kept=$(find "$root" -type f -path '*/taskora/*')
if [ "$mode" = efface ]; then
  [ -z "$databases" ] || stop "base encore présente : $databases"
  [ -z "$kept" ] || stop "fichiers encore présents : $kept"
  found=$(search "$root")
  [ -z "$found" ] || stop "texte du compte précédent retrouvé : $found"
  echo "VERT : rien ne reste du compte"
  exit 0
fi

[ -n "$databases" ] || stop "aucune base"
while IFS= read -r file; do
  echo "base : $(basename "$file"), $(wc -c <"$file" | tr -d ' ') octets"
  if [ "$(head -c 15 "$file" | tr -d '\000')" = 'SQLite format 3' ]; then
    stop "base en clair : $file"
  fi
done <<<"$databases"
largest=$(while IFS= read -r file; do wc -c <"$file"; done <<<"$databases" | sort -n | tail -n 1)
[ "$largest" -gt 500000 ] || stop "base trop petite pour contenir les tableaux : $largest octets"

# Les fichiers gardés sont à part : en clair, mais dans le stockage privé. Le PDF prouve que la recherche trouve.
case $(search "$root") in
  *"/taskora/kept/2/"*) ;;
  *) stop "repère du PDF gardé non trouvé : la recherche ne prouve rien" ;;
esac
mkdir -p "$work/hors-fichiers"
cp -R "$root" "$work/hors-fichiers/"
find "$work/hors-fichiers" -type d -name taskora -prune -exec rm -r {} +
found=$(search "$work/hors-fichiers")
[ -z "$found" ] || stop "texte en clair : $found"

mode_bits=$("$adb" shell stat -c %a "/data/data/$app" | tr -d '\r')
case $mode_bits in
  *00) ;;
  *) stop "stockage privé lisible par d'autres : $mode_bits" ;;
esac
shared=$("$adb" shell "find /sdcard/Android/data/$app /sdcard/Android/media/$app /sdcard/Download /sdcard/Documents -type f 2>/dev/null; true")
[ -z "$shared" ] || stop "fichiers sur le stockage partagé : $shared"
flags=$("$adb" shell dumpsys package "$app" | grep -E '^ *(pkgFlags|flags)=' || true)
[ -n "$flags" ] || stop "options du paquet illisibles"
case $flags in
  *ALLOW_BACKUP*) stop "sauvegarde Android permise" ;;
  *DEBUGGABLE*) stop "application débogable : ce n'est pas la release" ;;
esac
echo "VERT : base et journaux sans texte en clair, fichiers privés, sauvegarde refusée"
