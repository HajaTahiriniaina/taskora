#!/bin/bash
# Fonctions communes aux scripts de bascule d'attachment-service (tranches T1 à T4).
#
# À SOURCER après session.sh, avec, définis par l'appelant :
#   OPS      dossier des scripts (docs/ops/scripts)
#   D        dossier de travail de la bascule (ATT_D_DEFAUT, surchargé par D_ATTACH)
#   stop     fonction « message ; exit 1 » pour les portes (avant toute commutation)
# Nécessaires seulement à certaines fonctions : BOARD_D (att_tranches_precedentes).
# bash 3.2 ; « set -u -o pipefail » admis ; aucun tube vers « grep -q ». Aucun secret, aucune clé de
# stockage, aucun nom de fichier n'est affiché ni écrit par ces fonctions : les valeurs comparées restent
# dans des variables.
#
# NOMS STABLES (ne pas renommer ni changer leurs arguments ; en ajouter est permis) :
#   att_etat SERVICE                      « running=… restarts=… health=… » ou « absent »
#   att_sains SERVICE...                  affiche les états ; code 1 si un service n'est pas sain
#   att_ids                               image, création, démarrage des 8 conteneurs ; code 1 si illisible
#   att_amont CLE                         valeur effective d'un amont ; code 1 si illisible
#   att_exige_amonts CLE=valeur...        porte : arrêt si une ligne manque
#   att_amont_seul_change AVANT APRES CLE NOUVEAU   code 0 si seule CLE diffère (et vaut NOUVEAU dans APRES)
#   att_valeur api|attachment NOM         valeur EFFECTIVE d'une variable (à comparer, jamais à afficher)
#   att_stockage_identique                porte : api et attachment sur le même stockage ; pose ATT_PILOTE
#   att_service_pret                      porte : conteneur attachment sain, sortie ou volume selon le pilote
#   att_illisibles                        pilote local : nombre d'entrées du volume illisibles par attachment
#   att_storage_check JOURNAL             écrit, relit, supprime 1 objet de contrôle (écriture réelle)
#   att_verify baseline|check DOSSIER JOURNAL    code de la commande --attachment.verify
#   att_cles_images N [ASC]               N clés d'images, les plus récentes (ASC : les plus anciennes) ; à ne
#                                         jamais afficher ni écrire
#   att_suivre HOTE:PORT|web CLE          code HTTP final d'un octet de /uploads/<clé>, redirection suivie
#   att_latence N                         « n=… p50=… p95=… » (ms) de GET /uploads/<clé d'image> par web ; code 1
#                                         si la base échoue, sans image, ou pour une réponse autre que 200/302
#   att_connexions                        connexions de web vers attachment:8080, 60 s (preuve d'amont)
#   att_depuis [T0]                       début de la fenêtre jugée (au plus 1 h, après le dernier démarrage)
#   att_tranches_precedentes DEPUIS       porte : board (check-t2.sh t5) et notification sans erreur
#   att_apercus_toleres JOURNAL           nombre de 502 d'aperçu attribuables à des documents (DV-23), sinon 0
#   att_retour_ordre N                    commandes de retour de TN, tranches suivantes routées d'abord
#   att_compte SERVICE DEPUIS MOTIF       lignes du journal qui répondent au motif, ou « illisible »
#   att_marque N T0                       essai conforme : marques de TN (bascule, instant acquitté, 5xx écartés)
#   att_masque                            filtre « MÉTHODE chemin statut » sans identifiant ni clé
#   att_sondes_ok ETIQUETTE               bilan des sondes : 0 × 5xx, ≤ 5 sans réponse par route
#   att_proteger CLE                      pose le retour automatique (trap) pour la clé d'amont CLE
#   att_commuter                          CLE=attachment:8080 ; à partir de là, toute sortie revient à api:80
#   att_revenir                           retour à api:80, non interruptible
#   att_valider                           la bascule est acceptée : plus de retour automatique
# shellcheck disable=SC2034 # pour les appelants
ATT_D_DEFAUT="$HOME/taskora-backups/bascule-attachment"
ATT_SERVICES="web board identity api database converter notification attachment"
ATT_PILOTE=""
ATT_CLE=""
ATT_COMMUTE=0

att_etat() {
  docker inspect "$PROJET-$1-1" --format 'running={{.State.Running}} restarts={{.RestartCount}} health={{if .State.Health}}{{.State.Health.Status}}{{else}}-{{end}}' 2> /dev/null || echo absent
}

att_sains() {
  local s l r=0
  for s in "$@"; do
    l=$(att_etat "$s")
    echo "$s: $l"
    case "$l" in "running=true restarts=0 health=healthy" | "running=true restarts=0 health=-") ;; *) r=1 ;; esac
  done
  return "$r"
}

att_ids() {
  local s l r=0
  for s in $ATT_SERVICES; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}') || { l=illisible; r=1; }
    echo "$s $l"
  done
  return "$r"
}

att_amont() {
  local a
  a=$(amonts) && [ -n "$a" ] || return 1
  sed -n "s/^$1=//p" <<< "$a"
}

att_exige_amonts() {
  local a k
  a=$(amonts) && [ -n "$a" ] || stop "amonts illisibles"
  for k in "$@"; do
    grep -qx "$k" <<< "$a" || stop "amont attendu absent : $k"
  done
  echo "amonts conformes"
}

att_amont_seul_change() {
  local ligne
  ligne=$(sed -n "s/^$3=//p" "$2") || return 1
  [ "$ligne" = "$4" ] || return 1
  [ "$(grep -v "^$3=" "$1")" = "$(grep -v "^$3=" "$2")" ]
}

# api : valeur vue par Symfony (environnement, sinon fichier .env de l'image), pas la seule variable du
# conteneur. attachment : variable du conteneur. Code 1 si le conteneur est illisible.
att_valeur() {
  case "$1" in
    api)
      docker compose exec -T api php -r 'require "/app/vendor/autoload.php"; (new Symfony\Component\Dotenv\Dotenv())->bootEnv("/app/.env"); echo $_SERVER[$argv[1]] ?? $_ENV[$argv[1]] ?? "";' "$2" < /dev/null
      ;;
    *)
      docker compose --profile attachment exec -T "$1" sh -c 'printenv "$0" || :' "$2" < /dev/null
      ;;
  esac
}

att_normalise() { # att_normalise NOM VALEUR : comme StorageFactory et ConfigurationGuard
  local v=$2
  v="${v#"${v%%[![:space:]]*}"}"
  v="${v%"${v##*[![:space:]]}"}"
  case "$1" in
    STORAGE_DRIVER)
      v=$(printf '%s' "$v" | tr 'A-Z' 'a-z')
      [ "$v" = s3 ] || v=local
      ;;
    AWS_S3_PREFIX)
      while [[ "$v" == /* ]]; do v=${v#/}; done
      while [[ "$v" == */ ]]; do v=${v%/}; done
      ;;
    AWS_S3_PUBLIC_URL) while [[ "$v" == */ ]]; do v=${v%/}; done ;;
  esac
  printf '%s' "$v"
}

att_stockage_identique() {
  local n a b noms="STORAGE_DRIVER"
  a=$(att_etat attachment)
  case "$a" in "running=true "*) ;; *) stop "attachment n'est pas sain : $a (déploiement commun fait ?)" ;; esac
  a=$(att_valeur api STORAGE_DRIVER) || stop "environnement d'api illisible"
  ATT_PILOTE=$(att_normalise STORAGE_DRIVER "$a")
  [ "$ATT_PILOTE" != s3 ] || noms="$noms AWS_S3_BUCKET AWS_S3_REGION AWS_S3_ENDPOINT AWS_S3_PREFIX AWS_S3_PUBLIC_URL"
  for n in $noms; do
    a=$(att_valeur api "$n") || stop "environnement d'api illisible"
    b=$(att_valeur attachment "$n") || stop "environnement d'attachment illisible"
    [ "$(att_normalise "$n" "$a")" = "$(att_normalise "$n" "$b")" ] ||
      stop "stockage différent : $n n'a pas la même valeur pour api et attachment (le poser dans le .env racine, même valeur que backend/.env, puis recréer attachment seul)"
  done
  echo "stockage identique pour api et attachment ; pilote : $ATT_PILOTE"
  [ "$ATT_PILOTE" = s3 ] || return 0
  a=$(att_valeur api AWS_S3_ENDPOINT) || stop "environnement d'api illisible"
  b=$(att_valeur api AWS_S3_PUBLIC_URL) || stop "environnement d'api illisible"
  echo "point d'accès renseigné : $([ -n "$a" ] && echo oui || echo non) ; URL publique renseignée : $([ -n "$b" ] && echo oui || echo non)"
  a=$(att_valeur api AWS_ACCESS_KEY_ID) || stop "environnement d'api illisible"
  b=$(att_valeur attachment AWS_ACCESS_KEY_ID) || stop "environnement d'attachment illisible"
  if [ -n "$a" ] && [ "$a" = "$b" ]; then
    [ "${CLE_PARTAGEE:-0}" = 1 ] || stop "attachment utilise la clé d'accès d'api (D-ATT-5 : clé distincte) ; dérogation explicite : CLE_PARTAGEE=1"
    echo "clé d'accès : partagée avec api (CLE_PARTAGEE=1)"
  else
    echo "clé d'accès : distincte de celle d'api"
  fi
}

att_service_pret() {
  local l r m
  [ -n "$ATT_PILOTE" ] || stop "att_stockage_identique doit précéder att_service_pret"
  l=$(att_etat attachment)
  [ "$l" = "running=true restarts=0 health=healthy" ] || stop "attachment n'est pas sain : $l (déploiement commun fait ?)"
  if [ "$ATT_PILOTE" = s3 ]; then
    r=$(docker inspect "$PROJET-attachment-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}') || stop "réseaux d'attachment illisibles"
    [[ " $r" == *" ${PROJET}_storage_egress "* ]] || stop "attachment sans le réseau storage_egress : docker-compose.attachment-s3.yml absent de COMPOSE_FILE"
  else
    m=$(docker inspect "$PROJET-attachment-1" --format '{{range .Mounts}}{{.Destination}} {{end}}') || stop "montages d'attachment illisibles"
    [[ " $m" == *" /srv/uploads "* ]] || stop "attachment sans le volume uploads : docker-compose.attachment-local.yml absent de COMPOSE_FILE"
  fi
  echo "attachment sain ; accès au stockage en place ($ATT_PILOTE)"
}

att_illisibles() {
  docker compose --profile attachment exec -T attachment sh -c \
    'test -d /srv/uploads || exit 1; find /srv/uploads \( -type d \( ! -readable -o ! -executable \) -o -type f ! -readable \) -printf x 2> /dev/null | wc -c' < /dev/null | tr -d ' \r\n'
}

att_storage_check() {
  docker compose --profile attachment run --rm --no-deps -T attachment --attachment.storage-check < /dev/null > "$1" 2>&1
}

att_verify() { # att_verify baseline|check DOSSIER JOURNAL
  mkdir -p "$2" || return 1
  chmod 777 "$2" 2> /dev/null # conteneur en uid 10003 ; parent en 0700
  docker compose --profile attachment run --rm --no-deps -T -v "$2:/verify" attachment \
    "--attachment.verify=$1" --attachment.verify.baseline-file=/verify/baseline.json < /dev/null > "$3" 2>&1
}

att_cles_images() { # att_cles_images N [ASC] : code de la requête ; un résultat vide est à refuser par l'appelant
  dbq "SET SESSION TRANSACTION READ ONLY; SELECT storage_key FROM taskora.attachment WHERE storage_key REGEXP '[.](png|jpg|gif|webp)\$' ORDER BY id ${2:-DESC} LIMIT $1" < /dev/null
}

# Depuis le conteneur web (réseaux et noms de la pile), premier octet seulement, redirection suivie : prouve
# que le service répondant donne accès à l'objet (URL présignée comprise).
att_suivre() {
  local hote=$1
  [ "$hote" != web ] || hote=127.0.0.1
  docker compose exec -T web sh -c 'curl -s -m 20 -o /dev/null -w "%{http_code}" -L --max-redirs 3 -r 0-0 "http://$0/uploads/$1"' "$hote" "$2" < /dev/null
}

att_latence() { # att_latence N : N requêtes après 100 d'échauffement, sur les clés d'images ; rien n'est écrit
  local n=$1 k cles i t r c liste pub m=""
  cles=()
  liste=$(att_cles_images 200) || { echo "base illisible : aucune mesure" >&2; return 1; }
  while IFS= read -r k; do
    k=${k%$'\r'}
    [ -z "$k" ] || cles[${#cles[@]}]=$k
  done <<< "$liste"
  [ "${#cles[@]}" -gt 0 ] || { echo "aucune image en base : aucune mesure" >&2; return 1; }
  # 301 : seulement quand une URL publique de stockage est renseignée (redirection permanente de Symfony).
  pub=$(att_valeur api AWS_S3_PUBLIC_URL) || { echo "environnement d'api illisible" >&2; return 1; }
  for ((i = 0; i < 100; i++)); do
    curl -s -m 10 -o /dev/null "$BASE/uploads/${cles[$((i % ${#cles[@]}))]}" < /dev/null
  done
  for ((i = 0; i < n; i++)); do
    r=$(curl -s -m 10 -o /dev/null -w '%{http_code} %{time_total}' "$BASE/uploads/${cles[$((i % ${#cles[@]}))]}" < /dev/null) || return 1
    c=${r%% *}
    t=${r#* }
    case "$c" in
      200 | 302) ;;
      301) [ -n "$pub" ] || { echo "image non servie (code 301 sans URL publique)" >&2; return 1; } ;;
      *) echo "image non servie (code $c) à la requête $((i + 1))" >&2; return 1 ;;
    esac
    m="$m$t
"
  done
  printf '%s' "$m" | LC_ALL=C sort -n | LC_ALL=C awk '{a[NR]=$1*1000} END{i=int(NR*0.5); j=int(NR*0.95); if(i<1)i=1; if(j<1)j=1; printf "n=%d p50=%.1f p95=%.1f\n", NR, a[i], a[j]}'
}

# Connexions de web vers attachment:8080, lues dans /proc/net/tcp de web (nginx ferme le premier : la trace
# reste 60 s de son côté). Filtrées sur les adresses d'attachment : d'autres services écoutent sur 8080.
att_connexions() {
  local t ips ip hex="" a b c d
  ips=$(docker inspect "$PROJET-attachment-1" --format '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}') || return 1
  for ip in $ips; do
    IFS=. read -r a b c d <<< "$ip"
    hex="$hex|$(printf '%02X%02X%02X%02X' "$d" "$c" "$b" "$a")"
  done
  hex=${hex#|}
  [ -n "$hex" ] || return 1
  t=$(docker compose exec -T web sh -c 'cat /proc/net/tcp /proc/net/tcp6' < /dev/null) || return 1
  awk -v m="($hex):1F90$" '$3 ~ m {n++} END{print n+0}' <<< "$t"
}

# Au plus une heure, et pas avant le dernier démarrage d'un service (plus ATT_MARGE secondes, 180 par
# défaut : les 502 d'une recréation annoncée ne sont pas des défauts).
att_depuis() {
  local s l dates=""
  for s in $ATT_SERVICES; do
    l=$(docker inspect "$PROJET-$s-1" --format '{{.State.StartedAt}}' 2> /dev/null) && dates="$dates $l"
  done
  # shellcheck disable=SC2086 # une date par mot
  perl -MPOSIX=strftime -MTime::Local=timegm -e '
    my ($marge, $t0, @d) = @ARGV; my $min = time - 3600;
    my $sec = sub { $_[0] =~ /^(\d+)-(\d+)-(\d+)T(\d+):(\d+):(\d+)/ ? timegm($6,$5,$4,$3,$2-1,$1) : 0 };
    for (@d) { my $x = $sec->($_); $min = $x + $marge if $x && $x + $marge > $min }
    my $x = $sec->($t0); $min = $x if $x > $min;
    print strftime("%Y-%m-%dT%H:%M:%SZ", gmtime $min), "\n"' "${ATT_MARGE:-180}" "${1:-}" $dates
}

att_tranches_precedentes() {
  local r d=$1
  [[ "$d" < "$(date -u +%Y-%m-%dT%H:%M:%SZ)" ]] || stop "un service vient d'être recréé : relancer après $d"
  # Sans navigateur ouvert, le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente.
  curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable"
  sleep 2
  r=$(D="$BOARD_D" bash "$OPS/check-t2.sh" t5 "$d")
  echo "$r"
  porte_board() { grep -qE -- "$1" <<< "$r" || stop "tranches précédentes non conformes depuis $d : $2 (relevé ci-dessus) : transmettre cette sortie"; }
  if ! grep -qx '5xx hors EN1 des notifications: 0' <<< "$r"; then
    # Seuls des 502 d'aperçu de documents non convertibles (DV-23) peuvent rester : signalés, non bloquants.
    local w total tol occ
    w=$(docker logs --since "$d" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs)"
    ! import_bloque <<< "$w" || stop "$IMPORT_BLOQUE_DIT (depuis $d) : transmettre cette sortie"
    # Les 503 « import en cours » sont retranchés ici comme dans check-t2.sh.
    occ=$(import_occupe <<< "$w") || stop "journal de web illisible (503 d'import)"
    total=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occ))
    tol=$(att_apercus_toleres "$w")
    [ "$total" -gt 0 ] && [ "$tol" = "$total" ] && grep -qE '^5xx hors EN1 des notifications: [0-9]+$' <<< "$r" ||
      stop "tranches précédentes non conformes depuis $d : réponses 5xx, ou journal de web illisible (relevé ci-dessus) : transmettre cette sortie"
    echo "à signaler : $tol réponse(s) 502 d'aperçu (document non convertible, DV-23) ; converter sain"
  fi
  porte_board '^ERROR: board 0 identity 0 notification 0 api ' "lignes ERROR dans board, identity ou notification, ou journal illisible"
  porte_board '^FAILED total=0$' "envois en échec (outbox FAILED), ou base illisible"
  porte_board '^verify=check exit=0$' "vérification des données de board (verify=check) en échec"
  porte_board 'verify.regressed=0' "compteurs de vérification de board en hausse, ou résultat absent"
}

# Gotenberg répond à sa route de santé, vu d'attachment (aucune donnée envoyée).
att_converter_sain() {
  local r
  r=$(docker compose --profile attachment exec -T attachment timeout 8 bash -c \
    'exec 3<> /dev/tcp/converter/3000 && printf "GET /health HTTP/1.0\r\nHost: converter\r\n\r\n" >&3 && head -n 1 <&3' < /dev/null) || return 1
  [[ "$r" == *" 200"* ]]
}

# Un 502 d'aperçu est admis pour un document non convertible (DV-23) et ne justifie pas un retour : T3 routée,
# converter sain, et un aperçu réussi APRES le dernier 502 (sinon : conversion peut-être cassée).
att_apercus_toleres() {
  local n ok a
  n=$(grep -cE '"(GET|HEAD) /api/attachments/[0-9]+/preview HTTP/[^"]*" 502 ' <<< "$1")
  [ "$n" -gt 0 ] || { echo 0; return; }
  a=$(att_amont ATTACHMENT_T3_UPSTREAM) && [ "$a" = attachment:8080 ] && att_converter_sain || { echo 0; return; }
  ok=$(awk '/"(GET|HEAD) \/api\/attachments\/[0-9]+\/preview HTTP\/[^"]*" 502 / { s = 0 }
    /"(GET|HEAD) \/api\/attachments\/[0-9]+\/preview HTTP\/[^"]*" 200 / { s = 1 } END { print s + 0 }' <<< "$1")
  if [ "$ok" = 1 ]; then echo "$n"; else echo 0; fi
}

att_compte() {
  local l
  l=$(docker logs --since "$2" "$PROJET-$1-1" 2>&1) || { echo illisible; return; }
  # api : les refus d'utilisateur de niveau 400 ne sont pas des erreurs (sans_4xx, session.sh).
  if [ "$1" = api ]; then l=$(sans_4xx <<< "$l") || { echo illisible; return; }; fi
  grep -cE "$3" <<< "$l"
}

# Essai conforme de TN contrôlé depuis $2. atN-conforme.txt porte la bascule en cours, même pour un essai refait
# après un 5xx consigné et contrôlé depuis un instant postérieur ; atN-acquitte.txt porte l'instant jusqu'où
# l'opérateur a acquitté (la porte de T2 relit T1 depuis lui). Les 5xx entre la bascule et cet instant sont
# écartés : consignés dans atN-ecartes.txt, et la marque n'est pas posée s'ils ne peuvent pas l'être.
att_marque() { # att_marque N T0
  local b w x
  b=$(cat "$D/at$1-T0.txt" 2> /dev/null)
  [[ -n "$b" && ! "$2" < "$b" ]] || b=$2
  if [[ "$2" > "$b" ]]; then
    w=$(docker logs --since "$b" --until "$2" "$PROJET-web-1" 2>&1) || return 1
    x=$(grep -cE '" 5[0-9]{2} ' <<< "$w")
    {
      echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) : essai acquitté depuis $2 (bascule du $b) ; 5xx écartés : $x"
      sed -nE 's/^.*"([A-Z]+) ([^ ?]+)[^"]*" (5[0-9]{2}).*/\1 \2 \3/p' <<< "$w" | att_masque | sort | uniq -c
    } >> "$D/at$1-ecartes.txt" || return 1
    echo "5xx écartés entre la bascule et $2 : $x (consignés dans $D/at$1-ecartes.txt)"
  fi
  echo "$2" > "$D/at$1-acquitte.txt" && echo "$b" > "$D/at$1-conforme.txt"
}

att_masque() {
  awk 'BEGIN { split("api auth register login me boards lists cards labels comments checklist custom-fields members invitations attachments content preview uploads notifications unread-count read read-all push subscriptions devices test sonde amont health trash import trello check trello-files transfer retry archive archived archived-lists restore favorite move assignees activity reorder internal storage inspect release thumbnail", w, " "); for (i in w) ok[w[i]] = 1 }
    { m = split($2, s, "/"); p = ""
      for (i = 2; i <= m; i++) { x = s[i]; if (x ~ /^[0-9]+$/) x = "N"; else if (x != "" && !(x in ok)) x = "X"; p = p "/" x }
      print $1, p, $3 }'
}

att_sondes_ok() {
  local p
  p=$(sonde_bilan "$1")
  echo "$p"
  awk '{split($2,t,"=");split($3,a,"=");split($4,b,"="); if (t[2]+0==0||a[2]>5||b[2]>0) x=1} END{if (NR==0) x=1; exit x}' <<< "$p"
}

att_retour_cmd() { echo "cd $CHECKOUT && docker compose exec -T web taskora-upstream set $ATT_CLE=api:80"; }

# Retour de TN : une tranche ne revient que si les suivantes sont sur api:80. Amonts illisibles : toutes les
# suivantes sont listées (un retour déjà fait est sans effet).
att_retour_ordre() {
  local a k avant=""
  a=$(amonts 2> /dev/null) || a=""
  for k in 4 3 2; do
    [ "$k" -gt "$1" ] || continue
    if [ -z "$a" ] || grep -qx "ATTACHMENT_T${k}_UPSTREAM=attachment:8080" <<< "$a"; then avant="$avant $k"; fi
  done
  [ -z "$avant" ] || echo "Ramener d'abord les tranches : $(for k in $avant; do printf 'T%s ' "$k"; done)"
  echo "Retour arrière, dans cet ordre :"
  for k in $avant "$1"; do
    echo "  cd $CHECKOUT && docker compose exec -T web taskora-upstream set ATTACHMENT_T${k}_UPSTREAM=api:80"
  done
}

# Le retour ne doit pas être interrompu : signaux ignorés, commandes hors du groupe du terminal, sortie
# relue dans une variable (le terminal peut être fermé).
att_revenir() {
  local r a
  trap '' INT TERM HUP PIPE
  echo "== RETOUR ARRIERE"
  sonde_stop
  r=$(hors docker compose exec -T web taskora-upstream set "$ATT_CLE=api:80" 2>&1)
  echo "$r"
  if ! a=$(hors docker compose exec -T web taskora-upstream show 2> /dev/null) || [ -z "$a" ]; then
    echo "RETOUR NON CONFIRME (amont illisible). Lancer à la main : $(att_retour_cmd)"
  elif grep -x "$ATT_CLE=api:80" <<< "$a"; then
    ATT_COMMUTE=0
    echo "$ATT_CLE de nouveau sur Symfony."
  else echo "RETOUR NON CONFIRME. Lancer à la main : $(att_retour_cmd)"; fi
}

att_sortie() {
  trap '' INT TERM HUP PIPE
  sonde_stop
  [ "$ATT_COMMUTE" = 0 ] || att_revenir
}

att_proteger() {
  ATT_CLE=$1
  ATT_COMMUTE=0
  trap att_sortie EXIT
  trap 'trap "" INT TERM HUP; exit 130' INT TERM HUP
}

att_commuter() {
  ATT_COMMUTE=1
  docker compose exec -T web taskora-upstream set "$ATT_CLE=attachment:8080" < /dev/null
}

att_valider() { ATT_COMMUTE=0; }
