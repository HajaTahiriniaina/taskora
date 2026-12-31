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
#   frame-src, media-src         /uploads/ (PDF, vidéo, audio), redirigé vers S3 : TASKORA_STORAGE_ORIGIN ;
#   worker-src, manifest-src     service worker Web Push et manifeste, tous deux sur le site.
# Les polices sont servies par le site (lot 6) : aucun hôte tiers.
set -eu

origins="${TASKORA_STORAGE_ORIGIN:-}"
storage=""
set -f
for origin in $origins; do
  # Rien d'autre qu'une origine ne doit entrer dans la directive.
  if ! printf '%s\n' "$origin" | grep -Eq '^https?://[A-Za-z0-9.-]+(:[0-9]+)?$'; then
    echo "taskora-headers: ERREUR : TASKORA_STORAGE_ORIGIN n'est pas une liste d'origines." >&2
    exit 1
  fi
  storage="$storage $origin"
done

csp="default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https: http:; font-src 'self' data:; media-src 'self' blob:$storage; frame-src 'self'$storage; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"

mkdir -p /etc/nginx/taskora-headers
cat > /etc/nginx/taskora-headers/app.conf << EOF
# Écrit par 16-taskora-headers.sh au démarrage.
add_header Content-Security-Policy "$csp" always;
add_header X-Content-Type-Options nosniff always;
add_header Referrer-Policy same-origin always;
add_header X-Frame-Options DENY always;
EOF
