#!/bin/sh
# Entrypoint de l'image nginx (/docker-entrypoint.d, avant le démarrage de nginx) : fichier d'amonts
# persistant créé s'il est absent, sinon validé (lot N2). Un échec arrête le démarrage (visible),
# plutôt qu'un amont implicite.
set -eu
exec /usr/local/bin/taskora-upstream init
