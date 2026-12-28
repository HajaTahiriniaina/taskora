#!/bin/bash
# Fonctions communes à la préparation et à la bascule de T2 de notification (prep-notification-t2.sh,
# go-notification-t2.sh). A SOURCER après session.sh, avec OPS, D et une fonction « stop » définis.
# Aucune valeur de clé ni d'adresse n'est affichée : les clés restent dans les conteneurs, seules des
# empreintes SHA-256 sont comparées, et elles ne sont pas affichées non plus.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
VIDE=e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 # SHA-256 de la chaîne vide
RECREATION="$D/n2t2-recreation.txt" # instant de fin de la dernière recréation de notification par la préparation

# confirme EXPLICATION SI_REFUS : attend « OUI » au terminal. En DRY=1, aucune question : annonce seulement.
# Sans terminal, aucune question non plus : annonce, puis arrêt (rien ne se fait sans le « OUI »).
confirme() {
  local r=""
  echo "$1"
  if [ "${DRY:-0}" = 1 ]; then
    echo "DRY : aucune question posée ; le vrai lancement demandera de taper OUI sur ce point"
    return 0
  fi
  [ -t 0 ] || stop "le point ci-dessus demande de taper OUI et il n'y a pas de terminal : lancer le script dans un terminal"
  printf 'Tapez OUI pour continuer : '
  read -r r || r=""
  [ "$r" = OUI ] || stop "$2"
}

T1_STOP="transmettre cette sortie"

# Porte « T1 conforme » : elle juge l'état présent, pas toute la période depuis la bascule de T1.
# T1 servie par notification (l'amont est vérifié par l'appelant), essai de T1 constaté depuis son T0,
# 0 × 5xx et 0 ERROR sur la dernière heure, verify de notification sans erreur.
porte_t1() {
  local t r
  t=$(cat "$D/n1-T0.txt" 2> /dev/null) && [ -n "$t" ] || stop "aucune bascule de T1 enregistrée dans $D (n1-T0.txt) : $T1_STOP"
  r=$(curl -s -m 5 "$BASE/api/notifications/sonde/amont") || stop "T1 : répondant illisible : $T1_STOP"
  grep -q 'Ressource introuvable\.' <<< "$r" || stop "T1 n'est pas servie par notification : $T1_STOP"
  echo "T1 (bascule du $t) : servie par notification"
  essai_t1 "$t"
  heure_t1
  verify_t1
}

# Traces de l'essai réel de T1 dans le journal de web depuis le T0 (mêmes motifs que check-notification.sh).
# Si le journal ne remonte plus jusqu'au T0 (conteneur web recréé, rotation), confirmation de l'utilisateur.
essai_t1() {
  local w a b c avant
  w=$(docker logs --since "$1" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs) : $T1_STOP"
  a=$(grep -cE '"POST /api/notifications/[0-9]+/read HTTP/[^"]*" 200 ' <<< "$w")
  b=$(grep -cE '"POST /api/notifications/read-all HTTP/[^"]*" 200 ' <<< "$w")
  c=$(grep -cE '"DELETE /api/notifications/[0-9]+ HTTP/[^"]*" 204 ' <<< "$w")
  echo "essai de T1 (réussites depuis T0) : marquer lu $a ; tout lire $b ; supprimer $c"
  [ "$a" -ge 1 ] && [ "$b" -ge 1 ] && [ "$c" -ge 1 ] && return 0
  avant=$(docker logs --until "$1" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs) : $T1_STOP"
  [ -z "$avant" ] || stop "essai de T1 non constaté depuis sa bascule (marquer lue, tout lire, supprimer : plan T1 §4) : $T1_STOP"
  confirme "Le journal de web ne remonte plus jusqu'à la bascule de T1 : les traces de l'essai sont perdues. Avez-vous vu vous-même « CONTROLE essai : CONFORME » pour T1 ?" \
    "essai de T1 non confirmé : $T1_STOP"
}

# 0 × 5xx dans le journal de web et 0 ERROR (notification, board, identity ; Uncaught ou CRITICAL pour api)
# sur la fenêtre de depuis_porte.
heure_t1() {
  local d w q x s l occ e=""
  d=$(depuis_porte)
  # Sans navigateur ouvert, le journal de web peut être vide sur la fenêtre : une requête de santé l'alimente.
  curl -s -m 5 -o /dev/null "$BASE/api/health" || stop "santé publique injoignable : $T1_STOP"
  sleep 2
  import_attendre "$d"
  w=$(docker logs --since "$d" "$PROJET-web-1" 2>&1) || stop "journal de web illisible (docker logs) : $T1_STOP"
  q=$(grep -cE '" [0-9]{3} ' <<< "$w")
  [ "$q" -ge 1 ] || stop "aucune requête dans le journal de web depuis $d : rien n'est contrôlé : $T1_STOP"
  occ=$(import_occupe <<< "$w") || stop "journal de web illisible (503 d'import) : $T1_STOP"
  x=$(($(grep -cE '" 5[0-9]{2} ' <<< "$w") - occ))
  for s in notification board identity api; do
    l=$(docker logs --since "$d" "$PROJET-$s-1" 2>&1) || stop "journal de $s illisible (docker logs) : $T1_STOP"
    if [ "$s" = api ]; then
      l=$(sans_4xx <<< "$l") || stop "journal d'api illisible : $T1_STOP"
      e="$e $s $(grep -cE 'Uncaught|CRITICAL' <<< "$l")"
    else e="$e $s $(grep -c ' ERROR ' <<< "$l")"; fi
  done
  echo "depuis $d : $q requêtes web, 5xx : $x ; ERROR :$e"
  echo "503 « import en cours » (à part) : $occ"
  ! import_bloque <<< "$w" || stop "$IMPORT_BLOQUE_DIT (depuis $d) : $T1_STOP"
  [ "$x" = 0 ] || stop "$x réponses 5xx depuis $d : $T1_STOP"
  [ "$e" = " notification 0 board 0 identity 0 api 0" ] || stop "lignes d'erreur depuis $d ($e ) : $T1_STOP"
}

# verify=check de notification contre la référence prise à la bascule de T1. Code 0 : aucune hausse.
# Code 2 : seules V-N4 et V-N5 montent avec l'usage normal et se confirment ; toute autre hausse arrête.
verify_t1() {
  local out rc ref k v b hausse="" autre=""
  [ -f "$D/verify-n1/baseline.json" ] || stop "référence de T1 absente ($D/verify-n1/baseline.json) : $T1_STOP"
  chmod 777 "$D/verify-n1" 2> /dev/null # conteneur en uid 10004 ; parent en 0700
  # VAPID vidé pour ce conteneur jetable : verify n'en a pas besoin, et des clés du .env pas encore contrôlées
  # feraient échouer la commande avant le message qui les désigne.
  out=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-n1:/verify" \
    -e VAPID_PUBLIC_KEY= -e VAPID_PRIVATE_KEY= -e VAPID_SUBJECT= notification \
    --notification.verify=check --notification.verify.baseline-file=/verify/baseline.json 2>&1)
  rc=$?
  grep -E '^(V-N|notification\.verify)' <<< "$out" | tr '\n' ' '
  echo
  echo "verify=check de T1 : code $rc"
  case "$rc" in
    0) return 0 ;;
    2) ;;
    *) stop "verify de T1 en erreur (code $rc) : $T1_STOP" ;;
  esac
  # La référence appartient à l'uid du conteneur : lue par le même conteneur.
  ref=$(docker compose --profile notification run --rm --no-deps -T -v "$D/verify-n1:/verify" --entrypoint cat notification \
    /verify/baseline.json 2> /dev/null) && [ -n "$ref" ] || stop "référence de T1 illisible : $T1_STOP"
  while IFS='=' read -r k v; do
    b=$(grep -oE "\"$k\":[0-9]+" <<< "$ref" | cut -d: -f2)
    [ "$v" -le "${b:-0}" ] && continue
    hausse="$hausse $k ${b:-0} -> $v ;"
    case "$k" in V-N4.* | V-N5.*) ;; *) autre=1 ;; esac
  done <<< "$(grep -E '^V-N[0-9]\.[a-z0-9_]+=[0-9]+$' <<< "$out")"
  [ -n "$hausse" ] || stop "verify de T1 signale une hausse introuvable : $T1_STOP"
  echo "en hausse depuis la bascule de T1 :$hausse"
  [ -z "$autre" ] || stop "hausse d'un compteur autre que V-N4 et V-N5 : $T1_STOP"
  confirme "Seuls V-N4 ou V-N5 montent : l'usage normal peut les faire monter (plan T1 §4). Acceptez-vous cette hausse ?" \
    "hausse de V-N4 ou V-N5 non acceptée : $T1_STOP"
}

# Début de la fenêtre jugée : au plus une heure, jamais avant la bascule de T1, ni avant la dernière
# recréation de notification par la préparation (ses quelques 502 sont attendus).
depuis_porte() {
  local h x
  h=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
  for x in "$(cat "$D/n1-T0.txt" 2> /dev/null)" "$(cat "$RECREATION" 2> /dev/null)"; do
    if [[ "$x" > "$h" ]]; then h=$x; fi
  done
  echo "$h"
}

# empreinte SERVICE NOM : SHA-256 de la variable NOM dans le conteneur en service.
empreinte() {
  local s
  s=$(hors docker compose exec -T "$1" sh -c 'printf %s "$(printenv "$0")" | sha256sum' "$2" 2> /dev/null) || return 1
  s=${s%% *}
  [ "${#s}" = 64 ] || return 1
  echo "$s"
}

# vapid_identique EMPREINTE_PUBLIQUE EMPREINTE_SUJET : compare aux valeurs de Symfony (api).
vapid_identique() {
  local a s
  a=$(empreinte api VAPID_PUBLIC_KEY) || stop "environnement d'api illisible"
  [ "$a" != "$VIDE" ] || stop "api (Symfony) n'a pas VAPID_PUBLIC_KEY dans son environnement : impossible de comparer (Q-N1, plan §2)"
  [ "$1" != "$VIDE" ] || stop "clé publique VAPID vide pour notification : poser NOTIFICATION_VAPID_* dans le .env racine"
  [ "$1" = "$a" ] || stop "la clé publique VAPID de notification diffère de celle de Symfony : les navigateurs abonnés deviendraient muets"
  echo "clé publique VAPID : identique à celle de Symfony"
  s=$(empreinte api VAPID_SUBJECT) || stop "environnement d'api illisible"
  [ "$2" = "$s" ] || stop "VAPID_SUBJECT diffère entre notification et Symfony : reprendre la même valeur"
  if [ "$s" = "$VIDE" ]; then echo "VAPID_SUBJECT : non renseigné des deux côtés (sujet par défaut ; Apple peut le refuser, Q-N3)"
  else echo "VAPID_SUBJECT : renseigné, identique"; fi
}

reseaux_notification() { hors docker inspect "$PROJET-notification-1" --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' 2> /dev/null; }
sortie_attachee() { local r; r=$(reseaux_notification) && [[ " $r" == *" ${PROJET}_push_egress "* ]]; }
# Ouverture TCP seule vers un service push (aucune donnée envoyée).
sortie_ouverte() { hors docker compose exec -T notification timeout 8 bash -c 'exec 3<> /dev/tcp/fcm.googleapis.com/443' > /dev/null 2>&1; }
