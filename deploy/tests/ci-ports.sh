#!/usr/bin/env bash
# CI seulement : les ports publiés sans adresse n'écoutent que sur 127.0.0.1. Certains runners ont leur propre
# programme sur 127.0.0.2:443, ce qui interdit 0.0.0.0:443. La publication réelle (toutes les adresses) est
# contrôlée par compose-check.sh. Redémarre Docker : à lancer avant tout conteneur.
set -euo pipefail

[ "${CI:-}" = true ] || { echo "ci-ports.sh : réservé à la CI" >&2; exit 1; }
config="$({ sudo cat /etc/docker/daemon.json 2> /dev/null || echo '{}'; } \
  | jq '."default-network-opts".bridge."com.docker.network.bridge.host_binding_ipv4" = "127.0.0.1"')"
sudo mkdir -p /etc/docker
sudo tee /etc/docker/daemon.json <<< "$config"
sudo systemctl restart docker
