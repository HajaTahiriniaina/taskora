#!/bin/sh
# Taskora — paire de clés JWT d'une installation neuve, sans Symfony (phase-8-retrait-symfony.md §2.2).
# Format de Lexik : clé privée RSA 4096 PKCS#8 chiffrée AES-256 par JWT_PASSPHRASE, clé publique PEM, mode 644.
#
#   deux fichiers présents  rien, code 0
#   un seul                 échec, rien n'est écrit
#   aucun                   création ; une clé existante n'est jamais écrasée
#
# La phrase passe par l'environnement : jamais en argument ni dans les journaux.
set -eu

dir="${JWT_KEYS_DIR:-/jwt-keys}"
private="$dir/private.pem"
public="$dir/public.pem"
die() { echo "jwt-keys : $1" >&2; exit 1; }
present() { [ -e "$1" ] || [ -L "$1" ]; }

# Un dossier illisible ne doit pas passer pour un dossier vide.
[ -d "$dir" ] && [ -x "$dir" ] && ls -A "$dir" >/dev/null 2>&1 || die "dossier des clés absent ou illisible : $dir"

found=0
if present "$private"; then found=$((found + 1)); fi
if present "$public"; then found=$((found + 1)); fi
if [ "$found" = 2 ]; then
  [ -f "$private" ] && [ -s "$private" ] && [ -f "$public" ] && [ -s "$public" ] ||
    die "private.pem ou public.pem est vide ou n'est pas un fichier : rien n'est écrit"
  echo "jwt-keys : paire déjà présente, rien à faire."
  exit 0
fi
[ "$found" = 0 ] ||
  die "une seule des deux clés est présente : rien n'est écrit. Sur une installation en service, restaurer la paire depuis la sauvegarde. Sur une installation neuve interrompue (aucun compte), supprimer la clé restante du volume jwt_keys puis relancer."
[ -n "${JWT_PASSPHRASE:-}" ] || die "JWT_PASSPHRASE est vide : rien n'est écrit"
export JWT_PASSPHRASE

umask 077
work=""
done_=0
# Tant que la paire n'est pas complète, tout ce que CETTE exécution a posé est retiré (« -ef » : même
# fichier que notre temporaire, jamais la clé d'un autre).
cleanup() {
  status=$?
  trap '' HUP INT TERM
  if [ -n "$work" ]; then
    if [ "$done_" != 1 ]; then
      if [ "$private" -ef "$work/private.pem" ]; then rm -f "$private"; fi
      if [ "$public" -ef "$work/public.pem" ]; then rm -f "$public"; fi
    fi
    rm -f "$work/private.pem" "$work/public.pem" "$work/err"
    rmdir "$work"
  fi
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' HUP INT TERM

# Temporaires dans le même volume : la mise en place se fait par lien, sans copie partielle visible.
work=$(mktemp -d "$dir/.jwt-keys.XXXXXX") || die "écriture impossible dans $dir"
# En échec, la fin du diagnostic d'openssl est reprise (elle ne contient ni la phrase ni la clé).
failed() { tail -n 3 "$work/err" >&2; die "$1"; }
# « </dev/null » : OpenSSL 4 refuse de déchiffrer la clé quand l'entrée standard est un socket. La dérivation
# de la clé publique, qui déchiffre la clé privée, contrôle la phrase avant toute mise en place.
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:4096 -aes-256-cbc -pass env:JWT_PASSPHRASE \
  -out "$work/private.pem" </dev/null >/dev/null 2>"$work/err" || failed "génération de la clé privée impossible"
openssl pkey -in "$work/private.pem" -passin env:JWT_PASSPHRASE -pubout -out "$work/public.pem" \
  </dev/null >/dev/null 2>"$work/err" || failed "dérivation de la clé publique impossible"
[ -s "$work/private.pem" ] && [ -s "$work/public.pem" ] || die "clé générée vide"
chmod 644 "$work/private.pem" "$work/public.pem"
sync
# « ln » échoue si la destination existe : aucune clé n'est jamais écrasée.
ln "$work/private.pem" "$private" 2>/dev/null || die "private.pem est apparue pendant la génération : rien n'est écrasé, relancer jwt-keys."
ln "$work/public.pem" "$public" 2>/dev/null || die "public.pem est apparue pendant la génération : rien n'est écrasé, relancer jwt-keys."
sync
done_=1
echo "jwt-keys : paire créée (RSA 4096, clé privée chiffrée AES-256)."
