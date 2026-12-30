# shellcheck shell=bash
# Preuve « chaque emplacement suit sa route et son amont » (R3, D-AMONTS-FIXES). Les adresses des services sont
# fixes dans nginx.conf : on ne peut plus les commuter. Un second « web » charge donc une COPIE de nginx.conf
# réécrite par « slice_conf » : la branche « legacy » de chaque map $route_<famille>_tN vise « tranche » au port
# de la tranche (nom FAMILLE_TN) ; les maps d'adresse des familles, que suivent /uploads/ et l'écoute 8088, au
# port de la famille (nom FAMILLE). Les relais à adresse constante (import) restent tels quels.
# À charger après avoir défini ROOT, IMAGE, PREFIX, NET et fail ; appeler stop_slices dans le « trap ».
SLICE_FIXTURES="$ROOT/frontend/docker/tests/fixtures"

slice_conf() { # nginx.conf source → copie réécrite sur la sortie standard ; code 1 si une cible manque
  awk '
    function port(name,   fam, t) {
      if (name == "identity") return 8001
      fam = name; t = 0
      if (match(name, /_t[0-9]+$/)) { t = substr(name, RSTART + 2) + 0; fam = substr(name, 1, RSTART - 1) }
      if (fam == "board") return 8010 + t
      if (fam == "attachment") return 8020 + t
      if (fam == "notification") return 8030 + t
      if (fam == "import") return 8040 + t
      return 0
    }
    $1 == "map" && $2 == "$upstream_api_gateway" { cur = $3; sub(/^\$route_/, "", cur) }
    cur != "" && cur != "default" && $1 == "legacy" { print "    legacy  tranche:" port(cur) ";"; routes++; next }
    /^}/ { cur = "" }
    $1 == "map" && $2 == "\"\"" && $3 ~ /^\$upstream_(identity|board|attachment|notification|import)$/ {
      name = $3; sub(/^\$upstream_/, "", name)
      print "map \"\" " $3 " { default \"tranche:" port(name) "\"; }"; families++; next
    }
    { print }
    END { exit !(routes == 13 && families == 5) }
  ' "$1"
}

start_slices() {
  local ports
  SLICE_DIR="$(mktemp -d)"
  chmod 0755 "$SLICE_DIR"
  slice_conf "$ROOT/frontend/nginx.conf" > "$SLICE_DIR/default.conf" \
    || fail "nginx.conf : 13 branches « legacy » et 5 adresses de famille attendues"
  chmod 0644 "$SLICE_DIR/default.conf"
  docker run -d --name "$PREFIX-tranche" --network "$NET" --network-alias tranche \
    -v "$SLICE_FIXTURES/amonts-par-tranche.nginx":/etc/nginx/conf.d/default.conf:ro "$IMAGE" > /dev/null
  docker run -d --name "$PREFIX-web-tranches" --network "$NET" -p 127.0.0.1::80 -p 127.0.0.1::8088 \
    -v "$SLICE_DIR/default.conf":/etc/nginx/conf.d/default.conf:ro \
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
  if [ -n "${SLICE_DIR:-}" ]; then
    rm -f "$SLICE_DIR/default.conf"
    rmdir "$SLICE_DIR" || true
  fi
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
