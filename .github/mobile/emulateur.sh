#!/usr/bin/env bash
# Démarre un émulateur Android jetable sur un runner Ubuntu (KVM) et relève ses versions.
# Usage : emulateur.sh <image système> <dossier des journaux>
set -euo pipefail

image=$1
logs=$2
: "${ANDROID_HOME:?}" "${ANDROID_AVD_HOME:?}"
sdkmanager="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
avdmanager="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
adb="$ANDROID_HOME/platform-tools/adb"
mkdir -p "$logs" "$ANDROID_AVD_HOME"

# « yes » reçoit SIGPIPE quand sdkmanager s'arrête : seul le code de sdkmanager compte.
set +o pipefail
yes | "$sdkmanager" --licenses >/dev/null
yes | "$sdkmanager" --install platform-tools emulator "$image" >/dev/null
set -o pipefail
echo no | "$avdmanager" create avd --force --name ci --package "$image" --device pixel_6 >/dev/null

nohup "$ANDROID_HOME/emulator/emulator" -avd ci -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 4096 -cores 3 >"$logs/emulateur.log" 2>&1 &
emulator_pid=$!

deadline=$((SECONDS + 600))
booted=""
while [ "$booted" != 1 ]; do
  kill -0 "$emulator_pid" 2>/dev/null || { tail -n 50 "$logs/emulateur.log"; echo "::error::émulateur arrêté"; exit 1; }
  [ "$SECONDS" -lt "$deadline" ] || { tail -n 50 "$logs/emulateur.log"; echo "::error::démarrage trop long"; exit 1; }
  sleep 5
  # Sur un runner lent, « Process system isn't responding » peut couvrir l'application pendant ou juste après le
  # démarrage. Posé au plus tôt, donc avant toute boîte ; reposé plus bas, où un échec arrête le script. Un
  # plantage ou un blocage de l'application n'est pas masqué : Android tue alors son processus sans rien
  # demander, l'écran attendu disparaît et Maestro échoue (trace dans logcat-crash.txt).
  timeout 10 "$adb" shell settings put global hide_error_dialogs 1 >/dev/null 2>&1 || true
  booted=$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)
done

"$adb" shell settings put global hide_error_dialogs 1

# sys.boot_completed précède la fin réelle du démarrage : 30 à 75 tâches s'exécutent encore. Attendre que les
# gestionnaires de paquets et de fenêtres répondent en moins de 5 s avec 8 tâches actives au plus (4e champ de
# /proc/loadavg), trois fois de suite. Au-delà de 4 min, avertir et laisser les parcours décider.
deadline=$((SECONDS + 240))
calm=0
while [ "$calm" -lt 3 ]; do
  if [ "$SECONDS" -ge "$deadline" ]; then
    echo "::warning::émulateur encore occupé après 4 min"
    break
  fi
  load=$(timeout 5 "$adb" shell 'pm path android >/dev/null && wm size >/dev/null && cat /proc/loadavg' 2>/dev/null |
    tr -d '\r' || true)
  active=${load%%/*}
  active=${active##* }
  if [[ "$active" =~ ^[0-9]+$ ]] && [ "$active" -le 8 ]; then
    calm=$((calm + 1))
  else
    calm=0
  fi
  echo "calme : $calm/3, charge : ${load:-aucune réponse}"
  sleep 5
done

for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  "$adb" shell settings put global "$setting" 0
done
"$adb" shell input keyevent 82

android=$("$adb" shell getprop ro.build.version.release | tr -d '\r')
api=$("$adb" shell getprop ro.build.version.sdk_full | tr -d '\r')
[ -n "$api" ] || api=$("$adb" shell getprop ro.build.version.sdk | tr -d '\r')
"$adb" shell dumpsys webviewupdate >"$logs/webview.txt"
webview=$(grep -m1 'Current WebView package' "$logs/webview.txt" | sed 's/^ *//' || true)
{
  echo "Image : $image"
  echo "Android $android (API $api)"
  echo "${webview:-WebView : version non lue}"
} | tee "$logs/versions.txt"
