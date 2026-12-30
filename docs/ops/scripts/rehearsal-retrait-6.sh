#!/bin/bash
# Geste 6 du retrait de Symfony sur la pile jetable. SOURCÉ par rehearsal-retrait.sh (mode geste-6), qui fournit la
# pile de production, les sondes 10/s et les contrôles : gestes 1 à 5 avec le vrai go-retrait.sh (cible : dernier
# commit avant R6), puis go-retrait-6.sh vers HEAD, avec refus, pannes, kill -9, reprise et retours. Les anciennes
# variables restent dans le .env, comme en production.
# shellcheck disable=SC2034,SC2154 # variables et fonctions de rehearsal-retrait.sh
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours

etape G15 "gestes 1 à 5, sans retour, cible ${CIBLE:0:12}"
for g in sauvegarde gateway web arret-api supprime-api; do
  [ "$g" != arret-api ] || sleep 65 # les connexions fermées depuis le geste 3 s'effacent
  if [ "$g" = web ]; then avec_coupure gs "g15-$g" "$g"; else gs "g15-$g" "$g"; fi
  reussit "$g" " FAIT"
  [ "$g" != gateway ] || restes_env || die ".env (amonts restés)"
done
commun "après le geste 5"

SCRIPT=go-retrait-6.sh
printf 'REPETITION_GESTE_6=REUSSIE\nREPETITION_GESTE_6_COMMIT=%s\n' "$SHA" > "$OUT/src/docs/reviews/essai-repetition-geste-6.md" || die "compte rendu d'essai"
image_de() { docker inspect "$(cid "$1")" --format '{{.Image}}'; }
env_noms() { docker inspect "$(cid "$1")" --format '{{range .Config.Env}}{{println .}}{{end}}' | sed 's/=.*//' | grep -cxE 'SYMFONY_INTERNAL_URL|INTERNAL_API_SECRET|INTERNAL_SECRET_BOARD_TO_SYMFONY'; }
AVANT_I=$(image_de identity) && AVANT_B=$(image_de board) || die "images d'avant"
N_INV=0
vraie_invitation() { # e-mail inconnu invité, puis inscrit : le claim d'identity vers board crée l'adhésion
  local j c
  expect "$1 : données intactes avant de nouvelles lignes" "$(donnees | cksum)" "$(cksum <<< "$D0")"
  N_INV=$((N_INV + 1))
  TOKEN=$(connexion recette@exemple.test) || { ko "$1 : connexion"; return; }
  c=$(json -o /dev/null -w '%{http_code}' --data "{\"email\":\"nouveau$N_INV@exemple.test\"}" "$BASE/api/boards/$BOARD/members")
  case "$c" in 20?) ;; *) ko "$1 : invitation ($c)" ;; esac
  j=$(inscrire "nouveau$N_INV@exemple.test" Nouveau) || { ko "$1 : inscription"; return; }
  c=$(TOKEN=$j; appel -o /dev/null -w '%{http_code}' "$BASE/api/boards/$BOARD")
  expect "$1 : inscription d'un invité, tableau ouvert" "$c" 200
  # Lignes voulues : le relevé de comparaison repart d'ici.
  D0=$(donnees) || die "relevé des données"
}
# Un message livré est remis en attente APRES les portes : la nouvelle version doit le livrer à son tour.
en_attente() { # en_attente SERVICE DESTINATION JOURNAL ; pose MSG
  MSG=$(sql "select max(id) from $1.outbox_message where destination='$2' and status='DELIVERED'")
  [[ "$MSG" =~ ^[0-9]+$ ]] || { ko "aucun message $2 livré à rejouer"; MSG=0; return; }
  (
    fin=$((SECONDS + 600))
    until grep -qF "recréation de $1 (coupure" "$OUT"/logs/*-"$3".log 2> /dev/null; do [ "$SECONDS" -lt "$fin" ] || exit 1; sleep 0.2; done
    sql "update $1.outbox_message set status='PENDING', delivered_at=null, available_at=utc_timestamp(6) + interval 40 second where id=$MSG"
    sql "select status from $1.outbox_message where id=$MSG" > "$OUT/logs/message-$1.txt"
  ) &
}
message_livre() { # message_livre SERVICE
  expect "message d'outbox de $1 remis en attente pendant le geste" "$(cat "$OUT/logs/message-$1.txt" 2> /dev/null)" PENDING
  expect "message d'outbox de $1 livré par la nouvelle version" "$(sql "select status from $1.outbox_message where id=$MSG")" DELIVERED
}
mesure() { grep '^coupure mesurée' "$G" | while read -r l; do log "$l"; done; }
nouveau() { # nouveau SERVICE IMAGE_AVANT
  [ "$(image_de "$1")" != "$2" ] && ok "$1 : nouvelle image" || ko "$1 : image inchangée"
  expect "$1 : anciennes variables dans le conteneur" "$(env_noms "$1")" 0
}

etape S0 "refus, préparation, sauvegarde"
gs s0-sans-preparation identity
expect "identity sans préparation : code" "$RC" 1
dit "identity sans préparation" "rien de préparé"
gs s0-preparer-dry "preparer $SHA" DRY=1
reussit "préparation DRY" "DRY : portes vertes"
gs s0-preparer "preparer $SHA"
reussit "préparation" "Production inchangée"
gs s0-identity-tot identity
dit "identity sans sauvegarde" "sauvegarde non faite"
gs s0-sauvegarde-dry sauvegarde DRY=1
reussit "sauvegarde DRY" "DRY : portes vertes"
gs s0-sauvegarde sauvegarde
reussit "sauvegarde" "SAUVEGARDE FAITE"
dit "restauration prouvée" "restauration prouvée"
MSG=$(sql "select max(id) from board.outbox_message where status='DELIVERED'")
for e in FAILED PENDING; do
  sql "update board.outbox_message set status='$e', available_at=utc_timestamp(6) + interval 1 day where id=$MSG"
  gs "s0-outbox-$e" identity RETRAIT_ATTENTE_S=5
  expect "outbox $e : code" "$RC" 1
  dit "outbox $e : motif" "message(s) $e"
done
sql "update board.outbox_message set status='DELIVERED' where id=$MSG"
expect "refus : identity non touché" "$(image_de identity)" "$AVANT_I"
commun "avant le geste 6"

etape S1 "identity : panne, kill -9, reprise, retour"
gs s1-dry identity DRY=1
reussit "identity DRY" "DRY : portes vertes"
avec_coupure gs s1-panne identity RETRAIT_PANNE=identity
expect "panne identity : code" "$RC" 1
dit "panne identity" "RETOUR CONFIRME (identity)"
expect "panne identity : image d'avant" "$(image_de identity)" "$AVANT_I"
expect "panne identity : checkout d'avant" "$(git -C "$PILE_DIR" rev-parse HEAD)" "$CIBLE"
commun "identity, panne"
avec_coupure gs s1-coupure identity RETRAIT_PANNE=identity:coupure
expect "identity, script tué" "$RC" 137
en_attente identity symfony-invitations s1-identity
avec_coupure gs s1-identity identity
dit "identity, relance : retour d'abord" "RETOUR CONFIRME (identity)"
reussit "identity" "IDENTITY FAIT"
mesure
nouveau identity "$AVANT_I"
message_livre identity
expect "identity : board non touché" "$(image_de board)" "$AVANT_B"
commun "identity"
vraie_invitation "identity neuf, board d'avant"
avec_coupure gs s1-retour "retour identity"
reussit "retour identity" "RETOUR CONFIRME (identity)"
expect "retour identity : image d'avant" "$(image_de identity)" "$AVANT_I"
commun "retour identity"
avec_coupure gs s1-bis identity
reussit "identity rejoué" "IDENTITY FAIT"
mesure

etape S2 "board : panne, kill -9, reprise, retours des deux"
gs s2-dry board DRY=1
reussit "board DRY" "DRY : portes vertes"
avec_coupure gs s2-panne board RETRAIT_PANNE=board
expect "panne board : code" "$RC" 1
dit "panne board" "RETOUR CONFIRME (board)"
expect "panne board : image d'avant" "$(image_de board)" "$AVANT_B"
commun "board, panne"
avec_coupure gs s2-coupure board RETRAIT_PANNE=board:coupure
expect "board, script tué" "$RC" 137
en_attente board symfony-notifications s2-board
avec_coupure gs s2-board board
dit "board, relance : retour d'abord" "RETOUR CONFIRME (board)"
reussit "board" "GESTE 6 FAIT"
dit "verify=check" "verify=check de board : vert"
dit "lignes du .env nommées" "SYMFONY_INTERNAL_URL INTERNAL_API_SECRET INTERNAL_SECRET_BOARD_TO_SYMFONY APP_SECRET API_BIND API_PORT"
mesure
nouveau board "$AVANT_B"
message_livre board
commun "board"
gs s2-ordre "retour identity"
dit "retour dans le mauvais ordre : refusé" "revenir d'abord de board"
avec_coupure gs s2-retour-b "retour board"
reussit "retour board" "RETOUR CONFIRME (board)"
expect "retour board : image d'avant" "$(image_de board)" "$AVANT_B"
commun "retour board"
vraie_invitation "board revenu"
avec_coupure gs s2-retour-i "retour identity"
reussit "retour identity après board" "RETOUR CONFIRME (identity)"
expect "retours : checkout d'avant" "$(git -C "$PILE_DIR" rev-parse HEAD)" "$CIBLE"
expect "retours : anciennes variables de nouveau transmises" "$(env_noms identity) $(env_noms board)" "2 2"
commun "retour des deux"
avec_coupure gs s2-identity-bis identity
reussit "identity, dernière fois" "IDENTITY FAIT"
mesure
avec_coupure gs s2-board-bis board
reussit "board, dernière fois" "GESTE 6 FAIT"
mesure
nouveau identity "$AVANT_I"
nouveau board "$AVANT_B"
expect "anciens secrets toujours dans le .env jetable, sans effet" "$(grep -cE '^(INTERNAL_API_SECRET|INTERNAL_SECRET_BOARD_TO_SYMFONY)=' "$PILE_DIR/.env")" 2
vraie_invitation "geste 6 terminé"
for f in page envois; do
  expect "sonde $f : aucun échec pendant le geste 6" "$(awk -v a="$(sed -n 2p "$OUT/fenetres" | cut -d' ' -f1)" '$1 >= a && ($3 ~ /^5/ || $3 == "000") { n++ } END { print n + 0 }' "$OUT/logs/sonde-$f.log")" 0
done
