#!/usr/bin/env bash
# Contrôle de fuite sur les journaux de la pile e2e (docs/ci/requests/backend.md AT3 point 6.5, AT9.4).
#
#   attachment-leak-check.sh <dossier avec compose-*.log (toute la pile) et attachment-*.log (sans préfixe)>
#
# compose-*.log : secrets éphémères (lus dans l'environnement du job), identifiants AWS factices,
# jetons et URL présignées. attachment-*.log, à tout niveau : en plus, noms, clés, comptes, jetons,
# traces de pile. Les journaux d'api ne sont pas soumis aux motifs d'attachment (AF-T1-11).
# En cas de fuite, les journaux sont supprimés ; seuls les NOMS des motifs sont affichés.
set -euo pipefail

dir="$1"
shopt -s nullglob
all=("$dir"/compose-*.log)
att=("$dir"/attachment-*.log)
if [ "${#all[@]}" -eq 0 ] || [ "${#att[@]}" -eq 0 ]; then
  echo "::error::aucun journal à contrôler"
  exit 1
fi
leak=""
found() { leak="$leak $1"; }

# --- tous les journaux
for name in JWT_PASSPHRASE INTERNAL_API_SECRET INTERNAL_SECRET_IDENTITY_TO_BOARD INTERNAL_SECRET_BOARD_TO_SYMFONY INTERNAL_SECRET_BOARD_TO_ATTACHMENT BOARD_DB_PASSWORD IDENTITY_DB_PASSWORD ATTACHMENT_DB_PASSWORD DB_PASSWORD DB_ROOT_PASSWORD INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT NOTIFICATION_DB_PASSWORD IMPORT_DB_PASSWORD NOTIFICATION_VAPID_PRIVATE_KEY; do
  if [ -n "${!name:-}" ] && grep -qF -- "${!name}" "${all[@]}" "${att[@]}"; then found "$name"; fi
done
for fake in ci-api-access-key-factice ci-api-secret-key-factice ci-attachment-access-key-factice ci-attachment-secret-key-factice compat-test-secret-key-factice; do
  if grep -qF -- "$fake" "${all[@]}" "${att[@]}"; then found "identifiant-AWS($fake)"; fi
done
if grep -qE 'eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+' "${all[@]}"; then found jeton-JWT; fi
# Paramètres d'URL présignée : seule la valeur masquée « … » est admise (DV-4).
# Pas de « grep -q » en fin de tube : sous pipefail, son arrêt anticipé tue l'amont (SIGPIPE, 141)
# et la fuite détectée serait ignorée. Les valeurs non masquées sont collectées, jamais affichées.
for param in X-Amz-Signature X-Amz-Credential X-Amz-Security-Token; do
  bad="$(grep -ohE "$param=[^&[:space:]\"']*" "${all[@]}" | grep -vxF "$param=…" || true)"
  if [ -n "$bad" ]; then found "$param-en-clair"; fi
done

# --- T4 : lignes de board, web et attachment relatives à /internal/ (docs/ci/requests/attachment-t4.md) :
# ni clé de stockage ni nom semé (les secrets sont déjà contrôlés sur tous les journaux, ci-dessus).
internal="$(grep -hE '^(board|web|attachment)-[0-9]+ +\|.*/internal/' "${all[@]}" || true)"
if grep -qE '[0-9]{4}/[0-9]{2}/[a-f0-9]{32}' <<< "$internal"; then found "clé-de-stockage(/internal/)"; fi
if grep -qF 't4-compat-' <<< "$internal"; then found "« t4-compat- »(/internal/)"; fi

# --- journaux d'attachment, tous niveaux
bad="$(grep -ohE "X-Amz-Signature=[^&[:space:]\"']*" "${att[@]}" | grep -vxF 'X-Amz-Signature=…' || true)"
if [ -n "$bad" ]; then found "X-Amz-Signature(attachment)"; fi
tab="$(printf '\t')"
# Liste fixe des noms semés par T1MirrorSeed et CrossWritersReadCompatTest ; les nouvelles classes
# préfixent fichiers et comptes par « att-compat- » (AT9.0 P3).
for fixed in 'X-Amz-Credential=' 'response-content-disposition' 'Bearer ' 'eyJ' '@exemple.test' 'att-compat-' \
  png.png pdf-minimal.pdf image.svg donnees.csv renomme.pdf "${tab}at " '\tat '; do
  if grep -qF -- "$fixed" "${att[@]}"; then found "« ${fixed//$tab/TAB} »(attachment)"; fi
done
# Noms de fichiers des passes de T2 (docs/ci/requests/attachment-t2.md §2.4). Contrôlés à tout niveau,
# donc a fortiori dans les lignes INFO.
for fixed in 'Rapport final' 'Retour été' 'Aller été' 'retour.pdf' 'renomme-par-' 'options.pdf' 'texte.pdf' \
  'vignette.png' 'droits.png' 'a-supprimer.png' 'rapport.pdf' 'paysage.jpg' 'gros.bin' 'lettre.docx' 'Échéancier'; do
  if grep -qF -- "$fixed" "${att[@]}"; then found "« $fixed »(attachment)"; fi
done
# Noms de fichiers des passes de T3 (docs/ci/requests/attachment-t3.md §2.4).
for fixed in 'budget.xlsx' 'Rapport.DOCX' 'note.rtf' 'archive.zip' 'page.pdf' 'photo.png' 'a.docx' \
  'panne.docx' 'retour.docx'; do
  if grep -qF -- "$fixed" "${att[@]}"; then found "« $fixed »(attachment)"; fi
done
# Aucune URL de Gotenberg dans les lignes INFO. Sans « grep -q » en fin de tube (voir plus haut).
bad="$(grep -hE ' INFO ' "${att[@]}" | grep -E 'converter:3000|/forms/libreoffice' || true)"
if [ -n "$bad" ]; then found "URL-Gotenberg(attachment,INFO)"; fi
if grep -qE '[0-9]{4}/[0-9]{2}/[a-f0-9]{32}' "${att[@]}"; then found "clé-de-stockage(attachment)"; fi
if grep -qE '^[[:space:]]+at [a-z]' "${att[@]}"; then found "trace-de-pile(attachment)"; fi

if [ -n "$leak" ]; then
  rm -f "${all[@]}" "${att[@]}"
  echo "::error::Fuite dans les journaux compose :$leak (journaux non publiés)."
  exit 1
fi
echo "Aucune fuite dans ${#all[@]} journaux compose et ${#att[@]} journaux d'attachment."
