# Plan de déploiement d'attachment-service : P3-T0 (non routé), mesures M1–M12, puis bascule de T1

> **Surveillance (D-SURV-ESSAI, 23/12/2026)** : les échéances T+1 h, T+4 h et 48 h ci-dessous ne s'appliquent plus. Tranche conforme = contrôles à chaud verts, essai réel après la bascule, puis `check` complet vert. Sans essai, pas de tranche suivante.

Auteur : Manuel-ops, 16/12/2026. Statut : **plan, rien n'est lancé**. Modèle : [déploiement de notification T0](../reviews/2026-12-15-notification-t0-deploiement.md). Références : [ordre de travail T1](../specs/phase-4-attachment-workorder-t1.md) §1.3, §5, §8, SC-ATTACH-042/043 ; [attachment-migration.md](../architecture/attachment-migration.md) §4.4, §7, §8, §9 ; [runbook board T2–T5](runbook-bascule-board-T2-T5.md) (pré-contrôle Q7, conventions, seuil 0 × 5xx et ≤ 5 sondes sans réponse). **Liste des go : [go-list.md](go-list.md).**

Répétitions faites pour ce plan (piles jetables, sous verrou, supprimées) : [RB0–RB9 de T1 et signature MinIO](../reviews/2026-12-15-attachment-t1-rehearsal.md), [latence SC-ATTACH-043](../reviews/2026-12-15-attachment-t1-latency.md).

## 0. État constaté (lecture seule, 16/12/2026)

- Pile `taskora` : ni conteneur, ni image, ni volume `attachment_tmp`, ni schéma, ni compte `attachment` ; `show` doit afficher `ATTACHMENT_T1..T4_UPSTREAM=api:80` (clés ajoutées par le `web` du 15/12, à constater).
- Le service est **dans `origin/main`** : T0 (PR #31), T1 (PR #42) et le correctif d'heure ambiguë (PR #52, `b6474b0`). Le checkout de production est sur `a2b018a` (sans PR #52) : **déployer attachment depuis `b6474b0`** (checkout détaché, seul mouvement du checkout ; `git diff --stat a2b018a b6474b0` ne touche que `LegacyClock` d'attachment et de notification, leurs tests, deux workflows et des docs : aucun effet sur `api`, `board`, `identity`, `web`).
- `api` : image du 09/12, **sans** `/internal/storage/release` (T5 de board) : sans effet pour attachment T0/T1 (ni la purge ni le relâchement du stockage ne sont routés ici).
- `docker-compose.yml` : `attachment` dépend de `database`, `api` healthy, `db-init` et `jwt-public` (ignorés par `--no-deps`) ; mémoire 1 Gio ; non root 10003 ; aucun port publié ; `ATTACHMENT_ROUTING_MARKER=off`.
- **Constat M12** : le journal d'accès de `web` n'a de `$request_time` **que sur l'écoute interne 8088** (`log_format claim_internal`, `frontend/nginx.conf` l. 44 et 337). **La latence actuelle de `/uploads/` ne peut donc pas se lire dans un journal** : M12 se mesure par chronométrage `curl` (§5, M12) ; ajouter un champ au journal public est une modification de nginx (Manuel-infra), non faite ici.

## 1. Ce que l'utilisateur doit fournir, sans que personne le lise

Aucune valeur n'est lue ni affichée ; l'utilisateur les place dans le `.env` racine (copie `0600` préalable `env.bak`, comme le 15/12) et répond oui/non aux questions :

| Variable (nom seulement) | Rôle | Contrainte |
|---|---|---|
| `ATTACHMENT_DB_PASSWORD` | mot de passe du compte MariaDB `attachment` ; vide = `db-init` ne crée ni schéma ni compte | non vide, distinct des autres comptes |
| `ATTACHMENT_AWS_ACCESS_KEY_ID`, `ATTACHMENT_AWS_SECRET_ACCESS_KEY` | **clé de stockage distincte** de celle d'`api` (Q3, D-ATT-5) | droits `PutObject`, `GetObject`, `DeleteObject` sur le préfixe **et `s3:ListBucket` sur le bucket** (sans lui, un objet absent donne 403, donc 500 au lieu de 404 : SC-ATTACH-041) ; rien de plus |
| `INTERNAL_SECRET_BOARD_TO_ATTACHMENT` | secret board → attachment (T4) ; le service refuse de démarrer s'il est vide, trop court (< 32) ou réutilisé | ≥ 32 caractères, distinct de tous les autres secrets |
| `STORAGE_DRIVER`, `AWS_S3_BUCKET`, `AWS_S3_REGION`, `AWS_S3_ENDPOINT`, `AWS_S3_PREFIX`, `AWS_S3_PUBLIC_URL` | **déjà utilisés par `api`** : attachment les lit sous les mêmes noms (même bucket, même préfixe, même pilote : R-ATT2) | **Q1** : pilote `s3` ou `local` ? si `s3` : AWS ou compatible (`AWS_S3_ENDPOINT` renseigné) ? **Q2** : `AWS_S3_PUBLIC_URL` renseignée (oui/non) ? (302 présigné ou 301 public) |
| `COMPOSE_FILE` (pilote `s3`) | ajoute `docker-compose.attachment-s3.yml` : réseau `storage_egress`, **seule sortie Internet du service** ; oubliée, `storage-check` échoue (échec fermé) | `COMPOSE_FILE=docker-compose.yml:docker-compose.attachment-s3.yml` ; **ne change rien aux autres services** (la surcouche ne touche qu'`attachment`) ; à défaut de modifier `.env`, ajouter `-f docker-compose.yml -f docker-compose.attachment-s3.yml` à chaque commande ci-dessous |
| (pilote `local`) | `-f docker-compose.attachment-local.yml` : volume `uploads` monté et ACL de l'uid 10003 (`uploads-acl`) | **M11 d'abord**, car les ACL modifient les métadonnées du volume réel |

Réponses à donner : **Q1, Q2, Q3** ; D-ATT-4 (une seule migration en surveillance à la fois : voir D-NOTIF-9) et D-ATT-10 (M1–M12 par Manuel, accord à chaque mesure) déjà tranchées.

## 2. GO-A0 : déploiement non routé (P3-T0)

- **Prérequis** : pré-contrôle vert (Q7 24 h) ; aucune tranche en surveillance ; variables du §1 en place (l'utilisateur confirme « fait », sans afficher) ; `ATTACHMENT_DB_PASSWORD` non vide ; disque ≥ 5 Gio ; **si T4 de board est déjà basculée ou le droit `INSERT` accordé : `-e BOARD_GRANT_COMMENT_FILES=on` obligatoire sur `db-init`** (sinon le `REVOKE ALL` du script retire `INSERT` sur `taskora.attachment` à `board`, SC-COMMENT-022).
- **Commande exacte**
```
cd /Users/macos/Sites/TrelloScoplan && source docs/ops/scripts/session.sh
SHOW=1 bash docs/ops/scripts/precontrole.sh
dump avant-attachment-t0; ids > "$D/att-ids-avant.txt"; amonts > "$D/att-amonts-avant.txt"
dbq 'select concat(TABLE_SCHEMA,".",TABLE_NAME) from information_schema.TABLES where TABLE_SCHEMA="taskora" order by 1' | sha256sum > "$D/att-empreinte-taskora-avant.txt"
git fetch origin && git checkout --detach b6474b0
docker compose --profile attachment config -q && echo config-ok                       # aucune valeur affichée
verrou <chemin du jour>
docker compose --profile attachment build attachment jwt-public                      # + uploads-acl si pilote local
rmdir <chemin du verrou>
sonde_start a0 /api/boards /api/me /api/health /api/boards/0/cards
docker compose --profile attachment run --rm --no-deps -T -e BOARD_GRANT_COMMENT_FILES=<on|off> db-init     # on si le droit T4 existe
sonde_stop; sonde_bilan a0
docker compose --profile attachment up -d --no-deps jwt-public attachment            # jamais `up -d` sans nom, jamais api
n=0; until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-attachment-1)" = healthy ]; do n=$((n+2)); [ $n -gt 240 ] && break; sleep 2; done; echo "healthy après ~${n}s"
```
- **Contrôles** : `ids | diff "$D/att-ids-avant.txt" -` : **seules** les lignes `attachment` (nouvelle) et `jwt-public` changent ; `amonts` identique à l'avant (aucun `set`) ; empreinte de `taskora` inchangée (`… | sha256sum | diff - "$D/att-empreinte-taskora-avant.txt"`) ; droits du compte `attachment` conformes à attachment-migration.md §4.4 (TABLE/COLUMN/SCHEMA/USER_PRIVILEGES, nombres de lignes, aucun droit sur `taskora` hors liste) ; **droit `INSERT` de `board` sur `attachment` inchangé** (relevé avant/après de `board`) ; `docker inspect taskora-attachment-1` : uid 10003, système de fichiers en lecture seule, `cap_drop ALL`, `no-new-privileges`, 1 Gio, aucun port publié, réseaux attendus (`backend`, `converter`, `storage_egress` en pilote `s3`) ; 0 `ERROR` ; journaux sans clé, nom, signature, secret ; santé publique 200 ; sondes 0 × 5xx.
- **Effet sur le trafic** : `db-init` fait `REVOKE ALL` puis `GRANT` pour `identity` **et** `board` dans une session sans transaction : fenêtre de quelques ms sans droits (T2–T4 §0 point 4). Mesures : 14/12 (variante A) 1 × 500 par route servie par board aux sondes 10/s ; **précédent d'exploitation du 15/12** : `db-init` de la T0 de notification pendant T1 sur board, **0 × 5xx** relevé dans `web` ensuite. Seuil 0 × 5xx : **non garanti** ; l'utilisateur accepte le risque d'une erreur isolée (aucun utilisateur) ou demande une variante SQL à part (non exercée, non proposée ici).
- **Réussite** : tous les contrôles. **Arrêt** : tout autre service recréé ; schéma `taskora` modifié ; `attachment` non `healthy` en 240 s ; refus de démarrer (secret, clé) ; un 5xx persistant.
- **Retour arrière** : `docker compose --profile attachment stop attachment` (service neuf, non routé) ; `git checkout --detach a2b018a` ; le schéma et le compte `attachment` (objets neufs, sans lien avec les données) peuvent rester ; dump restauré **seulement** avec l'accord de l'utilisateur, jamais `down -v`. Si `INSERT` de `board` a disparu : `dbq "GRANT INSERT ON taskora.attachment TO 'board'@'%'; FLUSH PRIVILEGES"`.
- **Durée** : build 5 à 15 min (Maven + image, non mesuré en exploitation) ; `db-init` ≈ 1 s ; démarrage `healthy` < 1 min.

## 3. GO-A1 : `storage-check` contre le stockage réel

Écrit, relit et supprime **un objet de contrôle** dans le bucket réel (préfixe d'exploitation) : c'est une écriture réelle minimale, d'où un go séparé.
```
docker compose --profile attachment run --rm --no-deps -T attachment --attachment.storage-check; echo "exit=$?"
```
- **Réussite** : code 0, étapes écriture/lecture/suppression vertes ; le préfixe ne garde aucun objet de contrôle. **Arrêt** : tout code ≠ 0 : pas de T1 (clé sans `ListBucket`, `AWS_S3_ENDPOINT` incompatible, `storage_egress` absent). **Retour arrière** : aucun (l'objet est supprimé ; en cas d'échec au milieu, supprimer l'objet de contrôle par le nom affiché dans le journal, avec l'accord de l'utilisateur). **Durée** : 10 s. Forme exacte de la commande (`run … attachment --attachment.storage-check`) : exercée sur pile jetable ([compte rendu](../reviews/2026-12-15-attachment-t1-rehearsal.md)).

## 4. Mesures M1–M12 (go séparé pour chaque mesure ou lot expressément accordé, **lecture seule**)

Chaque mesure est lancée avec l'accord de l'utilisateur **au moment de la lancer** (D-ATT-10, comme U11). Session `READ ONLY`, sortie réduite à des nombres, recopiée dans le tableau « Résultats » d'attachment-migration.md (par Paul). Requêtes : attachment-migration.md §9.2 (M1, M3 à M10), jouées **à blanc** d'abord sur une base jetable avec les migrations Doctrine réelles (voir le compte rendu de répétition).

| Mesure | Commande | Bloquante |
|---|---|---|
| M1, M3 à M10 (SQL) | `dbq "SET SESSION TRANSACTION READ ONLY; …"` requête par requête (§9.2), sans afficher de nom de fichier ni de clé | M3, M6 : **oui** |
| M2 stockage | S3 : listage seul (`aws s3 ls --recursive --summarize`, **nombres seulement**, depuis un conteneur jetable `-e` de la clé d'`api` : le listage exige `ListBucket`, que la clé d'`api` n'a peut-être pas : alors via la clé distincte, Q3) ; local : `docker run --rm -v taskora_uploads:/u:ro alpine sh -c 'find /u -type f | wc -l'` | requise |
| M11 (pilote `local`) | `docker run --rm -v taskora_uploads:/u:ro alpine sh -c 'find /u -maxdepth 2 -type d -exec stat -c "%u:%g %a" {} + \| sort \| uniq -c'` | **oui si Q1 = local** |
| M12 | 200 requêtes `curl -s -o /dev/null -w '%{time_total}\n'` sur 200 clés d'**images** du jeu M10 (le lot est lu **par nombres seulement** : p50, p95 calculés, aucune clé écrite), via `http://127.0.0.1:8080/uploads/<clé>` (302 en pilote `s3` : on mesure le temps de la redirection, pas du transfert) ; **le journal public de `web` n'a pas de temps de requête** (§0) | **oui** (référence de SC-ATTACH-043) |
- **Réussite** : nombres consignés ; M3 `hors_motif` chiffré ; M6 = 0 (sinon décision de Paul : une clé partagée rend `downloadName` arbitraire, C-AF17). **Arrêt** : une requête qui n'est pas `READ ONLY`, ou qui afficherait un nom ou une clé. **Retour arrière** : sans objet. **Durée** : < 1 min par requête SQL ; M2 : dépend du volume (listage S3 : quelques secondes par millier d'objets) ; M12 : ≈ 1 min.

## 5. GO-A2 : bascule de T1 (`ATTACHMENT_T1_UPSTREAM`)

- **Prérequis** : GO-A0, GO-A1 conformes ; M1–M12 consignées, M3/M6/M11/M12 sans blocage ; **répétition RB0–RB9 de T1 réussie** ([compte rendu](../reviews/2026-12-15-attachment-t1-rehearsal.md)) et **latence conforme à D-T1-1 = b** (p95 attachment ≤ p95 Symfony + 20 ms, [compte rendu](../reviews/2026-12-15-attachment-t1-latency.md) : à reprendre **sur la pile réelle** en suivi) ; P4-T1 déclarée par Paul ; D-ATT-4 : aucune autre tranche en surveillance (T5 de board, notification) ; pré-contrôle vert. **Annonce T-24 h** : dispensée (aucun utilisateur ; décision à confirmer par Paul pour attachment : D-T2T4-SURV vise board).
- **Commande exacte**
```
dump avant-attachment-t1; ids > "$D/att1-ids-avant.txt"; amonts > "$D/att1-amonts-avant.txt"
docker compose --profile attachment run --rm --no-deps -T attachment --attachment.storage-check
docker compose --profile attachment run --rm --no-deps -T -v "$D/verify-att:/verify" attachment --attachment.verify=baseline --attachment.verify.baseline-file=/verify/baseline.json    # forme exacte : voir la répétition (mkdir -p -m 700 "$D/verify-att" avant, droit d'écriture pour l'uid 10003)
sonde_start a1 /api/boards /api/me /api/health /uploads/absent.pdf /api/attachments/0/content
amonts | grep -c '^ATTACHMENT_T1_UPSTREAM=api:80$'          # garde : 1
date -u +%Y-%m-%dT%H:%M:%SZ                                   # T0
time docker compose exec -T web taskora-upstream set ATTACHMENT_T1_UPSTREAM=attachment:8080
amonts
```
- **Contrôles à chaud (T0+1 min)** : `ids | diff` vide (`web` ni recréé ni redémarré) ; seule la clé `ATTACHMENT_T1_UPSTREAM` change dans `show` ; parcours de lecture sur un tableau de recette fourni par l'utilisateur (G-R : image de couverture, miniature, PDF, CSV, `?download=1`, image du texte riche) ; `--attachment.verify=check` code 0 ; journaux d'`attachment` : 0 `ERROR`, 0 clé, nom, signature en `INFO` ; 5xx de `web` depuis T0 = 0 ; 404 sur `/uploads/` non × 2 par rapport aux 24 h précédentes ; sondes `sonde_stop; sonde_bilan a1`.
- **Surveillance** : T+1 h et T+4 h (rythme D-T2T4-SURV transposé ; **à confirmer par Paul : attachments-migration §8.4 prévoyait 48 h**) : `verify=check`, 5xx, latence suivie (SC-ATTACH-043, p95 < 50 ms).
- **Réussite** : commutation ≤ 5 s ; sondes 0 × 5xx, ≤ 5 sans réponse par route ; `verify` 0. **Arrêt** : un 5xx servi par attachment ; objet référencé introuvable en pilote `local` (M11 : droits) ; p95 > Symfony + 20 ms (D-T1-1 = b : bloquant) ; `storage-check` ou `verify` ≠ 0.
- **Retour arrière** (aucun effet de données, SC-ATTACH-042) : `docker compose exec -T web taskora-upstream set ATTACHMENT_T1_UPSTREAM=api:80 ; amonts ; ids | diff` ; les téléchargements en cours finissent sur l'ancien amont. `.env` : `ATTACHMENT_T1_UPSTREAM` réaligné (G-ENV). **Durée** : commande < 1 s ; surveillance 4 h.

## 6. Répétitions faites (pile jetable, hors production)

Voir les comptes rendus ci-dessus : RB0–RB9 de T1 (SC-ATTACH-042) avec émulateur S3, latence SC-ATTACH-043, et contrôle de la **signature v4 des URL présignées contre MinIO** (l'émulateur de la CI, `adobe/s3mock`, **ne contrôle pas les signatures** : une signature fausse y passerait). Les résultats chiffrés et les écarts à reprendre en exploitation y figurent.

## 7. Décisions proposées à Paul

1. Déployer attachment depuis `b6474b0` (PR #52) et non `a2b018a`.
2. Surveillance de T1 d'attachment : T+1 h et T+4 h (au lieu de 48 h) ; annonce dispensée.
3. `db-init` : accepter la fenêtre sans droits de quelques ms pour `identity` et `board` (précédent du 15/12 : 0 × 5xx), avec `-e BOARD_GRANT_COMMENT_FILES=on` si le droit T4 existe.
4. M12 : chronométrage `curl` (le journal public n'a pas de temps de requête) ; ajout d'un champ au journal = demande à Manuel-infra.
5. Q1, Q2, Q3 et les cinq variables du §1 : réponses et fourniture par l'utilisateur.
