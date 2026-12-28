#!/bin/bash
# Mesures M1-M12 encore nécessaires à T1 d'attachment (attachment-migration.md §9.2 et §9.3). LECTURE SEULE
# (session READ ONLY ; GET sur /uploads/ pour M12), nombres seulement : aucun nom de fichier, aucune clé.
# A lancer par l'utilisateur (D-ATT-10) : bash mesures-attachment-t1.sh
# Jouable avant le déploiement commun. Ecrit $D/mesures-attachment-t1.txt, lu par go-attachment-t1.sh.
# M8 et M10 (« utiles ») ne sont pas rejouées : elles ne bloquent rien.
# DEROGATION_M3_M6=<référence> : si M3 (hors motif) ou M6 (clé partagée) n'est pas nul, référence (D-...) de la
# décision écrite de Paul, consignée dans docs/specs/decisions.md sur une ligne qui nomme M3 ou M6 ; le go l'affiche.
set -u -o pipefail
OPS=$(cd "$(dirname "$0")" && pwd)
export D="${D_ATTACH:-$HOME/taskora-backups/bascule-attachment}"
stop() { echo "ARRET : $*, aucun verdict"; exit 1; }
# shellcheck source=session.sh
. "$OPS/session.sh" || exit 1
# shellcheck source=commun-attachment.sh
. "$OPS/commun-attachment.sh" || exit 1
OUT="$D/mesures-attachment-t1.txt"
echo "MESURES_EPOCH=$(date +%s)" > "$OUT"
q() { # q ETIQUETTE SQL
  local r
  r=$(dbq "SET SESSION TRANSACTION READ ONLY; $2" < /dev/null) || stop "$1 en échec"
  printf '%s\n' "$r" | sed "/^$/d; s/^/$1 /" | tee -a "$OUT"
}
T="taskora.attachment"
IMG='[.](png|jpg|gif|webp)$'
q M1 "SELECT CONCAT('n=', COUNT(*), ' total_octets=', COALESCE(SUM(size),0), ' max_octets=', COALESCE(MAX(size),0), ' vides=', COALESCE(SUM(size=0),0), ' au_dela_100mio=', COALESCE(SUM(size>104857600),0), ' avec_miniature=', COALESCE(SUM(thumb_key IS NOT NULL),0), ' avec_apercu=', COALESCE(SUM(preview_key IS NOT NULL),0), ' de_commentaire=', COALESCE(SUM(comment_id IS NOT NULL),0), ' sans_auteur=', COALESCE(SUM(uploader_id IS NULL),0)) FROM $T"
q M3 "SELECT CONCAT('anciennes=', COALESCE(SUM(storage_key REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}[.](png|jpg|gif|webp)\$'),0), ' nouvelles=', COALESCE(SUM(storage_key REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}/[A-Za-z0-9][A-Za-z0-9._-]{0,119}\$'),0), ' hors_motif=', COALESCE(SUM(storage_key NOT REGEXP '^[0-9]{4}/[0-9]{2}/[a-f0-9]{32}([.](png|jpg|gif|webp)|/[A-Za-z0-9][A-Za-z0-9._-]{0,119})\$'),0)) FROM $T"
q M4 "SELECT CONCAT('famille=', famille, ' n=', COUNT(*), ' max_octets=', COALESCE(MAX(size),0)) FROM (SELECT size, CASE WHEN storage_key REGEXP '$IMG' THEN 'image' WHEN storage_key REGEXP '[.]pdf\$' THEN 'pdf' WHEN storage_key REGEXP '[.](docx?|docm|dotx?|odt|ott|rtf|wpd|pages|pptx?|pptm|ppsx?|potx?|odp|otp|key|xlsx?|xlsm|xlsb|ods|ots|numbers)\$' THEN 'bureautique' WHEN storage_key REGEXP '[.](mp4|m4v|mov|webm|ogv|mp3|m4a|aac|wav|oga|ogg|opus|flac|weba)\$' THEN 'media' WHEN storage_key REGEXP '[.]bin\$' THEN 'bin' ELSE 'autre' END famille FROM $T) f GROUP BY famille"
q M5 "SELECT CONCAT('nom_max=', COALESCE(MAX(CHAR_LENGTH(name)),0), ' nom_non_ascii=', COALESCE(SUM(name <> CONVERT(name USING ascii)),0), ' nom_avec_barre=', COALESCE(SUM(LOCATE('/', name) > 0 OR LOCATE(CHAR(92), name) > 0),0), ' types_distincts=', COUNT(DISTINCT mime_type)) FROM $T"
q M6 "SELECT CONCAT('miniatures_partagees=', (SELECT COUNT(*) FROM (SELECT thumb_key FROM $T WHERE thumb_key IS NOT NULL GROUP BY thumb_key HAVING COUNT(*)>1) t), ' apercus_partages=', (SELECT COUNT(*) FROM (SELECT preview_key FROM $T WHERE preview_key IS NOT NULL GROUP BY preview_key HAVING COUNT(*)>1) p), ' couverture_autre_carte=', (SELECT COUNT(*) FROM taskora.card c JOIN $T a ON a.id=c.cover_attachment_id WHERE a.card_id<>c.id), ' couverture_non_image=', (SELECT COUNT(*) FROM taskora.card c JOIN $T a ON a.id=c.cover_attachment_id WHERE a.storage_key NOT REGEXP '$IMG'))"
q M7 "SELECT CONCAT('carte_archivee=', COALESCE(SUM(c.archived_at IS NOT NULL),0), ' carte_corbeille=', COALESCE(SUM(c.deleted_at IS NOT NULL),0), ' liste_corbeille=', COALESCE(SUM(l.deleted_at IS NOT NULL),0), ' tableau_corbeille=', COALESCE(SUM(b.deleted_at IS NOT NULL),0)) FROM $T a JOIN taskora.card c ON c.id=a.card_id JOIN taskora.board_list l ON l.id=c.list_id JOIN taskora.board b ON b.id=c.board_id"
q M9 "SELECT CONCAT('transferts_en_attente=', COALESCE(SUM(status='pending'),0), ' total=', COUNT(*)) FROM taskora.trello_import_file"

pilote=$(att_valeur api STORAGE_DRIVER) || stop "environnement d'api illisible"
pilote=$(att_normalise STORAGE_DRIVER "$pilote")
echo "Q1 pilote=$pilote" | tee -a "$OUT"
if [ "$pilote" = local ]; then
  m=$(docker compose exec -T api sh -c 'find public/uploads -type f | wc -l; find public/uploads -maxdepth 2 -type d -exec stat -c "%u:%g %a" {} + | sort | uniq -c' < /dev/null) || stop "volume uploads illisible"
  { echo "M2 objets=$(head -n 1 <<< "$m" | tr -d ' ')"; sed '1d; s/^ */M11 dossiers /' <<< "$m"; } | tee -a "$OUT"
else
  echo "M2 non mesuré (S3 : le listage demande des identifiants hors de la pile) ; T1 ne supprime rien" | tee -a "$OUT"
  u=$(att_valeur api AWS_S3_PUBLIC_URL) || stop "environnement d'api illisible"
  echo "Q2 url_publique=$([ -n "$u" ] && echo oui || echo non)" | tee -a "$OUT"
fi

a=$(att_amont ATTACHMENT_T1_UPSTREAM) || stop "amonts illisibles"
[ "$a" = api:80 ] || stop "M12 est la référence de Symfony : T1 ne doit pas être routée"
lat=$(att_latence 200) || stop "M12 en échec"
echo "M12 $lat" | tee -a "$OUT"

ko=""
grep -qE '^M3 .* hors_motif=0$' "$OUT" || ko="$ko M3"
grep -qE '^M6 miniatures_partagees=0 apercus_partages=0 ' "$OUT" || ko="$ko M6"
if [ -z "$ko" ]; then echo "VERDICT_T1=OK" | tee -a "$OUT"
elif [ -n "${DEROGATION_M3_M6:-}" ]; then
  ref=$DEROGATION_M3_M6
  [[ "$ref" =~ ^D-[A-Za-z0-9-]+$ ]] || stop "DEROGATION_M3_M6 doit être la référence d'une décision écrite (D-...)"
  lignes=$(grep -E "(^|[^A-Za-z0-9-])$ref([^A-Za-z0-9-]|\$)" "$OPS/../../specs/decisions.md") ||
    stop "décision $ref absente de docs/specs/decisions.md"
  # La référence retirée avant la recherche : son propre nom ne dit pas ce qu'elle décide.
  grep -qE '(^|[^A-Za-z0-9-])M[36]([^A-Za-z0-9-]|$)' <<< "${lignes//$ref/}" ||
    stop "la ligne de la décision $ref ne nomme ni M3 ni M6"
  echo "dérogation pour$ko" | tee -a "$OUT"
  { echo "DEROGATION_M3_M6=$ref"; echo "VERDICT_T1=OK"; } | tee -a "$OUT"
else
  echo "VERDICT_T1=ROUGE ($ko non nul : décision de Paul avant la bascule)" | tee -a "$OUT"
  exit 1
fi
echo "Relevé : $OUT"
