#!/bin/bash
# Installe et démarre les minuteries de Taskora (copie, surveillance, vérification) : docs/production.md, §11.
# Usage : sudo deploy/systemd/installer.sh [--depot <dossier>]   défaut : le dépôt de ce script
#         sudo deploy/systemd/installer.sh --retirer
#         deploy/systemd/installer.sh --rendre <dossier>         écrit seulement les unités (contrôle)
# Les services tournent sous le compte propriétaire du dépôt, qui doit pouvoir utiliser docker.
# Relancer après un déploiement qui change deploy/systemd/.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
DEPOT="$(cd "$HERE/../.." && pwd)"
TARGET=/etc/systemd/system
UNITS="taskora-sauvegarde taskora-surveillance taskora-verification"
MODE=installer
die() {
  echo "installer.sh: ERREUR : $*" >&2
  exit 1
}
while [ "$#" -gt 0 ]; do
  case "$1" in
    --depot) DEPOT="${2:-}"; shift ;;
    --rendre) MODE=rendre TARGET="${2:-}"; shift ;;
    --retirer) MODE=retirer ;;
    *) die "option inconnue : $1" ;;
  esac
  shift || die "valeur manquante"
done

if [ "$MODE" != rendre ]; then [ "$(id -u)" = 0 ] || die "à lancer avec sudo"; fi
if [ "$MODE" = retirer ]; then
  for unit in $UNITS; do
    systemctl disable --now "$unit.timer"
    rm -f "$TARGET/$unit.timer" "$TARGET/$unit.service"
  done
  systemctl daemon-reload
  echo "installer.sh: minuteries retirées"
  exit 0
fi

[[ "$DEPOT" =~ ^/[A-Za-z0-9._/-]+$ ]] || die "chemin du dépôt absolu, sans espace ni caractère spécial"
[ -x "$DEPOT/deploy/surveillance.sh" ] || die "dépôt Taskora introuvable : $DEPOT"
[ -d "$TARGET" ] || die "dossier absent : $TARGET"
owner="$(stat -c %U "$DEPOT")"
for unit in $UNITS; do
  for kind in service timer; do
    sed -e "s#@DEPOT@#$DEPOT#g" -e "s#@UTILISATEUR@#$owner#g" "$HERE/$unit.$kind" > "$TARGET/$unit.$kind"
    chmod 644 "$TARGET/$unit.$kind"
  done
done
[ "$MODE" = installer ] || exit 0
systemctl daemon-reload
for unit in $UNITS; do systemctl enable --now "$unit.timer"; done
echo "installer.sh: minuteries en marche (compte $owner) ; les voir : systemctl list-timers 'taskora-*'"
