#!/usr/bin/env bash
# SC-MOB-008 : inspecte l'APK release (ni HTTP en clair, ni débogage, ni sauvegarde automatique).
# SC-MOB-015 : ni les remplaçants du mode essai navigateur (à contrôler aussi sur l'APK debug).
#
# Usage : verifier-apk-release.sh <apk>
# aapt2 : variable AAPT2, sinon $ANDROID_HOME/build-tools/37.0.0/aapt2.
# Sortie : 0 conforme, 1 non conforme, 2 vérification impossible. Toute lecture en échec est rouge.
# Compatible bash 3.2, outils BSD et GNU ; aucun tube vers « grep -q ».
set -u -o pipefail
export LC_ALL=C

APP_ID='com.taskora.app'
# Marque des remplaçants du mode essai navigateur (src/app/platform/platform.browser.ts).
BROWSER_TRIAL_MARK='taskora-remplacant-navigateur'
INTERNAL_PERMISSION="$APP_ID.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

stop() {
  echo "ROUGE : vérification impossible : $*" >&2
  exit 2
}

failures=0
fail() {
  echo "ROUGE : $*" >&2
  failures=$((failures + 1))
}

[ "$#" -eq 1 ] || stop "usage : $0 <apk>"
apk=$1
[ -f "$apk" ] && [ -r "$apk" ] || stop "fichier absent ou illisible : $apk"

aapt2=${AAPT2:-}
if [ -z "$aapt2" ]; then
  [ -n "${ANDROID_HOME:-}" ] || stop "ni AAPT2 ni ANDROID_HOME ne sont définis"
  aapt2="$ANDROID_HOME/build-tools/37.0.0/aapt2"
fi
[ -x "$aapt2" ] || stop "aapt2 introuvable : $aapt2"

badging=$("$aapt2" dump badging "$apk") || stop "aapt2 dump badging"
permissions=$("$aapt2" dump permissions "$apk") || stop "aapt2 dump permissions"
manifest=$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk") || stop "lecture du manifeste"
entries=$(unzip -Z1 "$apk") || stop "liste du contenu de l'APK"
config=$(unzip -p "$apk" assets/capacitor.config.json | tr -d ' \t\r\n') ||
  stop "assets/capacitor.config.json"
assets=$(unzip -p "$apk" 'assets/*' | tr -d '\000') || stop "lecture des assets"

# Nombre de lignes de $2 qui correspondent à l'expression $1. Une erreur de grep est rouge.
count() {
  local found status
  found=$(grep -c -e "$1" <<<"$2")
  status=$?
  [ "$status" -le 1 ] || stop "grep a échoué"
  echo "$found"
}

# --- Identité et niveaux d'API ---
[ "$(count "^package: name='$APP_ID' " "$badging")" -eq 1 ] || fail "identifiant différent de $APP_ID"
[ "$(count "^\(minSdkVersion\|sdkVersion\):'26'\$" "$badging")" -eq 1 ] || fail "API minimale différente de 26"
[ "$(count "^targetSdkVersion:'37'\$" "$badging")" -eq 1 ] || fail "API cible différente de 37"

# --- Manifeste ---
[ "$(count 'E: application ' "$manifest")" -eq 1 ] || stop "manifeste inattendu (élément application)"
attribute() { count "A: .*:$1(0x[0-9a-f]*)$2" "$manifest"; }

debuggable=$(attribute debuggable '=') || exit 2
[ "$debuggable" -eq "$(attribute debuggable '=false$')" ] || fail "application débogable"
[ "$(attribute allowBackup '=false$')" -eq 1 ] || fail "allowBackup n'est pas explicitement faux"
[ "$(attribute usesCleartextTraffic '=false$')" -eq 1 ] ||
  fail "usesCleartextTraffic n'est pas explicitement faux"
[ "$(count 'networkSecurityConfig' "$manifest")" -eq 0 ] || fail "networkSecurityConfig présent"

# --- Permissions : INTERNET, l'état du réseau (retour du réseau) et la permission interne, rien d'autre ---
[ "$(count "^package: $APP_ID\$" "$permissions")" -eq 1 ] || stop "sortie des permissions inattendue"
while IFS= read -r line; do
  case $line in
    "package: $APP_ID" | '') ;;
    "uses-permission: name='android.permission.INTERNET'") ;;
    "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'") ;;
    "uses-permission: name='$INTERNAL_PERMISSION'") ;;
    "permission: $INTERNAL_PERMISSION") ;;
    *) fail "permission non prévue : $line" ;;
  esac
done <<<"$permissions"

# --- Contenu ---
[ "$(count '^lib/[^/]*/libsqlcipher\.so$' "$entries")" -ge 1 ] || fail "libsqlcipher.so absent"

[ -n "$config" ] || stop "assets/capacitor.config.json vide"
case $config in
  *'"loggingBehavior":"none"'*) ;;
  *) fail "loggingBehavior n'est pas « none »" ;;
esac
case ${config//\"loggingBehavior\":\"none\"/} in
  *'"loggingBehavior"'*) fail "loggingBehavior redéfini autrement que « none »" ;;
esac
case $config in
  *allowMixedContent*) fail "allowMixedContent présent dans la configuration embarquée" ;;
esac
case $config in
  *[Cc]leartext*) fail "cleartext présent dans la configuration embarquée" ;;
esac

[ "$(count 'http://localhost:8080' "$assets")" -eq 0 ] ||
  fail "adresse http://localhost:8080 présente dans les assets"

# SC-MOB-015 : stockages en mémoire réservés au navigateur de développement.
[ "$(count "$BROWSER_TRIAL_MARK" "$assets")" -eq 0 ] ||
  fail "remplaçants du mode essai navigateur présents dans les assets"

if [ "$failures" -ne 0 ]; then
  echo "APK non conforme ($failures point(s)) : $apk" >&2
  exit 1
fi
echo "VERT : APK conforme à SC-MOB-008 : $apk"
