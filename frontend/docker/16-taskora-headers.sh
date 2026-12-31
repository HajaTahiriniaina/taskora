#!/bin/sh
# Entrypoint de l'image nginx : en-têtes de sécurité de l'application (SC-PROD-205), écrits au démarrage
# dans /etc/nginx/taskora-headers/, inclus par les emplacements statiques de nginx.conf.
#
# CSP, ce que le front utilise :
#   script-src 'self'            paquets Angular seuls (CSS critique non incorporé : angular.json), sans
#                                « unsafe-eval » ni script en ligne ;
#   style-src 'unsafe-inline'    NÉCESSAIRE : Angular, Tiptap et SweetAlert2 injectent des <style> à
#                                l'exécution ; le texte riche et les e-mails affichés (cadre srcdoc, qui
#                                hérite de cette CSP) portent des attributs « style » et des <style> ;
#   img-src https: http:         images distantes du texte riche (descriptions reprises de Trello), images
#                                distantes d'un e-mail sur demande, redirections vers le stockage ;
#   data:, blob:                 icône en CSS, images « cid: » d'un e-mail, fichiers créés dans la page ;
#   frame-src, media-src         /uploads/ (PDF, vidéo, audio), redirigé vers S3 : TASKORA_STORAGE_ORIGIN,
#                                sinon origines déduites des AWS_S3_* (docker-compose.attachment-s3.yml) ;
#   worker-src, manifest-src     service worker Web Push et manifeste, tous deux sur le site.
# Les polices sont servies par le site (lot 6) : aucun hôte tiers.
# X-Robots-Tag : service privé sur invitation, jamais référencé (SC-PROD-211 ; voir aussi public/robots.txt).
# Argument facultatif : dossier de sortie (contrôles).
set -eu

dir="${1:-/etc/nginx/taskora-headers}"
storage=""

# Rien d'autre qu'une origine ne doit entrer dans la directive.
is_origin() {
  case "$1" in *[!A-Za-z0-9.:/-]*) return 1 ;; esac
  printf '%s\n' "$1" | grep -Eq '^https?://[A-Za-z0-9.-]+(:[0-9]+)?$'
}
derive() { # variable d'où vient l'origine, origine
  if is_origin "$2"; then
    storage="$storage $2"
  else
    echo "taskora-headers: AVERTISSEMENT : $1 ne donne pas d'origine valable, aperçus S3 bloqués par la CSP." >&2
  fi
}
origin_of() { printf '%s' "$1" | sed 's|^\([^:/]*://[^/?#]*\).*|\1|'; }

if [ -n "${TASKORA_STORAGE_ORIGIN:-}" ]; then
  set -f
  for origin in $TASKORA_STORAGE_ORIGIN; do
    if ! is_origin "$origin"; then
      echo "taskora-headers: ERREUR : TASKORA_STORAGE_ORIGIN n'est pas une liste d'origines." >&2
      exit 1
    fi
    storage="$storage $origin"
  done
elif [ -n "${AWS_S3_BUCKET:-}" ]; then
  # Mêmes adresses que S3ObjectStorage (attachment-service), tenues ensemble par storage-origins.csv.
  if [ -n "${AWS_S3_PUBLIC_URL:-}" ]; then
    derive AWS_S3_PUBLIC_URL "$(origin_of "$AWS_S3_PUBLIC_URL")"
  fi
  if [ -n "${AWS_S3_ENDPOINT:-}" ]; then
    derive AWS_S3_ENDPOINT "$(origin_of "$AWS_S3_ENDPOINT")"
  else
    # Le SDK Java garde l'adresse mondiale pour us-east-1.
    case "${AWS_S3_REGION:-}" in
      us-east-1) host=s3.amazonaws.com ;;
      *) host="s3.${AWS_S3_REGION:-}.amazonaws.com" ;;
    esac
    # Un bucket dont le nom porte un point est adressé par le chemin (certificat TLS).
    case "$AWS_S3_BUCKET" in
      *[!a-z0-9-]*) ;;
      *) host="$AWS_S3_BUCKET.$host" ;;
    esac
    derive AWS_S3_REGION "https://$host"
  fi
fi

csp="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https: http:; font-src 'self' data:; media-src 'self' blob:$storage; frame-src 'self'$storage; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"

mkdir -p "$dir"
cat > "$dir/app.conf" << EOF
# Écrit par 16-taskora-headers.sh au démarrage.
add_header Content-Security-Policy "$csp" always;
add_header X-Content-Type-Options nosniff always;
add_header Referrer-Policy same-origin always;
add_header X-Frame-Options DENY always;
add_header X-Robots-Tag "noindex, nofollow" always;
EOF
