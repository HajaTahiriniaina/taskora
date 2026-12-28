# shellcheck shell=bash
# Jugement mémoire de la répétition T2 d'import (IT2-4, décision de Paul du 28/12/2026) : mémoire ANONYME du
# cgroup, relevée en continu, maximum gardé ; oom_kill à 0 ; aucun redémarrage ni code 137. memory.peak compte
# le cache de fichiers, que le noyau reprend : il est affiché sans juger. Une lecture en échec est rouge.
# A charger avec « . ». Testé sans Docker par test-memoire-import-t2.sh.

RELEVE_INTERVALLE_S=0.02 # pause entre deux relevés (environ 50 par seconde)
RELEVE_TROU_MAX_MS=1000  # au-delà, un pic a pu passer : le relevé est rouge

# releve_memoire SORTIE DOSSIER_CGROUP : à lancer avec « & » (exec : $! est le relevé). Une ligne par relevé,
# « millisecondes anon file » ou « millisecondes illisible ». Sur SIGTERM, dernier relevé puis « FIN ».
releve_memoire() {
  exec perl -MTime::HiRes=time -e '
    my ($sortie, $stat, $pause) = @ARGV;
    my $stop = 0;
    $SIG{TERM} = sub { $stop = 1 };
    open(my $o, ">", $sortie) or die "relevé : $!\n";
    $| = 1;
    select((select($o), $| = 1)[0]);
    while (1) {
      my $dernier = $stop;
      my $t = "";
      if (open(my $f, "<", $stat)) { local $/; $t = <$f> // ""; close $f }
      my ($a) = $t =~ /^anon (\d+)$/m;
      my ($c) = $t =~ /^file (\d+)$/m;
      my $ms = int(time * 1000);
      print $o ($a && defined $c ? "$ms $a $c\n" : "$ms illisible\n");
      last if $dernier;
      select(undef, undef, undef, $pause);
    }
    print $o "FIN\n";
  ' "$1" "$2/memory.stat" "$RELEVE_INTERVALLE_S"
}

# juger_memoire SERVICE LIMITE_MIO RELEVE DOSSIER_CGROUP "RestartCount OOMKilled ExitCode Running"
# Ecrit une ligne (mesures, puis les causes d'un rouge). Code 0 si tout est tenu, 1 sinon.
juger_memoire() {
  local service=$1 limite=$2 releve=$3 cg=$4 etat=$5 mesures causes="" oom pic restarts killed code running reste
  if ! mesures=$(awk -v limite="$limite" -v trou_max="$RELEVE_TROU_MAX_MS" '
    function rouge(c) { causes = causes " ; " c }
    $0 == "FIN" { fin = 1; next }
    { if (n && $1 - avant > trou) trou = $1 - avant; avant = $1; n++ }
    NF != 3 || $2 + 0 <= 0 { illisibles++; next }
    { lus++; if ($2 + 0 > a) a = $2 + 0; if ($3 + 0 > f) f = $3 + 0 }
    END {
      if (!n) rouge("relevé vide")
      else if (!fin) rouge("relevé interrompu avant la fin")
      if (illisibles) rouge(illisibles " relevés illisibles")
      if (trou > trou_max) rouge("trou de " trou " ms dans le relevé")
      if (a > limite * 1048576) rouge("mémoire anonyme au-dessus de la limite")
      if (lus) printf "anonyme au plus %d Mio (limite %d), cache de fichiers au plus %d Mio, %d relevés, intervalle au plus %d ms", a / 1048576, limite, f / 1048576, lus, trou
      else printf "anonyme non mesurée (limite %d)", limite
      print "|" causes
    }' "$releve" 2> /dev/null); then
    mesures="anonyme non mesurée (limite $limite)| ; relevé vide"
  fi
  causes=${mesures#*|}
  mesures=${mesures%%|*}

  oom=$(awk '$1 == "oom_kill" && $2 ~ /^[0-9]+$/ { print $2 }' "$cg/memory.events" 2> /dev/null) || oom=""
  case "$oom" in
    0) ;;
    '' | *[!0-9]*) oom=illisible causes="$causes ; oom_kill illisible" ;;
    *) causes="$causes ; oom_kill $oom" ;;
  esac
  pic=$(cat "$cg/memory.peak" 2> /dev/null) || pic=""
  case "$pic" in
    '' | *[!0-9]*) pic=illisible causes="$causes ; memory.peak illisible" ;;
    *) pic="$((pic / 1048576)) Mio" ;;
  esac
  read -r restarts killed code running reste <<< "$etat"
  if [ -z "$running" ] || [ -n "$reste" ]; then
    causes="$causes ; état du conteneur illisible"
  else
    [ "$restarts" = 0 ] || causes="$causes ; redémarrages $restarts"
    [ "$killed" = false ] || causes="$causes ; OOMKilled $killed"
    [ "$code" = 0 ] || causes="$causes ; code de sortie $code"
    [ "$running" = true ] || causes="$causes ; conteneur arrêté"
  fi
  echo "mémoire $service : $mesures, memory.peak $pic (information), oom_kill $oom, état « $etat »$causes"
  [ -z "$causes" ]
}
