#!/bin/bash
# Tests du jugement mémoire de la répétition T2 d'import (memoire-import-t2.sh, IT2-4), avec un faux dossier
# cgroup : aucune commande Docker, aucun secret. Usage : test-memoire-import-t2.sh
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/test-memoire-i2.XXXXXX") || exit 1
ko=0
PID=""
ok() { echo "OK    $*"; }
bad() { echo "ECHEC $*"; ko=1; }
fin() {
  [ -z "$PID" ] || kill -KILL "$PID" 2> /dev/null
  rm -f "$T/cg/memory.stat" "$T/cg/memory.events" "$T/cg/memory.peak" "$T/cg/tmp" "$T/releve" "$T/faux"
  rmdir "$T/cg" "$T" 2> /dev/null
}
trap fin EXIT
# shellcheck source=memoire-import-t2.sh
. "$OPS/memoire-import-t2.sh" || exit 1
mkdir "$T/cg"
M=1048576
SAIN="0 false 0 true" # RestartCount OOMKilled ExitCode Running
# Ecritures atomiques : le relevé ne doit pas tomber sur un fichier à moitié écrit.
stat_cg() { # anon_octets fichier_octets
  printf 'anon %s\nfile %s\nshmem 0\n' "$1" "$2" > "$T/cg/tmp" && mv "$T/cg/tmp" "$T/cg/memory.stat"
}
sain() {
  stat_cg $((200 * M)) $((780 * M))
  printf 'low 0\nhigh 0\nmax 700\noom 0\noom_kill 0\n' > "$T/cg/memory.events"
  echo $((1024 * M)) > "$T/cg/memory.peak"
}
lignes() {
  local n=0
  [ ! -f "$T/releve" ] || n=$(grep -c . "$T/releve")
  echo "$n"
}
suite() { # attend trois relevés de plus (10 s au plus)
  local but fin_s=$((SECONDS + 10))
  but=$(($(lignes) + 3))
  until [ "$(lignes)" -ge "$but" ]; do
    [ "$SECONDS" -lt "$fin_s" ] || { bad "relevé muet"; return 1; }
    sleep 0.02
  done
}
demarrer() {
  rm -f "$T/releve"
  releve_memoire "$T/releve" "$T/cg" &
  PID=$!
  suite
}
arreter() {
  kill -TERM "$PID"
  wait "$PID"
  PID=""
}
juge() { # libellé code_attendu motif [limite] [état]
  local m r
  m=$(juger_memoire attachment "${4:-921}" "$T/releve" "$T/cg" "${5-$SAIN}")
  r=$?
  if [ "$r" != "$2" ]; then bad "$1 : code $r, attendu $2 ($m)"
  elif ! grep -qF -- "$3" <<< "$m"; then bad "$1 : « $3 » absent de « $m »"
  else ok "$1"; fi
}

sain; demarrer; suite; arreter
juge "cache au-delà de la limite, mémoire anonyme basse : vert" 0 "anonyme au plus 200 Mio"
juge "memory.peak affiché sans juger" 0 "memory.peak 1024 Mio (information)"
juge "cache de fichiers affiché" 0 "cache de fichiers au plus 780 Mio"

sain; demarrer; stat_cg $((950 * M)) 0; suite; stat_cg $((200 * M)) 0; suite; arreter
juge "pic anonyme bref au-dessus de la limite : rouge, maximum gardé" 1 "anonyme au plus 950 Mio"
juge "même relevé sous la limite d'import : vert" 0 "anonyme au plus 950 Mio" 1229
sain; stat_cg $((921 * M)) 0; demarrer; arreter
juge "exactement à la limite : vert" 0 "anonyme au plus 921 Mio"
sain; stat_cg $((921 * M + 1)) 0; demarrer; arreter
juge "un octet au-dessus : rouge" 1 "mémoire anonyme au-dessus de la limite"

sain; demarrer; arreter
printf 'oom 1\noom_kill 1\n' > "$T/cg/memory.events"
juge "oom_kill à 1 : rouge" 1 "oom_kill 1"
printf 'oom 0\n' > "$T/cg/memory.events"
juge "oom_kill absent de memory.events : rouge" 1 "oom_kill illisible"
rm -f "$T/cg/memory.events"
juge "memory.events illisible : rouge" 1 "oom_kill illisible"

sain
: > "$T/releve"
juge "relevé vide : rouge" 1 "relevé vide"
rm -f "$T/releve"
juge "relevé absent : rouge" 1 "relevé vide"
echo FIN > "$T/releve"
juge "relevé sans aucune mesure : rouge" 1 "relevé vide"
demarrer; kill -KILL "$PID"; wait "$PID" 2> /dev/null; PID=""
juge "relevé mort avant la fin : rouge" 1 "relevé interrompu"
demarrer; rm -f "$T/cg/memory.stat"; suite; stat_cg $((200 * M)) 0; suite; arreter
juge "memory.stat illisible un instant : rouge" 1 "relevés illisibles"
printf 'file 5\n' > "$T/cg/memory.stat"; demarrer; arreter
juge "memory.stat sans ligne anon : rouge" 1 "relevés illisibles"
stat_cg 0 0; demarrer; arreter
juge "mémoire anonyme nulle : rouge" 1 "relevés illisibles"
sain
printf '1000 %s 0\n3500 %s 0\nFIN\n' $((200 * M)) $((200 * M)) > "$T/releve"
juge "trou de 2,5 s dans le relevé : rouge" 1 "trou de 2500 ms"

sain; demarrer; arreter
juge "redémarrage : rouge" 1 "redémarrages 1" 921 "1 false 0 true"
juge "arrêt pour mémoire signalé par Docker : rouge" 1 "OOMKilled true" 921 "0 true 0 true"
juge "code 137 : rouge" 1 "code de sortie 137" 921 "0 false 137 false"
juge "état du conteneur illisible : rouge" 1 "état du conteneur illisible" 921 ""
rm -f "$T/cg/memory.peak"
juge "memory.peak illisible : rouge" 1 "memory.peak illisible"

# Branchement : la répétition juge les deux services avec leurs limites, et plus sur memory.peak.
R="$OPS/rehearsal-import-t2.sh"
for motif in 'memoire-import-t2.sh' 'juger_memoire' 'import:1229 attachment:921'; do
  if grep -qF -- "$motif" "$R"; then ok "répétition : $motif"; else bad "répétition : « $motif » absent"; fi
done
[ "$ko" = 0 ] && echo "test-memoire-import-t2 : tout passe"
exit "$ko"
