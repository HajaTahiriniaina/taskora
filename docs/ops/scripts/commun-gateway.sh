#!/bin/bash
# Fonctions communes à la bascule de la gateway (go-gateway.sh, check-gateway.sh, retour-gateway.sh).
# Plan : docs/ops/plan-deploiement-gateway.md. A SOURCER après session.sh, avec OPS et D définis.
# Nombres, états et routes seulement : aucune valeur du .env, aucun jeton, aucun contenu n'est affiché.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2034 # variables lues par les scripts qui sourcent celui-ci
PILE="web api board identity database converter notification attachment import gateway"
# Une route par famille, sans jeton : la gateway juge elle-même les routes protégées, /api/health la traverse.
ROUTES_SONDE="/api/health /api/me /api/boards /api/notifications /api/push /api/attachments/999999999/content /api/boards/999999999/trello-files"
# Ce que la répétition a joué et que le go déploie ; les scripts sont comparés à part (worktree des scripts).
# Seuls les scripts que la bascule exécute : les trois entrées et ce qu'elles sourcent ou appellent
# (liste vérifiée par test-gardes-gateway.sh). Les scripts des autres tranches n'invalident pas la répétition.
REP_SCRIPTS="go-gateway.sh check-gateway.sh retour-gateway.sh commun-gateway.sh session.sh precontrole.sh"
REP_CHEMINS="services/gateway services/security-jwt services/config services/pom.xml services/mvnw services/.mvn docker-compose.yml frontend/nginx.conf frontend/docker"
D_ATTACH="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
D_NOTIF="${D_NOTIF:-$HOME/taskora-backups/bascule-notification}"
D_IMPORT="${D_IMPORT:-$HOME/taskora-backups/bascule-import}"
RETOUR_CMD="cd $CHECKOUT && docker compose exec -T web taskora-upstream set API_GATEWAY_UPSTREAM=legacy"

# Preuve de conformité de chaque tranche. Attachment : marque atN-conforme.txt posée par son contrôle
# d'essai, égale au T0 de la bascule en cours. Les autres scripts n'en posent pas : ligne « CONFORME » du
# registre versionné, portant le T0 de la bascule quand un script l'a enregistré. Code 1 au moindre manque.
inscrite() { # préfixe exact, suivi d'au moins une référence
  awk -v p="$1 " 'index($0, p) == 1 && length($0) > length(p) { v = 1 } END { exit !v }' "$OPS/../conformite-tranches.md" 2> /dev/null
}
# Argument : les amonts de web. Import T2 n'exige sa preuve que s'il est routé vers import-service.
conformite_tranches() {
  local n t x r=0 nb=14
  local tranches=("notification-T1 $D_NOTIF/n1-T0.txt" "notification-T2 $D_NOTIF/nt2-T0.txt"
    "notification-T3 $D_NOTIF/nt3-T0.txt" "import-T1 $D_IMPORT/i1-T0.txt")
  if grep -qx 'IMPORT_T2_UPSTREAM=import:8080' <<< "${1:-}"; then
    tranches[4]="import-T2 $D_IMPORT/i2-T0.txt"
    nb=15
  elif ! grep -qx 'IMPORT_T2_UPSTREAM=api:80' <<< "${1:-}"; then
    echo "tranche non conforme : import-T2 (amont illisible)"
    r=1
  fi
  for n in 1 2 3 4; do
    t=$(cat "$D_ATTACH/at$n-T0.txt" 2> /dev/null)
    [ -n "$t" ] && [ "$(cat "$D_ATTACH/at$n-conforme.txt" 2> /dev/null)" = "$t" ] ||
      { echo "tranche non conforme : attachment-T$n (marque at$n-conforme.txt absente ou d'une autre bascule)"; r=1; }
  done
  for x in identity board-T1 board-T2 board-T3 board-T4 board-T5; do
    inscrite "CONFORME $x" || { echo "tranche non conforme : $x (absente de docs/ops/conformite-tranches.md)"; r=1; }
  done
  for x in "${tranches[@]}"; do
    t=$(cat "${x#* }" 2> /dev/null)
    [ -n "$t" ] && inscrite "CONFORME ${x%% *} T0=$t" ||
      { echo "tranche non conforme : ${x%% *} (T0 de sa bascule absent, ou non inscrit dans docs/ops/conformite-tranches.md)"; r=1; }
  done
  [ "$r" != 0 ] || echo "tranches : $nb preuves de conformité"
  return "$r"
}

# Le checkout est au commit attendu, sans rien de modifié ni d'ajouté dans ce qui entre dans la bascule.
sources_attendues() {
  local h s
  [[ "${COMMIT_ATTENDU:-}" =~ ^[0-9a-f]{40}$ ]] || stop "COMMIT_ATTENDU=<40 hexa> obligatoire : le commit à déployer"
  h=$(git -C "$CHECKOUT" rev-parse HEAD) || stop "git illisible dans $CHECKOUT"
  [ "$h" = "$COMMIT_ATTENDU" ] || stop "le checkout n'est pas au commit attendu (HEAD $h)"
  # shellcheck disable=SC2086 # liste de chemins sans espace
  s=$(git -C "$CHECKOUT" status --porcelain --untracked-files=all -- $REP_CHEMINS) || stop "git status en échec"
  [ -z "$s" ] || stop "sources modifiées ou non suivies dans $CHECKOUT ($(grep -c . <<< "$s") entrées)"
  echo "sources : commit $h, propres"
}

# Un compte rendu « REPETITION_GATEWAY=REUSSIE » dont le commit joué porte le même code et les mêmes scripts
# de la bascule (REP_SCRIPTS).
repetition() {
  local f c reussie=0
  for f in "$OPS"/../../reviews/*repetition-gateway*.md; do
    [ -f "$f" ] && grep -qx 'REPETITION_GATEWAY=REUSSIE' "$f" || continue
    reussie=1
    for c in $(sed -n 's/^REPETITION_GATEWAY_COMMIT=\([0-9a-f]\{40\}\)$/\1/p' "$f"); do
      # shellcheck disable=SC2086 # listes de chemins sans espace
      if git -C "$CHECKOUT" diff --quiet "$c" -- $REP_CHEMINS 2> /dev/null &&
        git -C "$OPS" diff --quiet "$c" -- $REP_SCRIPTS 2> /dev/null; then
        echo "répétition : réussie sur $c, même code et mêmes scripts"
        return 0
      fi
    done
  done
  [ "$reussie" = 0 ] || stop "la répétition réussie ne porte pas sur le code déployé : la rejouer sur ce commit"
  stop "aucun compte rendu de répétition RB0 à RB9 réussie"
}

# invariants_nuls SERVICE JOURNAL : compteurs qui doivent valoir zéro dans la référence. Le premier qui ne
# le vaut pas (ou manque) est nommé dans INVARIANT.
invariants_nuls() {
  local v liste
  case "$1" in
    board) liste="V3.card_seq_behind V3.duplicate_numbers V4.owner V5.assignee_not_member V7.card_list_board V8.outbox_failed" ;;
    attachment) liste="V-ATT1.storage_key_hors_motif V-ATT1.thumb_key_hors_motif V-ATT1.preview_key_hors_motif V-ATT5.outbox_failed" ;;
    notification) liste="V-N1.type_inconnu V-N2.carte_sans_tableau V-N2.carte_autre_tableau V-N3.hachage_faux V-N4.endpoint_hors_liste V-N4.cles_hors_motif V-N6.en_attente_en_retard V-N6.echecs" ;;
    import) liste="V-I3.statut_inconnu V-I4.url_hors_motif V-I7.prises_expirees" ;;
    *) INVARIANT="service inconnu"; return 1 ;;
  esac
  for v in $liste; do
    grep -qx "$v=0" "$2" || { INVARIANT=$v; return 1; }
  done
}

# Étiquette org.opencontainers.image.revision relue sur le conteneur en service.
revision_gw() { docker inspect "$PROJET-gateway-1" --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' 2> /dev/null; }

# routee : code 0 si tout /api/ passe par la gateway, 1 sinon, 2 si les amonts sont illisibles.
routee() {
  local a
  a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) && [ -n "$a" ] || return 2
  grep -qx 'API_GATEWAY_UPSTREAM=gateway:8080' <<< "$a"
}

# Sonde courte (3 s) depuis web : une gateway FIGEE accepte encore les connexions mais ne répond pas ;
# sans elle, /api/ attendrait jusqu'au délai de lecture de nginx (300 s).
sonde_gateway() {
  local h
  h=$(docker compose exec -T web curl -s -m 3 http://gateway:8080/actuator/health 2> /dev/null < /dev/null) || return 1
  [[ "$h" == *'"status":"UP"'* ]]
}
# Par la route publique : une route jugée par la gateway (401) et une route relayée à Symfony (200), 5 s.
sonde_publique() {
  local a b
  a=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/boards") || return 1
  b=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/api/health") || return 1
  [ "$a" = 401 ] && [ "$b" = 200 ]
}

# etat_conteneurs SERVICE... : une ligne par service ; code 1 si l'un n'est pas en marche, sain, sans
# redémarrage (ou illisible).
etat_conteneurs() {
  local s l r=0
  for s in "$@"; do
    l=$(docker inspect "$PROJET-$s-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} oom={{.State.OOMKilled}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null) || l=absent
    echo "$s: $l"
    case "$l" in "running=true restarts=0 oom=false health=healthy" | "running=true restarts=0 oom=false health=-") ;; *) r=1 ;; esac
  done
  return "$r"
}

# Code 1 si un conteneur est illisible : deux relevés vides ne doivent pas passer pour identiques.
ids_gw() {
  local s l r=0
  for s in $PILE; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}') || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}

# 401 anonymes, une route valide par famille : statut, type et corps. Aucune écriture (refus avant lecture).
releve_401() {
  local m p r
  while read -r m p; do
    r=$(curl -s -m 5 -X "$m" -w ' %{http_code} %{content_type}' "$BASE$p" < /dev/null) || return 1
    echo "$m $p $r"
  done << 'EOF'
GET /api/me
GET /api/boards
GET /api/cards/999999999
DELETE /api/labels/999999999
DELETE /api/comments/999999999
DELETE /api/trash/cards/999999999
GET /api/attachments/999999999/content
GET /api/attachments/999999999/preview
GET /api/notifications
GET /api/push
POST /api/import/trello/check
GET /api/boards/999999999/trello-files
EOF
}

# Début de la fenêtre jugée avant la bascule : la dernière heure. GW_PORTE_DEPUIS : pile jetable seulement
# (les 502 du démarrage de la répétition).
depuis_porte_gw() {
  local h
  h=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
  if [ "$PROJET" != taskora ] && [[ "${GW_PORTE_DEPUIS:-}" > "$h" ]]; then h=$GW_PORTE_DEPUIS; fi
  echo "$h"
}

# Chemins affichés : segment numérique = N, segment inconnu = X (jeton d'invitation, clé de fichier).
masque_gw() {
  awk 'BEGIN { split("api auth register login me boards lists cards labels comments checklist custom-fields members invitations attachments content preview uploads notifications unread-count read read-all push subscriptions devices test health trash import trello check trello-files transfer retry archive archived archived-lists restore favorite move assignees activity reorder", w, " "); for (i in w) ok[w[i]] = 1 }
    { m = split($2, s, "/"); p = ""
      for (i = 2; i <= m; i++) { x = s[i]; if (x ~ /^[0-9]+$/) x = "N"; else if (x != "" && !(x in ok)) x = "X"; p = p "/" x }
      print $1, p, $3 }'
}

# journaux_gw DEPUIS : 5xx de web, erreurs des services et de la gateway, depuis DEPUIS. Code 1 au moindre
# défaut ou journal illisible. Un 503 de POST /api/import/trello (import déjà en cours, décision du 27/12)
# est compté à part.
journaux_gw() {
  local d=$1 r=0 w g l s q x occupe e="" n
  w=$(docker logs --since "$d" "$PROJET-web-1" 2>&1) || { echo "ROUGE : journal de web illisible (docker logs)"; return 1; }
  q=$(grep -cE '" [0-9]{3} ' <<< "$w")
  [ "$q" -ge 1 ] || { echo "ROUGE : aucune requête dans le journal de web depuis $d : rien n'est contrôlé"; r=1; }
  occupe=$(grep -cE '"POST /api/import/trello HTTP/[^"]*" 503 ' <<< "$w")
  x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occupe))
  echo "web depuis $d : $q requêtes ; 5xx : $x ; import déjà en cours (503) : $occupe"
  if [ "$x" != 0 ]; then
    r=1
    echo "ROUGE : $x réponses 5xx"
    grep -E '" 5[0-9]{2} ' <<< "$w" | sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' | masque_gw | sort | uniq -c | head
  fi
  for s in notification board identity attachment import api; do
    if ! l=$(docker logs --since "$d" "$PROJET-$s-1" 2>&1); then n=illisible
    elif [ "$s" = api ] && ! l=$(sans_4xx <<< "$l"); then n=illisible
    elif [ "$s" = api ]; then n=$(grep -cE 'Uncaught|CRITICAL' <<< "$l")
    else n=$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$l"); fi
    e="$e $s $n"
  done
  echo "ERROR :$e"
  [ "$e" = " notification 0 board 0 identity 0 attachment 0 import 0 api 0" ] || { echo "ROUGE : lignes d'erreur, ou journal illisible"; r=1; }
  if g=$(docker logs --since "$d" "$PROJET-gateway-1" 2>&1); then
    occupe=$(grep -cE ' POST /api/import/trello 503 [A-Z0-9_]+ [0-9]+ms' <<< "$g")
    x=$(($(grep -cE ' /api/[^ ]* 5[0-9]{2} [A-Z0-9_-]+ [0-9]+ms' <<< "$g") - occupe))
    n=$(grep -cE ' ERROR |java\.lang\.OutOfMemoryError' <<< "$g")
    s=$(grep -c 'Erreur amont ' <<< "$g")
    echo "gateway : $(grep -cE ' /api/[^ ]* [0-9]{3} [A-Z0-9_-]+ [0-9]+ms' <<< "$g") requêtes ; 5xx : $x ; ERROR : $n ; erreurs d'amont : $s ; échanges interrompus : $(grep -c 'Échange interrompu' <<< "$g")"
    [ "$x" = 0 ] && [ "$n" = 0 ] && [ "$s" = 0 ] || { echo "ROUGE : la gateway a émis une erreur"; r=1; }
  else
    echo "ROUGE : journal de la gateway illisible (docker logs)"
    r=1
  fi
  return "$r"
}

# Pic de mémoire du conteneur de la gateway : au plus 80 % de sa limite (SC-GW-022). Illisible = rouge.
memoire_gw() {
  local pic limite
  pic=$(docker exec "$PROJET-gateway-1" cat /sys/fs/cgroup/memory.peak 2> /dev/null) || pic=""
  limite=$(docker inspect "$PROJET-gateway-1" --format '{{.HostConfig.Memory}}' 2> /dev/null) || limite=""
  case "$pic/$limite" in *[!0-9/]* | /* | */ | */0) echo "ROUGE : mémoire de la gateway illisible"; return 1 ;; esac
  echo "gateway : pic $((pic / 1048576)) Mio pour une limite de $((limite / 1048576)) Mio ($((pic * 100 / limite)) %)"
  [ $((pic * 100)) -le $((limite * 80)) ] || { echo "ROUGE : pic au-delà de 80 % de mem_limit"; return 1; }
}

# verif baseline|check SERVICE DOSSIER JOURNAL : commande --<service>.verify sur un conteneur jetable.
verif() {
  mkdir -p "$3" || return 1
  chmod 777 "$3" 2> /dev/null # conteneur en uid 1000x ; parent en 0700
  docker compose --profile "$2" run --rm --no-deps -T -v "$3:/verify" "$2" \
    "--$2.verify=$1" "--$2.verify.baseline-file=/verify/baseline.json" < /dev/null > "$4" 2>&1
}
VERIFS="board attachment notification import"

# Seules V-N4 et V-N5 de notification montent avec l'usage normal (plan notification T1 §4).
# usage_normal JOURNAL DOSSIER : code 0 si toute hausse porte sur elles seules.
usage_normal() {
  local k v b vu=0
  while IFS='=' read -r k v; do
    [ -n "$k" ] || continue
    b=$(grep -oE "\"$k\":[0-9]+" "$2/baseline.json" | cut -d: -f2)
    [ "$v" -le "${b:-0}" ] && continue
    echo "en hausse : $k ${b:-0} -> $v"
    case "$k" in V-N4.* | V-N5.*) vu=1 ;; *) return 1 ;; esac
  done <<< "$(grep -E '^V-N[0-9]\.[a-z0-9_]+=[0-9]+$' "$1")"
  [ "$vu" = 1 ]
}
