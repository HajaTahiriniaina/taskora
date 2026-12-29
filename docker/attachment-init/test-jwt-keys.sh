#!/bin/sh
# SC-RETRAIT-005 — générateur de la paire de clés JWT (jwt-keys). Sans Docker ; joué aussi dans l'image
# (busybox + OpenSSL d'Alpine). Usage : test-jwt-keys.sh [chemin du générateur]
set -eu
# Les appels à openssl du test lui-même ne doivent pas hériter d'un socket (voir le cas « stdin »).
exec </dev/null

here=$(cd "$(dirname "$0")" && pwd)
generator="${1:-$here/jwt-keys.sh}"
[ -f "$generator" ] || { echo "KO : générateur absent : $generator" >&2; exit 1; }
real_openssl=$(command -v openssl)
real_ln=$(command -v ln)
work=$(mktemp -d "${TMPDIR:-/tmp}/jwt-keys-test.XXXXXX")
trap 'rm -rf "$work"' EXIT

# Espaces, apostrophe et « $ » : la phrase ne doit subir aucune interprétation.
secret="phrase d'essai \$HOME $$ ne-pas-journaliser"
failures=0
ko() { echo "KO : $*" >&2; failures=$((failures + 1)); }

# openssl espion : note ses arguments, puis applique la panne demandée au moment de « -pubout ».
mkdir "$work/bin"
cat >"$work/bin/openssl" <<EOF
#!/bin/sh
printf '%s\n' "\$@" >>"$work/argv"
if IFS= read -r line; then echo "\$line" >>"$work/stdin-seen"; fi
case " \$* " in
  *" -pubout "*)
    case "\${FAULT:-}" in
      pubout) exit 1 ;;
      term) kill -TERM \$PPID; sleep 1; exit 1 ;;
      concurrent) echo "cle d'un autre" >"\$JWT_KEYS_DIR/public.pem" ;;
    esac ;;
esac
exec "$real_openssl" "\$@"
EOF
cat >"$work/bin/ln" <<EOF
#!/bin/sh
"$real_ln" "\$@" || exit 1
case "\${FAULT:-} \$*" in
  "term-after-first-link "*/private.pem) kill -TERM \$PPID; sleep 1 ;;
esac
EOF
chmod +x "$work/bin/openssl" "$work/bin/ln"

new_dir() { dir="$work/$1"; mkdir "$dir"; }
run() { # [phrase] ; sortie dans $work/out, code dans $code
  code=0
  JWT_KEYS_DIR="$dir" JWT_PASSPHRASE="${1-$secret}" FAULT="${FAULT:-}" PATH="$work/bin:$PATH" \
    sh "$generator" <"${STDIN_FILE:-/dev/null}" >"$work/out" 2>&1 || code=$?
  cat "$work/out" >>"$work/log"
}
listing() { ls -A "$dir" | tr '\n' ' '; }
sums() { (cd "$dir" && for f in *.pem; do cksum "$f"; ls -l "$f"; done); }

# Aucun fichier : une paire conforme.
new_dir empty
run
[ "$code" = 0 ] || ko "dossier vide : code $code ($(cat "$work/out"))"
[ "$(listing)" = "private.pem public.pem " ] || ko "dossier vide : contenu « $(listing) »"
if [ "$code" = 0 ]; then
  [ "$(head -n 1 "$dir/private.pem")" = "-----BEGIN ENCRYPTED PRIVATE KEY-----" ] || ko "clé privée non PKCS#8 chiffré"
  "$real_openssl" asn1parse -in "$dir/private.pem" >"$work/asn1"
  grep -i 'aes-256-cbc' "$work/asn1" >/dev/null || ko "clé privée non chiffrée en AES-256"
  "$real_openssl" rsa -pubin -in "$dir/public.pem" -text -noout >"$work/text"
  grep '4096 bit' "$work/text" >/dev/null || ko "clé publique non RSA 4096"
  JWT_PASSPHRASE="$secret" "$real_openssl" pkey -in "$dir/private.pem" -passin env:JWT_PASSPHRASE -pubout \
    >"$work/derived" 2>/dev/null || ko "clé privée illisible avec la phrase"
  cmp -s "$work/derived" "$dir/public.pem" || ko "les deux clés ne forment pas une paire"
  if JWT_PASSPHRASE="fausse" "$real_openssl" pkey -in "$dir/private.pem" -passin env:JWT_PASSPHRASE \
    -noout >/dev/null 2>&1; then ko "clé privée lisible avec une mauvaise phrase"; fi
  for f in private.pem public.pem; do
    mode=$(ls -l "$dir/$f" | cut -c1-10)
    [ "$mode" = "-rw-r--r--" ] || ko "$f : droits $mode, attendu 644"
  done

  # Deux fichiers : rien ne change, sans même avoir besoin de la phrase.
  before=$(sums)
  run ""
  [ "$code" = 0 ] || ko "paire présente : code $code"
  [ "$(sums)" = "$before" ] || ko "paire présente : fichiers modifiés"
  [ "$(listing)" = "private.pem public.pem " ] || ko "paire présente : contenu « $(listing) »"
fi

# L'entrée standard de l'appelant n'atteint jamais openssl : « compose run » la transmet, et OpenSSL 4
# refuse alors de déchiffrer la clé quand c'est un socket, malgré « -passin env: ».
new_dir stdin
echo "autre chose" >"$work/input"
STDIN_FILE="$work/input"
run
STDIN_FILE=
[ "$code" = 0 ] || ko "entrée standard non vide : code $code"
[ ! -e "$work/stdin-seen" ] || ko "openssl reçoit l'entrée standard de l'appelant"

# Un seul fichier : échec, rien n'est écrit.
for only in private public; do
  new_dir "only-$only"
  echo "contenu existant" >"$dir/$only.pem"
  before=$(sums)
  run
  [ "$code" != 0 ] || ko "seule $only.pem : succès"
  [ "$(listing)" = "$only.pem " ] || ko "seule $only.pem : contenu « $(listing) »"
  [ "$(sums)" = "$before" ] || ko "seule $only.pem : fichier modifié"
  # Installation neuve interrompue : il n'y a pas de sauvegarde, le message dit quoi faire.
  grep -F "installation neuve interrompue" "$work/out" >/dev/null || ko "seule $only.pem : reprise d'une installation neuve non dite"
  grep -F "sauvegarde" "$work/out" >/dev/null || ko "seule $only.pem : sauvegarde non citée"
done

# Deux fichiers dont un vide : échec, rien n'est écrit.
new_dir truncated
: >"$dir/private.pem"
echo "contenu existant" >"$dir/public.pem"
before=$(sums)
run
[ "$code" != 0 ] || ko "fichier vide : succès"
[ "$(sums)" = "$before" ] || ko "fichier vide : fichiers modifiés"

# Sans phrase : échec, rien n'est écrit.
new_dir no-passphrase
run ""
[ "$code" != 0 ] || ko "phrase vide : succès"
[ -z "$(listing)" ] || ko "phrase vide : contenu « $(listing) »"

# Dossier absent : échec (jamais un succès par défaut de lecture).
dir="$work/absent"
run
[ "$code" != 0 ] || ko "dossier absent : succès"

# Atomicité : panne ou signal en cours de route, aucun fichier ne reste.
for fault in pubout term term-after-first-link; do
  new_dir "fault-$fault"
  FAULT=$fault
  run
  FAULT=
  [ "$code" != 0 ] || ko "panne $fault : succès"
  [ -z "$(listing)" ] || ko "panne $fault : reste « $(listing) »"
done

# Une clé apparue entre-temps n'est jamais écrasée, et aucune moitié de paire ne reste.
new_dir concurrent
FAULT=concurrent
run
FAULT=
[ "$code" != 0 ] || ko "écriture concurrente : succès"
[ "$(listing)" = "public.pem " ] || ko "écriture concurrente : contenu « $(listing) »"
[ "$(cat "$dir/public.pem" 2>/dev/null)" = "cle d'un autre" ] || ko "écriture concurrente : clé écrasée"
grep -F "relancer jwt-keys" "$work/out" >/dev/null || ko "écriture concurrente : reprise non dite"

# La phrase : ni en argument, ni dans les sorties.
[ -s "$work/argv" ] || ko "openssl espion jamais appelé"
if grep -F -e "ne-pas-journaliser" "$work/argv" >/dev/null; then ko "phrase passée en argument"; fi
if grep -F -e "ne-pas-journaliser" "$work/log" >/dev/null; then ko "phrase écrite au journal"; fi
if grep -e 'PRIVATE KEY' "$work/log" >/dev/null; then ko "clé écrite au journal"; fi

[ "$failures" = 0 ] || { echo "test-jwt-keys : $failures échec(s)" >&2; exit 1; }
echo "test-jwt-keys : OK"
