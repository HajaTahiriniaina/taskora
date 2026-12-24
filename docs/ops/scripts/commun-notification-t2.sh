#!/bin/bash
# Fonctions communes à la préparation et à la bascule de T2 de notification (prep-notification-t2.sh,
# go-notification-t2.sh). A SOURCER après session.sh, avec OPS, D et une fonction « stop » définis.
# Aucune valeur de clé ni d'adresse n'est affichée : les clés restent dans les conteneurs, seules des
# empreintes SHA-256 sont comparées, et elles ne sont pas affichées non plus.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
VIDE=e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855 # SHA-256 de la chaîne vide
TRACE_T1="$D/t1-essai-conforme.txt"

# Porte « T1 basculée et son contrôle essai CONFORME ». check-notification.sh n'écrit aucune trace : le
# contrôle est donc lancé ici, et son succès est noté avec l'instant de la bascule T1 (n1-T0.txt). La trace
# ne vaut que pour cette bascule : un retour puis une nouvelle bascule changent n1-T0.txt.
porte_essai_t1() {
  local t
  t=$(cat "$D/n1-T0.txt" 2> /dev/null) && [ -n "$t" ] || stop "aucune bascule de T1 enregistrée dans $D (n1-T0.txt) : basculer T1 d'abord"
  if grep -qx "T0_T1=$t" "$TRACE_T1" 2> /dev/null; then
    echo "T1 (bascule du $t) : essai déjà constaté CONFORME"
    return 0
  fi
  echo "T1 (bascule du $t) : lancement de check-notification.sh essai"
  bash "$OPS/check-notification.sh" essai || stop "le contrôle « essai » de T1 n'est pas CONFORME : finir l'essai de T1 ou traiter l'erreur"
  printf 'T0_T1=%s\nDEPUIS=%s\n' "$t" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$TRACE_T1" || stop "trace de T1 non écrite"
}

# Début de la fenêtre jugée par les portes : au plus une heure, et jamais avant la dernière recréation de
# notification (ses quelques 502 ne sont pas un défaut de la tranche précédente).
depuis_porte() {
  local h r
  h=$(date -u -v-1H +%Y-%m-%dT%H:%M:%SZ)
  r=$(sed -n 's/^DEPUIS=//p' "$TRACE_T1" 2> /dev/null)
  if [[ "$r" > "$h" ]]; then echo "$r"; else echo "$h"; fi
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
