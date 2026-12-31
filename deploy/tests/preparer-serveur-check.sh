#!/usr/bin/env bash
# SC-PROD-521 : deploy/preparer-serveur.sh sur un runner Ubuntu jetable (CI seulement), dont Docker est
# d'abord retiré ; deux passages, le second sans effet.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "preparer-serveur-check.sh : réservé à la CI" >&2; exit 1; }
fail() {
  echo "::error::$1"
  exit 1
}
check() { # libellé, obtenu, attendu
  if [ "$2" = "$3" ]; then echo "OK : $1"; else fail "$1 : « $2 », attendu « $3 »"; fi
}

sudo systemctl stop docker docker.socket containerd
dpkg-query -W -f '${Package}\n' | grep -E '^(docker|containerd|moby)' | xargs sudo apt-get purge -y -q > /dev/null
sudo rm -f /etc/apt/sources.list.d/docker* /usr/local/lib/docker/cli-plugins/docker-compose /usr/libexec/docker/cli-plugins/docker-compose
hash -r
if command -v docker > /dev/null; then fail "Docker toujours présent avant l'essai"; fi
sudo swapoff -a

# Sans clé SSH : le mot de passe reste possible, sinon le serveur serait perdu.
sudo mv /root/.ssh/authorized_keys /root/cle-ecartee 2> /dev/null || true
sudo deploy/preparer-serveur.sh essai | tee /tmp/sortie
[ ! -e /etc/ssh/sshd_config.d/00-taskora.conf ] || fail "mot de passe SSH coupé sans clé"
grep -F "clé SSH" /tmp/sortie > /dev/null || fail "absence de clé non dite"

ssh-keygen -q -t ed25519 -N '' -f /tmp/cle
sudo mkdir -p /root/.ssh
# cloud-init met dans le fichier de root une clé bridée (« se connecter avec ubuntu ») : jamais recopiée.
{ printf 'no-pty,command="echo bridee" '; cat /tmp/cle.pub; } > /tmp/cles
sudo install -m 600 /tmp/cles /root/.ssh/authorized_keys
sudo deploy/preparer-serveur.sh essai
[ ! -e /etc/ssh/sshd_config.d/00-taskora.conf ] || fail "mot de passe SSH coupé avec une clé bridée"
cat /tmp/cle.pub | sudo tee -a /root/.ssh/authorized_keys > /dev/null
sudo deploy/preparer-serveur.sh essai
settings() { sudo cat /etc/fstab /etc/ssh/sshd_config.d/00-taskora.conf /home/essai/.ssh/authorized_keys /etc/sudoers.d/taskora | sha256sum; swapon --show=NAME,SIZE --noheadings; sudo ufw status; }
before="$(settings)"
sudo deploy/preparer-serveur.sh essai
check "second passage sans effet" "$(settings)" "$before"

check "clé utilisable seule recopiée" "$(sudo cat /home/essai/.ssh/authorized_keys)" "$(cat /tmp/cle.pub)"
check "SSH par clé seulement" "$(sudo sshd -T | grep -c -e '^passwordauthentication no' -e '^kbdinteractiveauthentication no')" 2
check "mémoire d'échange" "$(swapon --show=NAME --noheadings)" /swapfile
check "une ligne dans fstab" "$(grep -c '^/swapfile ' /etc/fstab)" 1
sudo ufw status | tee /tmp/pare-feu
grep -E '^Status: active' /tmp/pare-feu > /dev/null || fail "pare-feu inactif"
for port in 22/tcp 80/tcp 443/tcp; do grep -E "^$port +ALLOW" /tmp/pare-feu > /dev/null || fail "port $port fermé"; done
check "autres ports" "$(grep -c ALLOW /tmp/pare-feu)" 6
check "mises à jour automatiques" "$(apt-config dump APT::Periodic::Unattended-Upgrade)" 'APT::Periodic::Unattended-Upgrade "1";'
sudo -iu essai docker run --rm hello-world > /dev/null || fail "docker inutilisable par le compte"
version="$(sudo -iu essai docker compose version --short)"
check "docker compose 2.24.4 au moins" "$(printf '%s\n' 2.24.4 "${version#v}" | sort -V | head -n 1)" 2.24.4
check "sudo du compte" "$(sudo -iu essai sudo -n id -u)" 0
for tool in git jq curl openssl flock; do command -v "$tool" > /dev/null || fail "$tool absent"; done
