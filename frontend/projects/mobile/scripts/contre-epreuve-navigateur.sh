#!/usr/bin/env bash
# SC-MOB-015 : prouve que les contrôles trouvent les remplaçants du mode essai navigateur quand ils y sont.
#   1. L'application construite pour le navigateur, glissée dans une copie de l'APK release, est refusée par
#      verifier-apk-release.sh, avec le défaut attendu.
#   2. La même application, placée dans le dossier que Capacitor copie, est refusée avant la copie, par les
#      scripts mobile:debug et mobile:release (verifier-webdir.mjs) et par le crochet de `cap copy`. La CLI
#      Capacitor sort 0 malgré ce refus : on contrôle donc ce qu'elle a copié.
#
# Usage, depuis frontend/ : contre-epreuve-navigateur.sh <apk release>
# Écrit dans reports/ et dist/, et vide les ressources web du projet Android : à reconstruire ensuite. Sortie : 0 si les deux refus ont lieu.
set -eu -o pipefail

MISSING='remplaçants du mode essai navigateur présents'
scripts=$(cd "$(dirname "$0")" && pwd)

stop() {
  echo "ROUGE : $*" >&2
  exit 1
}

[ "$#" -eq 1 ] && [ -f "$1" ] || stop "usage : $0 <apk release>"
[ -f capacitor.config.ts ] || stop "à lancer depuis frontend/"
apk=$1
work=reports/contre-epreuve-navigateur
rm -rf "$work"
mkdir -p "$work/assets"

npx ng run mobile:build:browser

# 1. L'APK
cp "$apk" "$work/navigateur.apk"
cp -R dist/mobile-navigateur/browser "$work/assets/public"
(cd "$work" && zip -qr navigateur.apk assets)
status=0
bash "$scripts/verifier-apk-release.sh" "$work/navigateur.apk" >"$work/apk.txt" 2>&1 || status=$?
cat "$work/apk.txt"
[ "$status" -eq 1 ] || stop "APK avec remplaçants : sortie $status au lieu de 1"
grep -F "$MISSING" "$work/apk.txt" >/dev/null || stop "remplaçants non détectés dans l'APK"

# 2. La copie par Capacitor
rm -rf dist/mobile
cp -R dist/mobile-navigateur dist/mobile
copied=projects/mobile/android/app/src/main/assets/public
rm -rf "$copied"
status=0
node "$scripts/verifier-webdir.mjs" dist/mobile/browser || status=$?
npx cap copy android >"$work/cap.txt" 2>&1 || true
cat "$work/cap.txt"
rm -rf dist/mobile
[ "$status" -eq 1 ] || stop "verifier-webdir.mjs : sortie $status au lieu de 1"
grep -F 'ROUGE : mode essai navigateur' "$work/cap.txt" >/dev/null || stop "crochet de cap copy muet"
[ ! -e "$copied" ] || stop "cap copy a copié le mode essai navigateur"

echo "VERT : remplaçants détectés dans un APK et refusés avant la copie"
