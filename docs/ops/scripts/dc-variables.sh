#!/bin/bash
# Ajoute au .env racine de la production les variables du déploiement commun (DC). A lancer par
# l'utilisateur : bash dc-variables.sh <s3|local> <avec-import|sans-import>   ;  DRY=1 : liste seulement.
# Ajout seulement : aucune ligne existante n'est modifiée, COMPOSE_FILE n'est jamais écrit, aucune valeur
# n'est affichée. Sauvegarde du .env en 0600 avant écriture. Une clé déjà présente est refusée (sauf valeur
# fixe non secrète déjà identique). Code : 0 tout est en place, 3 au moins une clé refusée, 2 usage, 1 erreur.
set -u -o pipefail
umask 077
STOCKAGE="${1:-}"
IMPORT="${2:-}"
case "$STOCKAGE:$IMPORT" in
  s3:avec-import | s3:sans-import | local:avec-import | local:sans-import) ;;
  *) echo "usage : dc-variables.sh <s3|local> <avec-import|sans-import>"; exit 2 ;;
esac
PROJET="${TASKORA_PROJECT:-taskora}"
if [ "$PROJET" = taskora ]; then CHECKOUT=/Users/macos/Sites/TrelloScoplan
else CHECKOUT="${TASKORA_CHECKOUT:?TASKORA_CHECKOUT requis}"; fi
F="$CHECKOUT/.env"
[ -f "$F" ] && [ -r "$F" ] && [ -w "$F" ] || { echo "ARRET : $F absent ou non modifiable (rien n'a été écrit)"; exit 1; }
command -v openssl > /dev/null || { echo "ARRET : openssl absent"; exit 1; }

# Les deux secrets d'import sont posés même sans import : board les lit, et ne sera pas recréé le jour de l'accord.
SECRETS="ATTACHMENT_DB_PASSWORD INTERNAL_SECRET_BOARD_TO_ATTACHMENT INTERNAL_SECRET_BOARD_TO_NOTIFICATION INTERNAL_SECRET_IMPORT_TO_BOARD INTERNAL_SECRET_IMPORT_TO_ATTACHMENT"
FIXES="NOTIFICATION_INTERNAL_URL=http://web:8088 STORAGE_INTERNAL_URL=http://web:8088 BOARD_GRANT_COMMENT_FILES=on STORAGE_DRIVER=$STOCKAGE"
if [ "$IMPORT" = avec-import ]; then
  SECRETS="$SECRETS IMPORT_DB_PASSWORD"
  FIXES="$FIXES BOARD_GRANT_TRELLO_IMPORT=on ATTACHMENT_GRANT_TRELLO_FILES=on"
fi

# Nombre de lignes qui définissent la clé (indentation et « export » compris) ; arrêt si illisible.
presente() {
  local n
  n=$(grep -cE "^[[:space:]]*(export[[:space:]]+)?$1[[:space:]]*=" "$F")
  [ "$?" -le 1 ] || { echo "ARRET : lecture du .env en échec" >&2; exit 1; }
  echo "$n"
}
A_AJOUTER=""
REFUS=0
for cle in $SECRETS; do
  n=$(presente "$cle") || exit 1
  if [ "$n" = 0 ]; then A_AJOUTER="$A_AJOUTER $cle"
  elif [ "$cle" = INTERNAL_SECRET_BOARD_TO_NOTIFICATION ]; then
    # notification l'exige au démarrage depuis T0 : sa présence est l'état normal (valeur jugée par le pré-contrôle).
    echo "$cle : déjà posé, ligne non touchée"
  else echo "REFUS $cle : existe déjà, ligne non touchée"; REFUS=1; fi
done
for paire in $FIXES; do
  cle=${paire%%=*}
  n=$(presente "$cle") || exit 1
  if [ "$n" = 0 ]; then A_AJOUTER="$A_AJOUTER $paire"
  elif [ "$n" = 1 ] && [ "$(grep -cxF "$paire" "$F")" = 1 ]; then echo "$cle : déjà en place, conforme"
  else echo "REFUS $cle : existe déjà avec une autre écriture, à corriger à la main (attendu : $paire)"; REFUS=1; fi
done

if [ -n "$A_AJOUTER" ] && [ "${DRY:-0}" != 1 ]; then
  D="$HOME/taskora-backups/deploiement-commun"
  mkdir -p "$D" && chmod 700 "$D" || { echo "ARRET : dossier de sauvegarde (rien n'a été écrit)"; exit 1; }
  S="$D/env-avant-$(date -u +%Y%m%d-%H%M%S)-$$"
  cp "$F" "$S" && chmod 600 "$S" && cmp -s "$F" "$S" || { echo "ARRET : sauvegarde du .env impossible (rien n'a été écrit)"; exit 1; }
  echo "sauvegarde : $S (0600)"
  # Tout le bloc est préparé avant une seule écriture ; printf est interne au shell (rien dans « ps »).
  bloc=""
  for x in $A_AJOUTER; do
    case "$x" in
      *=*) bloc="$bloc$x
" ;;
      *)
        v=$(openssl rand -hex 32) && [ "${#v}" = 64 ] || { echo "ARRET : génération impossible (rien n'a été écrit)"; exit 1; }
        bloc="$bloc$x=$v
"
        ;;
    esac
  done
  v=""
  [ -z "$(tail -c 1 "$F")" ] || bloc="
$bloc"
  printf '%s' "$bloc" >> "$F" || { echo "ARRET : écriture impossible ; comparer avec $S"; exit 1; }
  bloc=""
  [ "$(head -c "$(wc -c < "$S")" "$F" | cksum)" = "$(cksum < "$S")" ] || { echo "ARRET : le début du .env a changé ; restaurer $S"; exit 1; }
fi
for x in $A_AJOUTER; do
  if [ "${DRY:-0}" = 1 ]; then echo "à ajouter : ${x%%=*}"; else echo "ajouté : ${x%%=*}"; fi
done

if [ "$STOCKAGE" = s3 ]; then
  echo "A poser à la main (vous seul), mêmes valeurs que backend/.env sauf la clé d'accès, DISTINCTE de celle d'api :"
  for cle in AWS_S3_BUCKET AWS_S3_REGION AWS_S3_ENDPOINT AWS_S3_PREFIX AWS_S3_PUBLIC_URL ATTACHMENT_AWS_ACCESS_KEY_ID ATTACHMENT_AWS_SECRET_ACCESS_KEY; do
    n=$(presente "$cle") || exit 1
    echo "  $cle : $([ "$n" = 0 ] && echo absente || echo présente)"
  done
fi
echo "COMPOSE_FILE : ne pas le modifier maintenant ; dc-deployer.sh donne la ligne à écrire à la fin."
[ "$REFUS" = 0 ] || exit 3
exit 0
