# shellcheck shell=bash
# Réponses que nginx rend lui-même en « legacy » (SC-RETRAIT-009 et 010, phase 8 §3), lues octet par octet.
HEALTH_BODY='{"status":"ok","app":"Taskora"}'
NOTFOUND_BODY='{"error":"Ressource introuvable."}'

# legacy_answer <port> <méthode> <URI> <health|notfound> [jeton] : rien et code 0 si la réponse est exacte,
# sinon la différence sur la sortie standard et code 1. Contrôle le statut, la liste complète des en-têtes
# et le corps à l'octet près ; HEAD n'a pas de corps.
legacy_answer() {
  local port="$1" method="$2" uri="$3" kind="$4" auth="" d cr=$'\r' status body names got n problem=""
  if [ "$kind" = health ]; then
    status="HTTP/1.1 200 OK" body="$HEALTH_BODY"
  else
    status="HTTP/1.1 404 Not Found" body="$NOTFOUND_BODY"
  fi
  [ -z "${5:-}" ] || auth="Authorization: Bearer $5$cr"$'\n'
  d="$(mktemp -d)"
  if ! exec 3<> "/dev/tcp/127.0.0.1/$port"; then
    rmdir "$d"
    echo "connexion refusée"
    return 1
  fi
  printf '%s %s HTTP/1.1\r\nHost: taskora.test\r\nContent-Length: 0\r\nConnection: close\r\n%s\r\n' \
    "$method" "$uri" "$auth" >&3
  cat <&3 > "$d/brut"
  exec 3>&-
  sed "/^$cr\$/q" "$d/brut" > "$d/tete"
  n="$(($(wc -c < "$d/tete")))"
  tail -c "+$((n + 1))" "$d/brut" > "$d/corps"
  tr -d '\r' < "$d/tete" > "$d/lignes"
  got="$(head -n 1 "$d/lignes")"
  [ "$got" = "$status" ] || problem="statut « $got »"
  names="$(sed -n '2,$s/^\([^:]*\):.*/\1/p' "$d/lignes" | tr '[:upper:]' '[:lower:]' | LC_ALL=C sort | tr '\n' ' ')"
  [ "$names" = "cache-control connection content-length content-type date server x-content-type-options " ] \
    || problem="$problem ; en-têtes « $names»"
  for n in "Content-Type: application/json" "Cache-Control: no-cache, private" "X-Content-Type-Options: nosniff" \
    "Content-Length: ${#body}"; do
    got="$(grep -i "^${n%%:*}:" "$d/lignes" || true)"
    [ "${got#*: }" = "${n#*: }" ] || problem="$problem ; ${n%%:*} « ${got#*: } »"
  done
  [ "$method" != HEAD ] || body=""
  printf '%s' "$body" | cmp -s - "$d/corps" || problem="$problem ; corps « $(head -c 200 "$d/corps") »"
  rm -f "$d/brut" "$d/tete" "$d/corps" "$d/lignes"
  rmdir "$d"
  [ -z "$problem" ] || {
    echo "$problem"
    return 1
  }
}

# relayed_untouched <base> <méthode> <chemin> : la réponse vient d'un amont factice (X-Amont) et nginx n'y a
# ajouté aucun en-tête de ses propres réponses (les amonts factices n'en posent aucun ; leur Content-Type
# est « text/plain »).
relayed_untouched() {
  local head opts
  opts=(-X "$2")
  [ "$2" != HEAD ] || opts=(-I)
  head="$(curl -s "${opts[@]}" --max-time 10 -D - -o /dev/null "$1$3" | tr -d '\r')" || return 1
  grep -qi '^X-Amont:' <<< "$head" || return 1
  if grep -qiE '^(Cache-Control|X-Content-Type-Options):' <<< "$head"; then return 1; fi
  [ "$(grep -ci '^Content-Type:' <<< "$head")" = 1 ] && grep -qix 'Content-Type: text/plain' <<< "$head"
}
