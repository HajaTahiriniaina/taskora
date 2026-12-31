#!/bin/bash
# Prépare un serveur Debian ou Ubuntu neuf pour Taskora (docs/production.md, §3) : outils, Docker officiel,
# mises à jour de sécurité automatiques, mémoire d'échange, pare-feu, compte non root, SSH par clé.
# Usage : sudo deploy/preparer-serveur.sh [compte]     défaut : le compte qui lance sudo, sinon « taskora »
# Peut être relancé sans risque : ne refait que ce qui manque.
set -euo pipefail

say() { echo "preparer-serveur.sh: $*"; }
die() {
  echo "preparer-serveur.sh: ERREUR : $*" >&2
  exit 1
}
[ "$(id -u)" = 0 ] || die "à lancer avec sudo"
account="${1:-${SUDO_USER:-taskora}}"
[ "$account" != root ] || account=taskora
[[ "$account" =~ ^[a-z][a-z0-9_-]*$ ]] || die "nom de compte invalide"
# shellcheck source=/dev/null
. /etc/os-release
case "$ID" in debian | ubuntu) ;; *) die "Debian ou Ubuntu seulement" ;; esac
[ "$(dpkg --print-architecture)" = amd64 ] || die "processeur amd64 (x86-64) obligatoire : les images n'existent que pour lui"

export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -y -q ca-certificates curl git jq openssl gzip util-linux ufw unattended-upgrades sudo openssh-server
printf 'APT::Periodic::Update-Package-Lists "1";\nAPT::Periodic::Unattended-Upgrade "1";\n' > /etc/apt/apt.conf.d/20auto-upgrades

# Dépôt officiel (https://docs.docker.com/engine/install/).
if ! docker compose version > /dev/null 2>&1; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  printf 'Types: deb\nURIs: https://download.docker.com/linux/%s\nSuites: %s\nComponents: stable\nArchitectures: amd64\nSigned-By: /etc/apt/keyrings/docker.asc\n' \
    "$ID" "$VERSION_CODENAME" > /etc/apt/sources.list.d/docker.sources
  apt-get update -q
  apt-get install -y -q docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
fi
systemctl enable --now docker

if [ -z "$(swapon --show --noheadings)" ]; then
  if [ ! -f /swapfile ]; then
    fallocate -l 2G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile > /dev/null
  fi
  swapon /swapfile
  grep '^/swapfile ' /etc/fstab > /dev/null || echo '/swapfile none swap sw 0 0' >> /etc/fstab
  say "2 Go de mémoire d'échange"
fi

# Le compte peut tout faire par docker : sudo sans mot de passe ne lui donne rien de plus.
id "$account" > /dev/null 2>&1 || useradd --create-home --shell /bin/bash "$account"
usermod -aG docker "$account"
echo "$account ALL=(ALL) NOPASSWD:ALL" > /etc/sudoers.d/taskora
chmod 440 /etc/sudoers.d/taskora
keys="$(getent passwd "$account" | cut -d : -f 6)/.ssh/authorized_keys"
# Clés du compte qui lance sudo, sinon de root, sans les clés bridées (command=) que l'hébergeur met à root.
for source in "$(getent passwd "${SUDO_USER:-root}" | cut -d : -f 6)" /root; do
  if [ -s "$keys" ] || [ ! -s "$source/.ssh/authorized_keys" ]; then continue; fi
  usable="$(grep -v 'command=' "$source/.ssh/authorized_keys" | grep -E '(ssh|ecdsa)-' || true)"
  [ -n "$usable" ] || continue
  install -d -m 700 -o "$account" -g "$account" "$(dirname "$keys")"
  install -m 600 -o "$account" -g "$account" /dev/stdin "$keys" <<< "$usable"
done

# Le port SSH réel d'abord : le pare-feu ne doit pas fermer la porte.
mkdir -p /run/sshd
ports="$(sshd -T | sed -n 's/^port //p')"
[ -n "$ports" ] || die "port SSH illisible, pare-feu non activé"
for port in $ports 80 443; do ufw allow "$port/tcp" > /dev/null; done
ufw --force enable > /dev/null

if [ -s "$keys" ]; then
  # « 00- » : la première valeur lue l'emporte.
  printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\n' > /etc/ssh/sshd_config.d/00-taskora.conf
  sshd -t || { rm -f /etc/ssh/sshd_config.d/00-taskora.conf; die "configuration SSH refusée, inchangée"; }
  systemctl reload ssh 2> /dev/null || true
  say "SSH par clé seulement"
else
  say "ATTENTION : aucune clé SSH pour $account, la connexion par mot de passe reste ouverte. Ajouter une clé puis relancer."
fi
say "prêt. Vérifier dans une AUTRE fenêtre que « ssh $account@<serveur> » marche avant de fermer celle-ci."
