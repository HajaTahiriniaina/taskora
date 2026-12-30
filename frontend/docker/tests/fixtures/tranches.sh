# shellcheck shell=bash
# Preuve « chaque variable d'amont n'attire que ses chemins » (R3). Une clé n'a plus qu'une valeur admise :
# on ne peut plus la commuter par « set ». Un second « web » charge donc amonts-par-tranche.conf, écrit à la
# main et monté tel quel (sans taskora-upstream), où chaque clé vise un port différent de « tranche ».
# À charger après avoir défini ROOT, IMAGE, PREFIX, NET et fail ; appeler stop_slices dans le « trap ».
SLICE_FIXTURES="$ROOT/frontend/docker/tests/fixtures"

start_slices() {
  local ports
  docker run -d --name "$PREFIX-tranche" --network "$NET" --network-alias tranche \
    -v "$SLICE_FIXTURES/amonts-par-tranche.nginx":/etc/nginx/conf.d/default.conf:ro "$IMAGE" > /dev/null
  docker run -d --name "$PREFIX-web-tranches" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 \
    -v "$ROOT/frontend/nginx.conf":/etc/nginx/conf.d/default.conf:ro \
    -v "$SLICE_FIXTURES/amonts-par-tranche.conf":/etc/nginx/taskora-upstreams/upstreams.conf:ro "$IMAGE" > /dev/null
  ports="$(docker inspect -f '{{(index (index .NetworkSettings.Ports "80/tcp") 0).HostPort}} {{(index (index .NetworkSettings.Ports "8088/tcp") 0).HostPort}}' "$PREFIX-web-tranches" 2> /dev/null || true)"
  [ -n "$ports" ] || {
    docker logs "$PREFIX-web-tranches" >&2 || true
    fail "web des amonts par tranche non démarré"
  }
  SLICES="http://127.0.0.1:${ports% *}"
  # shellcheck disable=SC2034 # lu par les scripts qui chargent ce fichier
  SLICES_INTERNAL="http://127.0.0.1:${ports#* }"
  for _ in $(seq 1 60); do
    [ "$(slice_of "$SLICES" GET /api/boards)" = BOARD_T1 ] && return 0
    sleep 0.5
  done
  docker logs "$PREFIX-web-tranches" >&2 || true
  fail "web des amonts par tranche : /api/boards ne répond pas BOARD_T1"
}

stop_slices() {
  docker rm -f "$PREFIX-web-tranches" "$PREFIX-tranche" > /dev/null 2>&1 || true
}

# slice_of <base> <méthode> <chemin> : en-tête X-Amont de la réponse, sinon « HTTP <code> ».
slice_of() {
  local head name opts
  opts=(-X "$2")
  [ "$2" != HEAD ] || opts=(-I)
  head="$(curl -s -g --path-as-is "${opts[@]}" --max-time 10 -D - -o /dev/null "$1$3" | tr -d '\r')" || true
  name="$(sed -n 's/^X-Amont: //p' <<< "$head")"
  [ -n "$name" ] || name="HTTP $(sed -n '1s/^HTTP[^ ]* \([0-9]*\).*/\1/p' <<< "$head")"
  echo "$name"
}

# expect_slice <méthode> <chemin> <clé attendue | « HTTP 404 »>
expect_slice() {
  local got
  got="$(slice_of "$SLICES" "$1" "$2")"
  [ "$got" = "$3" ] || fail "amonts par tranche : $1 $2 → « $got », attendu « $3 »"
}

# Le fichier de test doit définir les mêmes variables que le vrai fichier écrit par taskora-upstream.
check_slice_variables() { # conteneur web réel
  local real test
  real="$(docker exec "$1" cat /etc/nginx/taskora-upstreams/upstreams.conf | sed -n 's/^map "" \$\([a-z0-9_]*\) .*/\1/p')"
  test="$(sed -n 's/^map "" \$\([a-z0-9_]*\) .*/\1/p' "$SLICE_FIXTURES/amonts-par-tranche.conf")"
  if [ -z "$real" ] || [ "$real" != "$test" ]; then
    fail "amonts-par-tranche.conf n'a pas les variables du fichier réel"
  fi
}
