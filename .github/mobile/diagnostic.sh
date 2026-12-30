#!/usr/bin/env bash
# Après un parcours en échec : capture, hiérarchie de l'écran et journaux de l'émulateur. Au mieux : rien ici ne
# change le résultat du job. Données synthétiques seulement.
# Usage : diagnostic.sh <dossier> <nom du parcours>
set -u

dir="$1/$2"
adb="${ANDROID_HOME:?}/platform-tools/adb"
mkdir -p "$dir"

"$adb" exec-out screencap -p >"$dir/ecran.png"
"$adb" shell uiautomator dump /sdcard/ui.xml >/dev/null && "$adb" pull /sdcard/ui.xml "$dir/ecran.xml" >/dev/null
"$adb" logcat -d -v time >"$dir/logcat.txt"
"$adb" logcat -b crash -d -v time >"$dir/logcat-crash.txt"
echo "--- plantages ---"
tail -n 60 "$dir/logcat-crash.txt"
echo "--- WebView et application ---"
grep -E 'chromium|Capacitor|com\.taskora|SQLite|sqlcipher|KeyStore|ClassNotFound|NoSuchMethod|UnsatisfiedLink' \
  "$dir/logcat.txt" | tail -n 80
exit 0
