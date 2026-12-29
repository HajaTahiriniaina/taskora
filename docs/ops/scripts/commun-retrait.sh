#!/bin/bash
# Sauvegarde « prouvée restaurable » (reprise de commun-dc.sh). A SOURCER après session.sh : dbq, dump, hors, D,
# PROJET. Aucun contenu affiché : noms de tables et nombres seulement.
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
cont() { echo "$PROJET-$1-1"; }
REQ_TABLES="from information_schema.tables where table_type='BASE TABLE' and table_schema not in ('mysql','information_schema','performance_schema','sys')"
# Le jetable : nom exact et étiquette, pour que le retour le retire sans rien prendre d'autre. Il garde une
# copie de la base tant qu'il tourne (« kill -9 » : aucun piège ne passe).
JETABLE="$PROJET-retrait-restauration"
ETIQUETTE_JETABLE="taskora.retrait-restauration=$PROJET"
jetables() { docker ps -aq --filter "name=^$JETABLE\$" --filter "label=$ETIQUETTE_JETABLE"; }
# Ses données sont en mémoire : tmpfs de 512 Mio (fichiers d'un serveur neuf, journaux) plus 3 fois les tables,
# mémoire du conteneur = tmpfs plus 768 Mio pour le serveur, sans échange disque.
JETABLE_MAX_MIO=3072
jetable_tmpfs() { echo $((512 + 3 * $1)); }
jetable_memoire() { echo $((512 + 3 * $1 + 768)); }
taille_base() { # Mio des tables (données et index), arrondis au-dessus ; code 1 si illisible
  local o
  o=$(dbq "select coalesce(sum(data_length+index_length),0) $REQ_TABLES" < /dev/null) || return 1
  [[ "$o" =~ ^[0-9]+$ ]] || return 1
  echo $(((o + 1048575) / 1048576))
}
requete_comptes() { # liste « base.table » sur l'entrée
  awk -F. '{printf "%sselect \047CNT\047, \047%s\047, count(*) from `%s`.`%s`", (NR > 1 ? " union all " : ""), $0, $1, $2} END {print ";"}'
}
sauvegarde_prouvee() ( # sauvegarde_prouvee ETIQUETTE ; sous-shell : le conteneur jetable est toujours retiré
  R=$JETABLE
  trap 'hors docker rm -f "$R" > /dev/null 2>&1' EXIT
  trap 'exit 130' INT TERM HUP
  img=$(docker inspect "$(cont database)" --format '{{.Image}}') && [ -n "$img" ] || { echo "image de la base illisible"; exit 1; }
  B=$(taille_base) || { echo "taille de la base illisible"; exit 1; }
  mem=$(jetable_memoire "$B")
  [ "$mem" -le "$JETABLE_MAX_MIO" ] || { echo "base trop grosse ($B Mio) pour la preuve de restauration en mémoire"; exit 1; }
  for essai in 1 2 3; do
    tables=$(dbq "select concat(table_schema,'.',table_name) $REQ_TABLES order by 1" < /dev/null) && [ -n "$tables" ] || { echo "tables illisibles"; exit 1; }
    q=$(requete_comptes <<< "$tables")
    dbq "$q" < /dev/null > "$D/comptes-avant.txt" || { echo "comptage impossible"; exit 1; }
    S=$(dump "$1-$essai")
    echo "$S"
    case "$S" in *'Dump completed=1') ;; *) echo "sauvegarde incomplète"; exit 1 ;; esac
    dbq "$q" < /dev/null > "$D/comptes-apres.txt" || { echo "comptage impossible"; exit 1; }
    f="$D/dump-$1-$essai.sql"
    # Répétition seulement : une sauvegarde qui perd des lignes doit être refusée.
    if [ "$PROJET" != taskora ] && [ "${RETRAIT_PANNE:-}" = restauration ]; then
      t=$(awk '$3 > 0 {print $2; exit}' "$D/comptes-apres.txt")
      printf 'SET foreign_key_checks=0;\nDELETE FROM `%s`.`%s`;\n' "${t%%.*}" "${t#*.}" >> "$f"
      echo "PANNE SIMULEE : restauration"
    fi
    hors docker rm -f "$R" > /dev/null 2>&1
    hors docker run -d --name "$R" --label "$ETIQUETTE_JETABLE" --network none --memory "${mem}m" --memory-swap "${mem}m" \
      --tmpfs "/var/lib/mysql:size=$(jetable_tmpfs "$B")m" -e MARIADB_ALLOW_EMPTY_ROOT_PASSWORD=1 "$img" > /dev/null ||
      { echo "MariaDB jetable non démarré"; exit 1; }
    fin=$((SECONDS + 180))
    # Le serveur d'initialisation n'écoute pas en TCP : une réponse TCP vient du serveur définitif.
    until docker exec "$R" mariadb -uroot --protocol=tcp -h127.0.0.1 -e 'select 1' < /dev/null > /dev/null 2>&1; do
      [ "$SECONDS" -lt "$fin" ] || { echo "MariaDB jetable muet après 180 s"; exit 1; }
      sleep 2
    done
    # Une seule session : elle reste authentifiée même si la sauvegarde remplace les comptes.
    { cat "$f"; printf '%s\n' "$q" "select 'TAB', concat(table_schema,'.',table_name) $REQ_TABLES;"; } |
      docker exec -i "$R" mariadb -uroot -N -B > "$D/comptes-restaures.txt" 2> "$D/restauration.log" ||
      { echo "restauration en échec (journal : $D/restauration.log)"; exit 1; }
    # Répétition seulement : arrêt brutal du script et de ce sous-shell, le jetable reste avec la copie.
    if [ "$PROJET" != taskora ] && [ "${RETRAIT_PANNE:-}" = restauration:coupure ]; then
      echo "PANNE SIMULEE : restauration:coupure"
      kill -9 $$ "$(exec sh -c 'echo "$PPID"')"
    fi
    if awk -F'\t' '
      FILENAME == ARGV[1] {a[$2] = $3; next}
      FILENAME == ARGV[2] {b[$2] = $3; next}
      $1 == "CNT" {r[$2] = $3; next}
      $1 == "TAB" {t[$2] = 1}
      END {
        for (k in b) {
          n++
          if (!(k in t) || !(k in r)) { print "table absente de la restauration : " k; ko = 1; continue }
          bas = a[k] + 0; haut = b[k] + 0
          if (bas > haut) { x = bas; bas = haut; haut = x }
          if (r[k] + 0 < bas || r[k] + 0 > haut) { print "lignes différentes : " k " restaurées=" r[k] " en service=" a[k] " puis " b[k]; ko = 1 }
          else if (bas != haut) bouge++
          total += r[k]
        }
        for (k in t) if (!(k in b)) { print "table en trop dans la restauration : " k; ko = 1 }
        if (!ko) printf "restauration prouvée : %d tables, %d lignes, %d table(s) écrite(s) pendant la sauvegarde\n", n, total, bouge
        exit ko
      }' "$D/comptes-avant.txt" "$D/comptes-apres.txt" "$D/comptes-restaures.txt"; then exit 0; fi
    echo "essai $essai : la restauration ne correspond pas"
  done
  exit 1
)
