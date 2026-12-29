# shellcheck shell=bash
# shellcheck disable=SC2016 # les $VARIABLES entre apostrophes sont développées dans les conteneurs
# shellcheck disable=SC2015 # « test && ok || ko » : ok et ko réussissent toujours
# shellcheck disable=SC2154 # variables et fonctions de rehearsal-import-t2.sh, qui charge ce fichier
# Bascule T2 d'import DERRIÈRE LA GATEWAY, comme en production : chargé par rehearsal-import-t2.sh quand
# REH_GATEWAY=1, après son RB0 (pile, Trello simulé, amonts des tranches, référence de board). Le checkout
# joué est au commit de production (REH_PROD_COMMIT), les scripts au commit d'où l'utilisateur les lance
# (REH_OPS_COMMIT), avec leurs propres comptes rendus et registre : aucun compte rendu fabriqué, aucune
# porte dispensée. CI : .github/workflows/rehearsal-import-t2-gateway.yml
#
# GW0 gateway routée par go-gateway.sh ; GW1 bascule, preuve, essai ; GW2 délai de relecture des amonts ;
# GW3 retour vers api:80, consigne des 2 minutes, rouge après commutation, reprise ; GW4 transfert long,
# 100 Mio, 422, mémoire de la gateway ; GW5 check-gateway, retour et remise de la gateway ; GW6 503 avec
# Retry-After et 422 d'un bouchon, 503 réel d'import-service.

DGW="$OUT/home/taskora-backups/bascule-gateway"
DNOTIF="$OUT/home/taskora-backups/bascule-notification"
REGISTRE="$OUT/outils/docs/ops/conformite-tranches.md"
ENVF="$OUT/prod/.env"
GWENV=(COMMIT_ATTENDU="$HEAD_SHA" FENETRE=30)
mkdir -p "$DNOTIF" && chmod 700 "$DNOTIF" || die "dossier de notification"

amont_env() { # CLE VALEUR : la ligne que l'utilisateur écrit dans le .env (ici celui de la pile jetable)
  touch "$ENVF" && chmod 600 "$ENVF" && { grep -v "^$1=" "$ENVF" > "$ENVF.tmp" || true; } &&
    echo "$1=$2" >> "$ENVF.tmp" && mv "$ENVF.tmp" "$ENVF" || die ".env de la pile jetable"
}
env_web() { dc config --format json 2> /dev/null | jq -r ".services.web.environment.$1"; }
journal_gw() { docker logs "$@" "$(cid gateway)" 2>&1; }
gw_dit() { # libellé motif : lignes du journal de la gateway
  local n
  n="$(nombre "$2" docker logs "$(cid gateway)")"
  [ "$n" != illisible ] && [ "$n" -ge 1 ] && ok "$1 ($n lignes au journal de la gateway)" || ko "$1 : « $2 » au journal de la gateway = $n"
}
routee() { expect "$1 : /api/ par la gateway" "$(amont API_GATEWAY_UPSTREAM)" gateway:8080; }
sonde() { # libellé
  gs_args sonde
  gs check-gateway.sh
  expect "$1 : check-gateway.sh sonde, code" "$RC" 0
  dit "$1 : sonde verte" "CONTROLE sonde : CONFORME"
}
gs_args() { ARGS=("$@"); }
ids_pile() {
  local s
  for s in web api board identity database converter notification attachment import gateway; do
    echo "$s $(docker inspect "$(cid "$s")" --format '{{.Image}} {{.Created}} {{.State.StartedAt}}' 2> /dev/null || echo illisible)"
  done
}
# relecture CIBLE : commute T2 et mesure, depuis le retour de « taskora-upstream set », le premier appel public
# servi par la cible ; puis 20 appels de suite, tous par elle. DELAI (s) et DELAI_MAX.
DELAI_MAX=0
relecture() {
  local cible=$1 attendu=symfony t0 t1 autres=0 i
  [ "$cible" = api:80 ] || attendu=import
  t0="$(now)"
  vers "$cible"
  t1="$(now)"
  until appel GET /api/boards/999999/trello-files && [ "$CODE $SERVI" = "404 $attendu" ]; do
    awk -v e="$(elapsed "$t1")" 'BEGIN{exit !(e < 30)}' || die "la gateway ne relit pas l'amont $cible en 30 s"
    sleep 0.1
  done
  DELAI="$(elapsed "$t1")"
  log "relecture $cible : servi par $attendu $DELAI s après la commande ($(elapsed "$t0") s depuis son lancement)"
  DELAI_MAX="$(awk -v a="$DELAI_MAX" -v b="$DELAI" 'BEGIN{print (b > a) ? b : a}')"
  for i in $(seq 1 20); do
    appel GET /api/boards/999999/trello-files
    [ "$CODE $SERVI" = "404 $attendu" ] || autres=$((autres + 1))
    sleep 0.1
  done
  expect "relecture $cible : 20 appels suivants sur $attendu, écarts" "$autres" 0
}
essai_ecran() { # suffixe : transfert, copie, échec puis « Réessayer », « Laisser sur Trello »
  local f="$OUT/exports/essai-$1.json"
  export_de "essai-$1" 3 5 petit 15
  # Le premier fichier est introuvable au premier passage (simulateur), puis disponible.
  sed 's#/download/petit-0\.bin#/download/retard-0.bin#g' "$f" > "$f.tmp" && mv "$f.tmp" "$f" || die "export d'essai"
  rm -f "$d/retard.bin"
  importe "essai-$1"
  B_ESSAI="$B"
  boucle "$B" && ok "essai $1 : transfert terminé" || ko "essai $1 : transfert : $CODE"
  expect "essai $1 : transfert servi par import-service" "$SERVI" import
  expect "essai $1 : en attente, copiés, en échec, total" "$(etat "$B")" "200 0 4 1 5"
  cp "$d/petit.bin" "$d/retard.bin" && chmod 644 "$d/retard.bin" || die "fichier retardé"
  appel POST "/api/boards/$B/trello-files/retry"
  expect "essai $1 : « Réessayer »" "$CODE $SERVI" "200 import"
  boucle "$B" && ok "essai $1 : reprise terminée" || ko "essai $1 : reprise : $CODE"
  expect "essai $1 : après « Réessayer »" "$(etat "$B")" "200 0 5 0 5"
  expect "essai $1 : pièces jointes" "$(pj "$B")" 5
  export_de "abandon-$1" 2 4 petit 15
  importe "abandon-$1"
  appel DELETE "/api/boards/$B/trello-files"
  expect "essai $1 : « Laisser sur Trello »" "$CODE $SERVI $(jq -r .pending "$CORPS")" "200 import 0"
  gs_args essai
  gs check-import-t2.sh
  expect "essai $1 : check-import-t2.sh essai, code" "$RC" 0
  dit "essai $1 : conforme" "CONTROLE essai : CONFORME"
  dit "essai $1 : répondant dit derrière la gateway" "répondant : derrière la gateway"
}
# direct FICHIER_SORTIE MÉTHODE CHEMIN CORPS : le même appel, de web à import-service, sans nginx ni gateway.
direct() {
  dc exec -T web curl -s -m 30 -D - -X "$2" -H @- -H 'Content-Type: application/json' --data "$4" "http://import:8080$3" \
    < "$PRIVE/h-a" | tr -d '\r' > "$1"
}
resume() { # ENTETES CORPS : statut, Retry-After et corps d'une réponse, pour comparer deux chemins
  echo "statut $(awk 'NR==1{print $2}' "$1") retry-after $(sed -nE 's/^[Rr]etry-[Aa]fter: //p' "$1") corps $(cat "$2")"
}

# ------------------------------------------------------------------ GW0 : la pile comme en production
etape GW0 "gateway routée par go-gateway.sh, T2 sur Symfony"
log "checkout de production : $(git -C "$OUT/prod" rev-parse HEAD) ; scripts : $(git -C "$OUT/outils" rev-parse HEAD)"
dc exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=notification:8080 NOTIFICATION_T3_UPSTREAM=notification:8080 > /dev/null || die "amonts de notification"
# Preuves des tranches, comme les laissent les scripts : marques d'attachment, T0 relevés dans le registre.
for n in 1 2 3 4; do
  echo reh > "$D_ATTACH_DIR/at$n-T0.txt"
  echo reh > "$D_ATTACH_DIR/at$n-conforme.txt"
done
for paire in "notification-T1 $DNOTIF/n1-T0.txt" "notification-T2 $DNOTIF/nt2-T0.txt" \
  "notification-T3 $DNOTIF/nt3-T0.txt" "import-T1 $D_IMPORT_DIR/i1-T0.txt"; do
  t="$(sed -n "s/^CONFORME ${paire%% *} T0=\([^ ]*\) .*/\1/p" "$REGISTRE" | tail -1)"
  [ -n "$t" ] || die "registre des scripts sans ligne ${paire%% *}"
  echo "$t" > "${paire#* }"
done
sleep 2
GW_PORTE_DEPUIS="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
export GW_PORTE_DEPUIS
sleep 1
gs go-gateway.sh "${GWENV[@]}"
expect "bascule de la gateway, code" "$RC" 0
dit "gateway basculée" "GATEWAY BASCULEE, contrôles à chaud verts"
[ "$RC" = 0 ] || die "sans gateway routée, rien d'autre ne vaut"
amont_env API_GATEWAY_UPSTREAM gateway:8080
routee GW0
expect "T2 avant la bascule" "$(amont IMPORT_T2_UPSTREAM)" api:80
cgroupe() { echo "/sys/fs/cgroup/system.slice/docker-$(docker inspect -f '{{.Id}}' "$(cid "$1")").scope"; }
CG_GW="$(cgroupe gateway)"
releve_memoire "$OUT/logs/gateway-memoire.txt" "$CG_GW" &
RELEVE_PIDS=($!)

# ------------------------------------------------------------------ GW1 : bascule derrière la gateway
etape GW1 "go-import-t2.sh derrière la gateway, preuve et essai"
jeton login
routes "gateway routée, avant la bascule" symfony
avant_api="$(nombre 'trello-files' docker logs "$(cid api)")"
[ "$avant_api" != illisible ] && [ "$avant_api" -ge 1 ] && ok "témoin : Symfony journalise ces routes ($avant_api lignes)" || ko "témoin : journal d'api sans trello-files ($avant_api)"
gs go-import-t2.sh DRY=1
expect "DRY, code" "$RC" 0
expect "amont T2 après DRY" "$(amont IMPORT_T2_UPSTREAM)" api:80
for s in web api; do dit "révision de $s prouvée" "$s : image au commit $HEAD_SHA"; done
dit "répétition couvrante du dépôt, sans dispense" "répétition : réussie sur "
gs go-import-t2.sh
expect "bascule, code" "$RC" 0
dit "bascule confirmée" "T2 D'IMPORT BASCULEE"
dit "contrôle à chaud derrière la gateway" "répondant : derrière la gateway, prouvé par l'essai seulement"
RETOUR="$(sed -n 's/^Retour arrière : //p' "$G" | tail -1)"
[ -n "$RETOUR" ] || die "commande de retour absente"
T0="$(cat "$D_IMPORT_DIR/i2-T0.txt")"
routee "après la bascule"
amont_env IMPORT_T2_UPSTREAM import:8080
expect ".env aligné : IMPORT_T2_UPSTREAM" "$(env_web IMPORT_T2_UPSTREAM)" import:8080
expect ".env aligné : API_GATEWAY_UPSTREAM" "$(env_web API_GATEWAY_UPSTREAM)" gateway:8080
routes "gateway routée, après la bascule" import
essai_ecran un
# Preuve directe : marqueur d'import-service sur la réponse publique, journal de la gateway, journal
# d'import-service, et aucune de ces requêtes chez Symfony.
gw_dit "T2 relayée par la gateway" " POST /api/boards/$B_ESSAI/trello-files/transfer 200 IMPORT_T2 "
n="$(nombre "Transfert : tableau $B_ESSAI, fichier [0-9]*, copié" docker logs "$(cid import)")"
expect "fichiers du tableau d'essai copiés par import-service (son journal)" "$n" 5
expect "requêtes trello-files chez Symfony depuis T0" "$(nombre 'trello-files' docker logs --since "$T0" "$(cid api)")" 0

# ------------------------------------------------------------------ GW2 : relecture à chaud
etape GW2 "la gateway relit les amonts à chaud : délai mesuré"
for _ in 1 2 3; do
  relecture api:80
  relecture import:8080
done
awk -v m="$DELAI_MAX" 'BEGIN{exit !(m <= 5)}' && ok "délai de relecture au plus $DELAI_MAX s (au plus 5)" || ko "délai de relecture $DELAI_MAX s"
log "journal de la gateway : $(journal_gw | grep -c 'Amont IMPORT_T2_UPSTREAM') changements d'amont de T2 lus"

# ------------------------------------------------------------------ GW3 : retour, consigne, reprise
etape GW3 "retour vers api:80 gateway routée, 2 minutes, reprise, rouge après commutation"
jeton login
export_de retour 5 10 lent 2097152
importe retour
R3="$B"
(curl -s -m 150 -o "$PRIVE/vol" -w '%{http_code}' -X POST -H @"$PRIVE/h-a" -H 'Content-Type: application/json' \
  --data-binary @"$CREDS" "$BASE/api/boards/$R3/trello-files/transfer" > "$OUT/retour-passe.code") &
BOUCLE_PID=$!
end=$((SECONDS + 120))
until [ "$(faits "$R3")" -ge 1 ]; do [ "$SECONDS" -lt "$end" ] || die "aucune copie"; sleep 0.5; done
"${GOENV[@]}" bash -c "$RETOUR" > "$OUT/logs/retour.log" 2>&1 && ok "commande de retour jouée, une passe en cours chez import" || ko "commande de retour en échec"
tr="$(now)"
routee "après le retour de T2"
until appel GET /api/boards/999999/trello-files && [ "$CODE $SERVI" = "404 symfony" ]; do
  awk -v e="$(elapsed "$tr")" 'BEGIN{exit !(e < 30)}' || die "retour non relu en 30 s"
  sleep 0.1
done
log "retour : servi par Symfony $(elapsed "$tr") s après la commande"
amont_env IMPORT_T2_UPSTREAM api:80
# Consigne : aucun geste sur ce tableau pendant 2 minutes.
wait "$BOUCLE_PID"
BOUCLE_PID=""
expect "la passe commencée chez import-service aboutit à travers la gateway" "$(cat "$OUT/retour-passe.code")" 200
log "passe commencée : $(jq -r '.transferred | length' "$PRIVE/vol") fichiers copiés"
reste="$(awk -v e="$(elapsed "$tr")" 'BEGIN{r = 120 - e; printf "%d", (r > 0) ? r + 1 : 0}')"
log "consigne : attente de $reste s"
sleep "$reste"
jeton login
boucle "$R3" && ok "reprise sur Symfony terminée" || ko "reprise : $CODE"
expect "reprise servie par Symfony" "$SERVI" symfony
expect "en attente, copiés, en échec, total" "$(etat "$R3")" "200 0 10 0 10"
expect "consigne tenue : aucun doublon (pièces pour 10 fichiers)" "$(pj "$R3")" 10
routes "après le retour, gateway routée" symfony
sonde "après le retour de T2"
rm -f "$D_IMPORT_DIR/i2-T0.txt"
gs go-import-t2.sh REH_AJOUT=" INFO neutre" REH_AJOUT_DE=attachment REH_SUITE=" ERROR simulee" REH_SUITE_SI="$D_IMPORT_DIR/i2-T0.txt"
expect "rouge après la commutation, code" "$RC" 1
dit "rouge injecté vu" "ROUGE : erreurs dans le journal de attachment"
dit "retour automatique" "T2 d'import de nouveau servie par Symfony."
dit "retour automatique : consigne" "ne pas recharger le tableau"
expect "retour automatique : amont T2" "$(amont IMPORT_T2_UPSTREAM)" api:80
routee "après le retour automatique"
sonde "après le retour automatique"
routes "après le retour automatique" symfony
gs go-import-t2.sh
expect "reprise : seconde bascule, code" "$RC" 0
amont_env IMPORT_T2_UPSTREAM import:8080
routes "seconde bascule" import
jeton login
essai_ecran deux

# ------------------------------------------------------------------ GW4 : délais, tailles, mémoire
etape GW4 "transfert long, 100 Mio, 20 Mio, 429 et 422 à travers web, gateway, import"
jeton login
export_de long 1 1 treslent 2097152
importe long
L="$B"
docker pause "$(cid attachment)" > /dev/null || die "gel d'attachment"
t="$(now)"
(curl -s -m 200 -D "$PRIVE/long-entetes" -o "$PRIVE/long" -w '%{http_code} %{time_total}' -X POST -H @"$PRIVE/h-a" \
  -H 'Content-Type: application/json' --data-binary @"$CREDS" "$BASE/api/boards/$L/trello-files/transfer" > "$OUT/long.res") &
BOUCLE_PID=$!
# Téléchargement d'environ 42 s, puis copie retenue jusqu'à 100 s (attachment a 60 s pour répondre).
sleep "$(awk -v e="$(elapsed "$t")" 'BEGIN{printf "%d", 100 - e}')"
docker unpause "$(cid attachment)" > /dev/null || die "dégel d'attachment"
wait "$BOUCLE_PID"
BOUCLE_PID=""
read -r code duree < "$OUT/long.res"
log "passe longue : réponse $code en $duree s"
expect "passe longue : statut, fichiers copiés, échecs" "$code $(jq -r '"\(.transferred | length) \(.errors | length)"' "$PRIVE/long")" "200 1 0"
awk -v d="$duree" 'BEGIN{exit !(d >= 95 && d <= 110)}' && ok "passe longue : $duree s, proche de 105 s" || ko "passe longue : $duree s hors de 95 à 110"
expect "passe longue : servie par import-service" "$(tr -d '\r' < "$PRIVE/long-entetes" | sed -nE 's/^[Xx]-[Tt]askora-[Bb]ackend: //p')" import
gw_dit "passe longue relayée par la gateway" " POST /api/boards/$L/trello-files/transfer 200 IMPORT_T2 [0-9]\{5,\}ms"
wait_healthy attachment
export_de gros-gw 1 1 gros 104857600
importe gros-gw
t="$(now)"
boucle "$B" && ok "fichier de 100 Mio transféré en $(elapsed "$t") s" || ko "100 Mio : $CODE"
expect "100 Mio : en attente, copiés, en échec, total" "$(etat "$B")" "200 0 1 0 1"
att="$(sql "SELECT a.id FROM taskora.attachment a JOIN taskora.card c ON c.id = a.card_id WHERE c.board_id = $B")"
t="$(now)"
appel GET "/api/attachments/$att/content"
expect "100 Mio relu par la gateway : statut" "$CODE" 200
cmp -s "$CORPS" "$d/gros.bin" && ok "100 Mio relu à l'identique en $(elapsed "$t") s" || ko "100 Mio relu différent"
PIDS=()
for i in 1 2 3 4; do
  (curl -s -m 200 -o "$PRIVE/dl-$i" -H @"$PRIVE/h-a" "$BASE/api/attachments/$att/content") &
  PIDS+=($!)
done
wait "${PIDS[@]}"
for i in 1 2 3 4; do cmp -s "$PRIVE/dl-$i" "$d/gros.bin" && ok "téléchargement simultané $i entier" || ko "téléchargement $i incomplet"; done
rm -f "$PRIVE"/dl-?
jq -nc '{name:"gros-export", lists:[{id:"l1",name:"Liste"}], cards:[range(3900) as $i | {id:"c\($i)", idList:"l1", idShort:($i+1), name:"Carte \($i)", desc:("abcde" * 1000)}]}' > "$OUT/exports/vingt.json" || die "export de 20 Mio"
t="$(now)"
importe vingt
ok "import de 20 Mio par la gateway en $(elapsed "$t") s ($(wc -c < "$OUT/exports/vingt.json") octets)"
export_de quota 1 1 quota 15
importe quota
passe "$B"
expect "429 de Trello (Retry-After 30) : statut et retryAfter" "$CODE $SERVI $(jq -r .retryAfter "$CORPS")" "200 import 30"
export_de refus 1 1 petit 15
importe refus
REF="$B"
(umask 077; jq -nc --arg k "$(openssl rand -hex 16)" --arg t "$TT" '{key:$k,token:$t}' > "$PRIVE/creds-refus")
appel POST "/api/boards/$REF/trello-files/transfer" -H 'Content-Type: application/json' --data-binary @"$PRIVE/creds-refus"
expect "jeton refusé par Trello : statut" "$CODE $SERVI" "422 import"
direct "$PRIVE/direct" POST "/api/boards/$REF/trello-files/transfer" "$(cat "$PRIVE/creds-refus")"
tr -d '\r' < "$PRIVE/entetes" > "$PRIVE/e-gw"
sed '1,/^$/d' "$PRIVE/direct" > "$PRIVE/direct-corps"
expect "422 : statut et corps identiques sans web ni gateway" "$(resume "$PRIVE/e-gw" "$CORPS")" "$(resume "$PRIVE/direct" "$PRIVE/direct-corps")"
log "422 : $(cat "$CORPS")"
kill "${RELEVE_PIDS[@]}" 2> /dev/null
wait "${RELEVE_PIDS[@]}" 2> /dev/null
RELEVE_PIDS=()
e="$(docker inspect -f '{{.RestartCount}} {{.State.OOMKilled}} {{.State.ExitCode}} {{.State.Running}}' "$(cid gateway)")" || e=""
# 409 Mio : 80 % de mem_limit (SC-GW-022), sur la mémoire anonyme ; memory.peak jugé à part, même seuil.
if m="$(juger_memoire gateway 409 "$OUT/logs/gateway-memoire.txt" "$CG_GW" "$e")"; then ok "$m"; else ko "$m"; fi
pic="$(cat "$CG_GW/memory.peak" 2> /dev/null || echo illisible)"
case "$pic" in
  '' | *[!0-9]*) ko "memory.peak de la gateway illisible" ;;
  *) [ "$pic" -le $((409 * 1048576)) ] && ok "memory.peak de la gateway $((pic / 1048576)) Mio (au plus 409)" || ko "memory.peak de la gateway $((pic / 1048576)) Mio" ;;
esac

# ------------------------------------------------------------------ GW5 : contrôles, retour et remise de la gateway
etape GW5 "check-gateway, retour-gateway avec T2 basculée, remise de la gateway"
a="$(show)"
i="$(ids_pile)"
sonde "T2 basculée"
expect "sonde sans effet : amonts" "$(show)" "$a"
expect "sonde sans effet : conteneurs" "$(ids_pile)" "$i"
# Danger à connaître : « chaud » et « essai » comparent les amonts à ceux d'avant la bascule de la gateway.
gs_args chaud
gs check-gateway.sh RETOUR_AUTO=0
expect "check-gateway.sh chaud après T2, code (rouge attendu)" "$RC" 1
dit "rouge à cause du seul amont changé depuis" "un autre amont a changé depuis la bascule"
expect "seule ligne ROUGE" "$(grep -c '^ROUGE' "$G")" 1
dit "retour seulement annoncé ici (RETOUR_AUTO=0)" "Retour arrière : bash"
routee "après ce contrôle"
gs retour-gateway.sh
expect "retour-gateway.sh, code" "$RC" 0
amont_env API_GATEWAY_UPSTREAM legacy
expect "gateway non routée" "$(amont API_GATEWAY_UPSTREAM)" legacy
expect "T2 inchangée par le retour de la gateway" "$(amont IMPORT_T2_UPSTREAM)" import:8080
routes "gateway retirée, T2 basculée" import
jeton login
export_de sans-gw 2 3 petit 15
importe sans-gw
boucle "$B" && expect "gateway retirée : transfert par import-service" "$SERVI" import || ko "transfert sans gateway : $CODE"
gs go-gateway.sh "${GWENV[@]}" DRY=1
expect "remise sans la ligne import-T2 au registre, code" "$RC" 1
dit "remise bloquée par la seule preuve import-T2" "tranche non conforme : import-T2"
expect "seule tranche refusée" "$(grep -c '^tranche non conforme' "$G")" 1
# Le geste réel : PR qui ajoute la ligne (T0 de la bascule en cours), puis mise à jour du dossier des scripts.
echo "CONFORME import-T2 T0=$(cat "$D_IMPORT_DIR/i2-T0.txt") repetition" >> "$REGISTRE"
gs go-gateway.sh "${GWENV[@]}" DRY=1
expect "remise, DRY avec la ligne, code" "$RC" 0
dit "15 preuves" "tranches : 15 preuves de conformité"
gs go-gateway.sh "${GWENV[@]}"
expect "remise de la gateway, code" "$RC" 0
dit "gateway de nouveau basculée" "GATEWAY BASCULEE, contrôles à chaud verts"
amont_env API_GATEWAY_UPSTREAM gateway:8080
routee "après la remise"
expect "T2 toujours sur import-service" "$(amont IMPORT_T2_UPSTREAM)" import:8080
routes "gateway remise, T2 basculée" import
sonde "gateway remise"

# ------------------------------------------------------------------ GW6 : 503 et 422 transmis tels quels
etape GW6 "503 réel d'import-service, puis 503 avec Retry-After et 422 d'un bouchon"
jeton login
export_de occupe-a 1 1 petit 15
export_de occupe-b 1 1 petit 15
# board gelé : le premier import garde la place unique, le second reçoit le 503 après 20 s.
docker pause "$(cid board)" > /dev/null || die "gel de board"
(curl -s -m 120 -o /dev/null -w '%{http_code}' -H @"$PRIVE/h-a" -F "file=@$OUT/exports/occupe-a.json;type=application/json" \
  "$BASE/api/import/trello" > "$OUT/occupe-a.code") &
BOUCLE_PID=$!
sleep 2
appel POST /api/import/trello -F "file=@$OUT/exports/occupe-b.json;type=application/json"
docker unpause "$(cid board)" > /dev/null || die "dégel de board"
wait "$BOUCLE_PID"
BOUCLE_PID=""
expect "503 « import en cours » par web et gateway : statut" "$CODE $SERVI" "503 import"
expect "503 : corps d'import-service" "$(jq -r .error "$CORPS")" "Un autre import est en cours. Réessayez dans une minute."
expect "503 : aucun Retry-After (import-service n'en pose pas)" "$(grep -ci '^retry-after:' "$PRIVE/entetes")" 0
expect "le premier import aboutit" "$(cat "$OUT/occupe-a.code")" 201
wait_healthy board
# Retry-After n'existe sur aucune réponse d'import-service : un bouchon à son nom l'émet, sur les routes de T2.
cat > "$d/bouchon.conf" << 'EOF'
events {}
http {
  server {
    listen 8080;
    default_type application/json;
    location ~ /transfer$ { add_header Retry-After 17 always; return 503 '{"error":"bouchon 503"}'; }
    location ~ /retry$ { return 422 '{"error":"bouchon 422"}'; }
    location / { return 200 '{}'; }
  }
}
EOF
chmod 644 "$d/bouchon.conf"
dc stop import > "$OUT/logs/stop-import.log" 2>&1 || die "arrêt d'import"
docker run -d --name "$P-bouchon" --network "${P}_backend" --network-alias import -v "$d:/reh:ro" \
  --entrypoint nginx "$P-web" -c /reh/bouchon.conf -g 'daemon off;' > /dev/null || die "bouchon"
end=$((SECONDS + 180))
until appel POST /api/boards/999999/trello-files/retry && [ "$CODE $(jq -r .error "$CORPS" 2> /dev/null)" = "422 bouchon 422" ]; do
  [ "$SECONDS" -lt "$end" ] || die "le bouchon n'est pas atteint : $CODE"
  sleep 2
done
for r in transfer:503 retry:422; do
  route=${r%:*}
  appel POST "/api/boards/999999/trello-files/$route" -H 'Content-Type: application/json' --data '{}'
  expect "bouchon $route : statut" "$CODE" "${r#*:}"
  tr -d '\r' < "$PRIVE/entetes" > "$PRIVE/e-gw"
  direct "$PRIVE/direct" POST "/api/boards/999999/trello-files/$route" '{}'
  sed '1,/^$/d' "$PRIVE/direct" > "$PRIVE/direct-corps"
  vu="$(resume "$PRIVE/e-gw" "$CORPS")"
  log "bouchon $route : $vu"
  expect "bouchon $route : statut, Retry-After et corps tels quels" "$vu" "$(resume "$PRIVE/direct" "$PRIVE/direct-corps")"
done
docker rm -f "$P-bouchon" > /dev/null || die "retrait du bouchon"
dc up -d --no-build --no-deps import > "$OUT/logs/start-import.log" 2>&1 || die "redémarrage d'import"
wait_healthy import

# ------------------------------------------------------------------ journaux
etape JOURNAUX "aucun secret, jeton ni nom de fichier"
dc logs --no-color web api board identity notification attachment import gateway > "$PRIVE/services.log" 2>&1 || ko "journaux illisibles"
expect "secrets, clé et jeton Trello" "$(grep -cFf "$PRIVE/secrets" "$PRIVE/services.log")" 0
expect "jetons" "$(grep -cE 'eyJ[A-Za-z0-9_-]{10,}\.eyJ' "$PRIVE/services.log")" 0
expect "noms de fichiers chez import, attachment et gateway" "$(grep -E '^(import|attachment|gateway)-1 ' "$PRIVE/services.log" | grep -cE '(petit|lent|treslent|retard|quota|gros)-[0-9]+\.bin')" 0
