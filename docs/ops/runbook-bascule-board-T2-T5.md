# Runbook d'exploitation : bascules T2, T3, T4 et T5 de board-service, pile locale `taskora`

> **23/12/2026** : les images `taskora-*:avant-*` citées dans ce document ont été supprimées à la demande de l'utilisateur. Aucun retour d'image n'est possible avec elles ; le retour par `taskora-upstream` reste valable. Étiqueter l'image en service avant tout redéploiement.

Auteur : Manuel-ops, 16/12/2026. Statut : **rien n'est lancé**. Chaque go ci-dessous ne s'exécute qu'avec le « go » de l'utilisateur donné **au moment de le lancer** ; les relevés de production (même en lecture) font partie du go.

Ce document **remplace, pour l'exécution**, [runbook-bascule-board-T2-T4.md](runbook-bascule-board-T2-T4.md) (10/12, conservé pour l'historique et pour ses explications) et reprend le plan [N2](plan-deploiement-2026-12-N2-api-T2.md). Conventions inchangées : principes et interdits (T2–T4 §1), seuil de coupure **0 × 5xx et ≤ 5 sondes sans réponse par route** (§2.4), seuils d'alerte (§2.10), preuves d'amont (§2.7), alignement de `.env` (§2.8). Les fonctions de session sont maintenant des fichiers : [scripts/session.sh](scripts/session.sh), [scripts/precontrole.sh](scripts/precontrole.sh), [scripts/check-t2.sh](scripts/check-t2.sh), [scripts/recette.sh](scripts/recette.sh) (`jeton_recette`, G-R sans saisie via le trousseau), [scripts/recette-prepare.sh](scripts/recette-prepare.sh) et [scripts/recette-nettoie.sh](scripts/recette-nettoie.sh) (copie adaptée de `check-n2.sh`, étiquettes `pc|t2|t3|t4|t5`). **La liste ordonnée des go est dans [go-list.md](go-list.md).**

## 0. État constaté le 16/12/2026 (lecture seule, `docker ps` et `docker inspect` de métadonnées, `git`)

| Élément | Constat | Conséquence |
|---|---|---|
| Checkout de production | détaché sur `a2b018a` (fusion PR #50) ; `origin/main` est `b6474b0` (PR #52 et #53 : `LegacyClock` d'attachment et de notification, non déployés) | board T2–T5, `api` T5 : aucune autre différence sur `backend/` ou `services/board-service` ; **ne pas déplacer le checkout** pour ces go |
| `board` | image `c01d47f39312`, recréée le 15/12 13:39:10 UTC depuis `a2b018a` (code T2–T5), `healthy`, 0 redémarrage | la **phase commune est faite de fait** ; ses contrôles n'ont pas été joués (§3) |
| `identity` | image `81ec77bcffd1` (15/12 13:38:56 UTC) | — |
| `web` | image `061160f72094` (15/12 06:45 UTC, depuis `e800cc2`) | connaît `TRASH_PURGE_OWNER` (T5 fusionné avant `e800cc2`) : **à constater par `show`** au pré-contrôle ; volume `taskora_web_upstreams` monté en écriture |
| `api` | image `cbe04895d6f2`, créée le 09/12 14:08 UTC, démarrée avec le démon le 15/12 05:28 UTC ; **montages : seulement `taskora_jwt_keys` et `taskora_uploads`** | **ne contient pas T5** : `da60f1d` (`/internal/storage/release`, `app:trash:purge-pass`, nouvelle boucle) n'est pas ancêtre de `8ec276d` ; le volume des interrupteurs n'est pas monté. Le déploiement d'`api` est un **go préalable de T5** (§7, T5-0) |
| `notification` | image `147b0718e9b0`, saine, **non routée**, VAPID vide | hors de ce runbook ; voir [plan notification](plan-deploiement-notification-T1.md) |
| `attachment` | ni conteneur, ni image, ni compte, ni schéma | hors de ce runbook ; voir [plan attachment](plan-deploiement-attachment-P3-T0-T1.md) |
| Démon / machine | démarrage de la machine le 15/12 **08:24 (EAT)**, démon le 15/12 **05:28:56 UTC** (témoin : `taskora-converter-1`) | **Q7 : aucun go avant le 16/12 05:29 UTC au plus tôt** (§1) |
| Disque | 90 à 92 Gio libres | — |
| Images à supprimer après observation | `taskora-identity:avant-fix-401` (`90fcf5c984a8`), `taskora-board:avant-fix-401` (`92c4286b314a`) | go de nettoyage (go-list). **`taskora-board:avant-fix-401` est aussi l'image d'avant PC (sans code T2–T4)** : à garder tant qu'un retour d'image est envisageable |

Amonts attendus par `show` (à constater, non relevés : `taskora-upstream show` est une commande sur la pile) : `IDENTITY_UPSTREAM=identity:8080`, `IDENTITY_WRITE_FREEZE=off`, `BOARD_T1_UPSTREAM=board:8080`, `BOARD_T2..T5_UPSTREAM=api:80`, `ATTACHMENT_T1..T4=api:80`, `NOTIFICATION_T1..T3=api:80`, et `TRASH_PURGE_OWNER=api` (clé migrée, déduite de `BOARD_T5_UPSTREAM`).

## 1. Pré-contrôle de stabilité et critère Q7 (avant **chaque** go)

`bash docs/ops/scripts/precontrole.sh` (lecture seule : `docker inspect` de métadonnées, `sysctl`, `df`, `curl` de santé). Variante `SHOW=1` : ajoute `taskora-upstream show` (commande sur la pile : fait partie du go). Critères :
1. **Q7, décidé par Paul : 24 h sans redémarrage du démon Docker** : âge de `StartedAt` de `taskora-converter-1` (jamais recréé par un go) **et** âge de `kern.boottime` ≥ 24 h. Le script sort en code 1 sinon. Au 16/12 à 04:07 UTC : 22 h : **rouge** ; vert à partir du 16/12 ~05:29 UTC si la machine ne redémarre pas.
2. 7 conteneurs en marche (`web board identity api database converter notification`), `restarts=0`, `healthy` partout où il y a un healthcheck ; `StartedAt` de `database` et `converter` inchangés depuis le dernier relevé ; santé publique 200.
3. Disque ≥ 5 Gio ; `show` conforme à l'état attendu de l'étape ; **aucune tranche en surveillance** (T0 → T+4 h), tous services confondus (D-NOTIF-9).
4. Verrou Docker partagé pris avant toute construction ou `verify` (`verrou <chemin du jour>` dans `session.sh` ; le chemin de session cité dans les ordres de travail peut avoir disparu).

### 1.1 Cause probable des redémarrages (Q7, relevé du 16/12 : `last reboot`, `log show`, `pmset`, journaux de Docker Desktop)

| Démarrage de la machine (EAT) | Démarrage du démon (UTC) | Constat |
|---|---|---|
| 07/12 10:39 | (avant la période suivie) | pas de `shutdown` enregistré par `last` |
| 08/12 07:31 | 08/12 04:34 | `log show` 07:29–07:34 : `previousStartupWasAPanicOrHardRestart … returning:1` (loginwindow) |
| 09/12 16:14 | — | pas de `shutdown` enregistré |
| 10/12 11:33 | 10/12 08:55 (journal de Docker Desktop) | même ligne `previousStartupWasAPanicOrHardRestart … returning:1` |
| 15/12 08:24 | 15/12 05:28:56 | `kernel` : démarrage normal visible ; pas de ligne de panique relevée dans la fenêtre lue |

**Conclusion (probable, non prouvée)** : ce ne sont **pas** des redémarrages de Docker seul mais des **redémarrages de la machine** (le démon repart avec la session), et pour les 08/12 et 10/12 macOS déclare que le démarrage précédent était **une panique noyau ou un arrêt brutal (« hard restart »)**, pas un arrêt propre : aucun `shutdown` n'est inscrit dans `last` pour ces démarrages. Aucun rapport de panique (`.panic`) n'a été trouvé dans `/Library/Logs/DiagnosticReports` ni dans le dossier `Retired` ; la cause exacte (batterie épuisée, arrêt forcé, panique sans rapport conservé) **n'est pas établie**. Contexte relevé : la machine est un portable **sur batterie** (84 % au relevé, 98 % le 08/12), en cycles veille/« DarkWake » toutes les ~15 min, réglée `sleep 1` / `hibernatemode 3` (la veille n'est empêchée que par des processus actifs) ; l'historique `softwareupdate` ne montre aucune mise à jour récente (dernière entrée 2023) : **pas de mise à jour automatique en cause**. Le journal de Docker Desktop du 15/12 14:26 UTC (relance de l'application) n'a pas redémarré le démon : les conteneurs ont gardé leur `StartedAt` du 05:28 UTC.
**Recommandations (à décider par l'utilisateur)** : machine **sur secteur** pendant les fenêtres, veille désactivée (`sudo pmset -a sleep 0` ou `caffeinate -s` pendant le go), vérifier la batterie ; après un nouveau redémarrage, relever immédiatement `log show --last 15m --predicate 'eventMessage CONTAINS[c] "shutdown cause"'` (non concluant a posteriori au-delà de quelques jours) et conserver le rapport `.panic` s'il existe. Tant que la cause n'est pas corrigée, le critère de 24 h reste le seul garde-fou ; **un redémarrage pendant la surveillance d'une tranche** est sans perte de données (volume `web_upstreams` persistant, bases sur volume) mais doit être suivi d'un `show` et d'un `check-t2.sh`.

## 2. Surveillance et conventions de ce runbook

- Dossier de session `D=~/taskora-backups/bascule-board-2026-12` (0700 ; **le dossier n'existe pas encore**, `session.sh` le crée). Copier `check-t2.sh` dans `$D` : `cp docs/ops/scripts/check-t2.sh "$D/check-t2.sh" && chmod 700 "$D/check-t2.sh"`.
- Rythme (D-T2T4-SURV, D-SURV-PC, étendu à T5 et à `api`) : `check-t2.sh <étiquette> <T0>` à **T0+15 min, T+1 h et T+4 h** ; la tranche suivante peut partir dès que les deux derniers sont conformes. Aucune annonce. Aucune autre recréation ni commutation pendant une surveillance.
- Chaque `check-t2.sh` lance `verify=check` (second JVM de 768 Mio, quelques secondes) : sous verrou Docker.
- Seuls des nombres sont écrits ; jamais de valeur de variable, de jeton, de contenu.
- **Alignement de `.env`** après chaque commutation (G-ENV) : action de l'utilisateur (ou accord de Manuel, sans afficher le fichier, copie `0600` dans `$D` avant) ; sans effet sur les conteneurs en marche.

Format de chaque go ci-dessous : **Prérequis, Commande exacte, Réussite, Arrêt, Retour arrière, Durée**.

## 3. GO-PC : contrôles de la phase commune (rétrospectifs, lecture seule)

La recréation de `board` du 15/12 (13:39 UTC, image `c01d47f39312`, code T2–T5) a été faite **sous T1 sur board**, avec de brefs 502 acceptés par l'utilisateur ([compte rendu](../reviews/2026-12-15-identity-board-deploiement.md) : 0 ERROR, 0 5xx, `verify` code 0, V1–V8 = 0). Les contrôles de D-SURV-PC (T0+15 min, T+1 h, T+4 h) n'ont pas été joués à leurs échéances ; **ils ne peuvent plus l'être**. Proposition : **un seul contrôle**, maintenant, sur la fenêtre complète depuis T0 (13:39:30 UTC) : il couvre au moins ce que les trois contrôles auraient vu (5xx, ERROR, outbox, `verify`), avec une durée d'observation bien supérieure à 4 h. **Dérogation à D-SURV-PC à consigner par Paul** (ni l'utilisateur ni Paul ne l'ont encore décidée).

- **Prérequis** : pré-contrôle vert (Q7) ; aucune tranche en surveillance ; baseline de T1 présente (`~/taskora-backups/identity-cutover-2026-12-04/verify-t1/baseline.json`, utilisée le 15/12 par `check-n2.sh`).
- **Commande exacte**
```
cd /Users/macos/Sites/TrelloScoplan && source docs/ops/scripts/session.sh
SHOW=1 bash docs/ops/scripts/precontrole.sh
cp docs/ops/scripts/check-t2.sh "$D/check-t2.sh" && chmod 700 "$D/check-t2.sh"
"$D/check-t2.sh" pc 2026-12-15T13:39:30Z        # sous verrou Docker
git rev-parse --short HEAD; git status --short | wc -l      # a2b018a ; 0
amonts; outbox
```
- **Réussite** : `show` conforme (§0) ; 0 × 5xx de `web` depuis T0 (hors le 502 connu de la recréation, avant 13:39:30) ; `ERROR` = 0 sur `board`, `identity`, `notification` ; outbox `FAILED=0`, `PENDING=0` (les `HELD` sont normaux) ; `verify=check` code 0, V1–V8 = 0, `verify.regressed=0` ; 7 conteneurs `restarts=0` ; secrets alignés entre `api` et `board` (empreinte courte, jamais la valeur : T2–T4 §3.2 PC.5 (e) 4).
- **Arrêt** : un 5xx, un `ERROR`, `FAILED` ≥ 1, `verify` ≠ 0 : aucune bascule ; analyse (BackAli) ; l'image d'avant est `taskora-board:avant-fix-401` (T2–T4 PC.6).
- **Retour arrière** : sans objet (lecture seule). **Durée** : 2 à 4 min (dont `verify` ≈ 4 s en répétition, base réelle non mesurée).

## 4. GO-T2 : listes, cartes, archives, corbeille, historique

Routes : T2–T4 §4. Changement visible : heures d'échéance (E31, 1 h d'écart possible, rétabli par un retour arrière).
Étapes, chacune avec son go (un même « go T2 » de l'utilisateur peut couvrir 1 à 6 si la fenêtre est unique ; **2 reste soumis à un accord au moment de la lancer**) :

| # | Étape | Commande exacte | Durée |
|---|---|---|---|
| 1 | Pré-contrôle | `SHOW=1 bash docs/ops/scripts/precontrole.sh` | 1 min |
| 2 | Mesure `board-facts.sql` n° 2 (P7, Q1) si retenue | commande en tête de `docs/architecture/board-facts.sql`, session `READ ONLY` | ≈ 1 s |
| 3 | Dump | `dump avant-t2` | ≈ 10 s (6 Mo le 15/12) |
| 4 | Relevé | `ids > "$D/t2-ids-avant.txt"; amonts > "$D/t2-amonts-avant.txt"; outbox` | 10 s |
| 5 | Baseline (V3, V4, V5, V7, V8 = 0 exigés) | `verify_baseline t2` | ≈ 5 s |
| 6 | **Bascule** | voir ci-dessous | 0,3 à 0,5 s |
| 7 | Contrôles à chaud, T0+1 min | voir ci-dessous | 5 min |
| 8 | Surveillance | `"$D/check-t2.sh" t2 <T0>` à T0+15 min, T+1 h, T+4 h | 3 × 2 min |

- **Commande de bascule**
```
sonde_start t2 /api/boards /api/boards/0/cards /api/me /api/health
amonts | grep -c '^BOARD_T1_UPSTREAM=board:8080$'           # garde : 1
date -u +%Y-%m-%dT%H:%M:%SZ                                   # T0 : à noter
time docker compose exec -T web taskora-upstream set BOARD_T2_UPSTREAM=board:8080
amonts                                                        # T2=board:8080, T3..T5=api:80
```
- **Contrôles à chaud** : `ids | diff "$D/t2-ids-avant.txt" -` (aucune différence) ; `claim` (`upstream=…:8080/404`) ; preuve d'amont T2 (T2–T4 §2.7 : `GET /api/cards/{id}` d'une carte de recette, `dueDate` en `+00:00`) **sur un compte et un tableau de recette fournis par l'utilisateur (G-R)**, jeton jamais affiché ; `verify_check t2` : code 0 et **V1 = V2 = 0** ; `outbox` : `PENDING` → 0 en ≤ 60 s, `FAILED=0` ; `logs --since T0` : 0 `ERROR` sur board, identity, api ; 5xx de `web` depuis T0 = 0 ; après 15 min : `sonde_stop; sonde_bilan t2`.
- **Réussite** : tous les points ci-dessus ; sondes **0 × 5xx et ≤ 5 sans réponse par route** (mesuré en répétition : `set` 0,37 à 0,52 s, 0 × 5xx). `check-t2.sh t2` conforme à T+1 h **et** T+4 h.
- **Arrêt** : un 5xx servi par board, V1 ou V2 > 0 (en exploitation le critère est strict : D-U9-a-2 ne vaut que pour la répétition), `FAILED` ≥ 1, `PENDING` > 60 s, un `ERROR`, un redémarrage de conteneur ou du démon : retour arrière **proposé tout de suite**, lancé avec le go de l'utilisateur (G-RB, éventuellement donné à l'avance pour la seule commutation inverse).
- **Retour arrière**
```
docker compose exec -T web taskora-upstream set BOARD_T2_UPSTREAM=api:80
amonts; ids | diff "$D/t2-ids-avant.txt" -; attente_outbox 300; verify_check t2     # V1, V2 = 0
```
  Aucun conteneur touché ; `.env` réaligné (`BOARD_T2_UPSTREAM=api:80`) ; durée ≈ 2 min (outbox).
- **Alignement `.env` (G-ENV-T2)** après la bascule : `BOARD_T2_UPSTREAM=board:8080`.

## 5. GO-T3 : étiquettes, champs personnalisés, checklists

Prérequis : T2 basculée, `check-t2.sh t2` conforme à T+1 h et T+4 h ; **D-T3-1 à D-T3-5 confirmés** (défauts b, b, a, b, a ; T2–T4 §9, non consignés dans `decisions.md` : à faire consigner par Paul) ; pré-contrôle vert. Mêmes étapes 1, 3, 4, 5, 7, 8 qu'en §4 avec l'étiquette `t3` (`dump avant-t3`, `verify_baseline t3`, V6 relevé).
- **Commande de bascule**
```
sonde_start t3 /api/boards /api/boards/0/cards /api/boards/0/labels /api/me /api/health
amonts | grep -c '^BOARD_T2_UPSTREAM=board:8080$'           # garde : 1
date -u +%Y-%m-%dT%H:%M:%SZ
time docker compose exec -T web taskora-upstream set BOARD_T3_UPSTREAM=board:8080
amonts
```
- **Contrôles à chaud** : `ids | diff`, `claim`, preuve d'amont (`POST …/labels` avec `color` de 21 caractères : **400 `Couleur invalide.`**, Symfony répondrait 500), `verify_check t3` : code 0, **V6 sans hausse**, V1 = V2 = 0 ; `outbox` **inchangée** (T3 n'écrit aucun message).
- **Réussite** : sondes 0 × 5xx, ≤ 5 sans réponse (mesuré : `set` 0,35 à 0,46 s) ; contrôles de T+1 h et T+4 h conformes. **Arrêt** : comme T2 (+ V6 en hausse).
- **Retour arrière** : `set BOARD_T3_UPSTREAM=api:80` ; `amonts; ids | diff; verify_check t3` ; aucune outbox à vider ; constat E25 (doublons de position après retour : l'ordre `position, id` reste stable). **Durée** : bascule 0,5 s ; retour 1 min ; surveillance 4 h. `.env` : `BOARD_T3_UPSTREAM` (G-ENV-T3).

## 6. GO-T4 : commentaires, mentions, fichiers de commentaire (variante B de G-T4-SQL)

Prérequis : T2 et T3 basculées et conformes (T+1 h et T+4 h de T3) ; **Q11** (D-T4-1 à D-T4-6, D-F-T4-1, défauts a) confirmée ; pré-contrôle vert. Image `api` du 09/12 : contient `/internal/storage/inspect` (livrée le 09/12, à recontrôler ci-dessous).

**Go T4-a : prérequis du stockage** (lecture ; à faire la veille ou le matin)
```
docker compose exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -X POST -H "Content-Type: application/json" -d "{\"keys\":[\"sonde.png\"]}" http://127.0.0.1:80/internal/storage/inspect'     # 401
docker compose exec -T api sh -c 'curl -s -w "\n%{http_code}\n" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY" -d "{\"keys\":[\"sonde.png\"]}" http://127.0.0.1:80/internal/storage/inspect'   # 200 {"objects":{"sonde.png":null}}
curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:8080/internal/storage/inspect                # 404 (jamais relayé)
for c in api board; do docker exec taskora-$c-1 sh -c 'printf %s "$INTERNAL_SECRET_BOARD_TO_SYMFONY" | sha256sum | cut -c1-8'; done   # deux lignes égales, ≠ e3b0c442
```
Réussite : 401, 200 `null`, 404, empreintes égales. **Un 500 = stockage S3 inaccessible ou droit `ListBucket` absent : ne pas basculer** (tout commentaire avec fichier répondrait 503). Retour arrière : sans objet. Durée : 1 min.

**Go T4-b : `GRANT` du droit `INSERT` sur `taskora.attachment`** (variante B, exercée le 14/12 : 0 × 5xx, 0,24 s)
```
dump avant-t4-grant
# relevé des droits avant (TABLE_, COLUMN_, SCHEMA_, USER_PRIVILEGES de board et identity) : T2–T4 §6.3 étape 1 -> $D/t4-droits-avant.txt
sonde_start t4droit /api/boards /api/me /api/health /api/boards/0/cards
dbq "GRANT INSERT ON taskora.attachment TO 'board'@'%'; FLUSH PRIVILEGES"
# relevé après -> $D/t4-droits-apres.txt ; diff : seule ligne en plus « taskora.attachment INSERT » (board)
sonde_stop; sonde_bilan t4droit
```
Réussite : le `diff` ne contient que cette ligne ; sondes 0 × 5xx ; 0 `ERROR` sur board et identity (1142/1044 = fenêtre de droits) ; `ids | diff` vide. Arrêt : toute autre ligne : stop. **Retour arrière** : le droit est **conservé** (D-T4-4 = a, sans effet tant que T4 est sur Symfony) ; le retirer = décision de l'utilisateur (`REVOKE INSERT … FROM 'board'@'%'`, jamais pendant un retour arrière). **Piège** : tout rejeu de `db-init` sans `-e BOARD_GRANT_COMMENT_FILES=on` retire ce droit (voir le plan attachment, qui rejoue `db-init`). Durée : 2 min.

**Go T4-c : bascule** : étapes 1, 3, 4, 5 de §4 (`dump avant-t4`, `verify_baseline t4`) puis
```
sonde_start t4 /api/boards /api/boards/0/cards /api/boards/0/labels /api/cards/0/comments /api/me /api/health
amonts | grep -cE '^BOARD_T(1|2|3)_UPSTREAM=board:8080$'     # garde : 3
date -u +%Y-%m-%dT%H:%M:%SZ
time docker compose exec -T web taskora-upstream set BOARD_T4_UPSTREAM=board:8080
amonts
```
- **Contrôles à chaud** : `ids | diff`, `claim` ; preuve d'amont `DELETE /api/comments/abc` → 404 `Ressource introuvable.` ; parcours de recette (G-R) dont **commentaire avec image collée (201, `attachments[0]`)** = preuve de bout en bout du droit et de l'inspection ; `verify_check t4` code 0 ; `outbox` : `card_comment` livrés ; `ERROR` = 0 (aucun 1142), aucun 503 sur `POST /api/cards/*/comments`, aucune erreur `/internal/storage/inspect` dans `api`.
- **Réussite** : sondes 0 × 5xx (mesuré : `set` 0,38 s) ; `check-t2.sh t4` conforme à T+1 h et T+4 h. **Arrêt** : comme T2, plus : un 1142, un 503 de commentaire, une erreur d'inspection.
- **Retour arrière** : `set BOARD_T4_UPSTREAM=api:80 ; amonts ; ids | diff ; attente_outbox 300 ; verify_check t4` ; droit conservé. **Durée** : bascule 0,4 s ; surveillance 4 h. `.env` : `BOARD_T4_UPSTREAM=board:8080` et, selon G-T4-ENV, `BOARD_GRANT_COMMENT_FILES=on` (recommandé : sinon tout `db-init` ultérieur retire le droit).

## 7. T5 : corbeille (suppressions définitives) et purge planifiée (D-T5-1 = b)

**Écart de procédure constaté.** La purge « une seule opération » (`set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board`) exige : (1) `web` avec `TRASH_PURGE_OWNER` (déjà : image du 15/12) ; (2) `board` avec l'interrupteur et le volume `web_upstreams` en lecture seule (déjà : `board` recréé le 15/12, montage constaté `/run/taskora-switches rw=false`) ; (3) **`api` avec `/internal/storage/release`, `app:trash:purge-pass`, la boucle à interrupteur et le volume monté : absents de l'image du 09/12 et du conteneur actuel.** Sans (3), la route T5 enverrait à board des suppressions dont les messages `StorageKeysReleased` seraient refusés par Symfony (404, `FAILED`), et la purge de Symfony ne se couperait pas. **Le déploiement d'`api` (T5-0) est donc un go préalable obligatoire.**
**Porte P4-T5** (répétition RB0–RB9 de T5, SC-TRASH-012 bascule et retour de la purge) : jouée le 23/12 avec les images de `a2b018a` ([compte rendu](../reviews/2026-12-23-board-t5-rehearsal.md) ; script [rehearsal-board-t5.sh](scripts/rehearsal-board-t5.sh)). Une première répétition, depuis `910f58c`, est consignée au [16/12](../reviews/2026-12-17-repetition-t5.md). **À prononcer par Paul avant T5-1.**

### 7.1 GO-T5-0 : déploiement de l'image `api` avec T5
- **Prérequis** : T4 basculée et conforme (T+4 h) ; pré-contrôle vert ; aucune tranche en surveillance ; checkout sur `a2b018a` (`git rev-parse --short HEAD`) ; disque ≥ 5 Gio ; accord pour un bref 502 sur les routes servies par Symfony (T5, notifications, pièces jointes, `/uploads`, push) pendant le redémarrage (durée **non mesurée** pour cette image ; précédent du 07/12 : 1 × 502 sur 9 sondes).
- **Étiquetage obligatoire de l'image en service, avant toute construction.** Les images `taskora-*:avant-*` ont été supprimées le 23/12 : sans ce tag, `docker compose build api` déplace `taskora-api:latest` et l'image en service perd son seul nom ; aucun retour d'image n'est alors assuré. La garde ci-dessous doit afficher `tag-ok` ; sinon **stop**, on ne construit pas.
- **Commande exacte**
```
source docs/ops/scripts/session.sh; verrou <chemin du jour>
docker tag "$(docker inspect taskora-api-1 --format '{{.Image}}')" taskora-api:avant-t5          # Id commence par sha256:cbe04895d6f2
[ "$(docker image inspect taskora-api:avant-t5 --format '{{.Id}}')" = "$(docker inspect taskora-api-1 --format '{{.Image}}')" ] && echo tag-ok || echo "STOP : ne pas construire"
dump avant-t5-api; ids > "$D/t5api-ids-avant.txt"; amonts > "$D/t5api-amonts-avant.txt"
docker compose build api                                                                          # sans cache : ≈ 4 min en répétition ; réseau (apk, Composer) requis
docker compose --dry-run up -d --no-deps --no-build api                                           # UN SEUL conteneur : taskora-api-1 (lignes Recreate, Recreated, Starting, Started)
sonde_start t5api /api/boards /api/me /api/health /uploads/absent.pdf
docker compose up -d --no-deps --no-build api
n=0; until [ "$(docker inspect -f '{{.State.Health.Status}}' taskora-api-1)" = healthy ]; do n=$((n+2)); [ $n -gt 240 ] && break; sleep 2; done; echo "healthy après ~${n}s"
sonde_stop; sonde_bilan t5api; rmdir <chemin du verrou>
docker inspect taskora-api-1 --format '{{range .Mounts}}{{.Destination}} rw={{.RW}}{{"\n"}}{{end}}'   # /run/taskora-switches rw=false présent
amonts | grep '^TRASH_PURGE_OWNER=api$'
docker compose exec -T api php bin/console app:trash:purge-pass --status                          # Symfony actif, sans purger
docker compose exec -T api sh -c 'curl -s -o /dev/null -w "%{http_code}\n" -X POST -H "Content-Type: application/json" -d "{}" http://127.0.0.1:80/internal/storage/release'   # 401 sans secret
docker compose exec -T api sh -c 'curl -s -w "\n%{http_code}\n" -X POST -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY" -d "{\"eventId\":\"00000000-0000-4000-8000-000000000000\",\"keys\":[]}" http://127.0.0.1:80/internal/storage/release'   # 400 (liste vide hors bornes 1 à 5 000), confirmé en répétition ; aucune suppression
docker compose logs --no-color --since 5m api | grep -c 'trash-purge'                              # lignes d'interrupteur présentes
"$D/check-t2.sh" pc <T0> "$D/verify-t4"
```
- **Réussite** : une seule recréation (`ids | diff` : seule la ligne `api` change) ; `healthy` ; montage du volume en lecture seule ; `TRASH_PURGE_OWNER=api` ; `--status` : Symfony actif ; `release` : 401 puis 400 ; sondes : des 502 pendant 3 à 4 s sur les seules routes servies par Symfony (dont `DELETE /api/trash/*`, pièces jointes, `/uploads`, notifications), ≤ 5 sondes sans réponse par route, aucun 5xx sur les routes de board ni d'identity ; `trash-purge pass side=api outcome=executed` environ 5 min après la recréation (la purge de Symfony, inchangée dans ses effets : définitive) ; pas d'`Uncaught` ni de `CRITICAL` dans `api`, hors l'unique refus 400 du contrôle à liste vide (`BadRequestHttpException`, champ `keys`, journalisé par Symfony) ; journal d'`api` conservé avant tout retour d'image ; `check-t2.sh` conforme à T0+15 min, T+1 h, T+4 h. Le compte `ERROR api` de `check-t2.sh` inclut les refus métier 400/409 de Symfony (journalisés au niveau `ERROR`) : lire les lignes avant de conclure. Un `WARN` « interrupteur sauté (`switch-unreadable`) » = clé absente du fichier : **stop**, `show` d'abord.
- **Arrêt** : pas `healthy` en 240 s ; `ids | diff` montre un autre service ; montage absent ; `release` autre que 401/400.
- **Retour arrière** : `docker tag taskora-api:avant-t5 taskora-api:latest && docker compose up -d --no-deps --no-build api` puis attendre `healthy` et rejouer le contrôle (E/S nulles). L'ancienne boucle de purge (sans interrupteur) reprend : état identique à aujourd'hui. Répété le 23/12 : `healthy` en 8 s, 502 pendant 3 s sur les routes Symfony, `release` de nouveau 404.
- **Durée** : construction ≈ 4 min sans cache (répétition, sous verrou) ; recréation jusqu'à `healthy` 7 à 9 s, dont 3 à 4 s de 502 (machine chargée : à consigner) ; surveillance 4 h.

### 7.2 GO-T5-1 : route T5 et purge, une seule commande
- **Prérequis** : T5-0 conforme (T+4 h) ; P4-T5 confirmée par Paul ; T2 basculée (T5 en dépend) ; pré-contrôle vert. **Mesure préalable conseillée (go séparé, lecture seule)** : nombre d'éléments de la corbeille échus (F12 de `board-facts.sql`) : la première passe de board, 5 à 6 min après l'activation (tic d'une minute puis délai de 5 min), **supprime définitivement** ce qui est échu (même effet que la purge actuelle de Symfony ; irréversible hors dump).
- **Étiquetage** : T5-1 ne construit ni ne recrée rien ; `taskora-api:avant-t5` (T5-0) est conservée jusqu'à la fin de sa surveillance.
- **Commande exacte**
```
dump avant-t5; ids > "$D/t5-ids-avant.txt"; outbox; verify_baseline t5
sonde_start t5 /api/boards /api/boards/0/cards /api/boards/0/labels /api/cards/0/comments /api/me /api/health
amonts | grep -cE '^BOARD_T(1|2|3|4)_UPSTREAM=board:8080$'    # garde : 4
date -u +%Y-%m-%dT%H:%M:%SZ                                    # T0
time docker compose exec -T web taskora-upstream set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board
amonts                                                         # T5=board:8080 ET TRASH_PURGE_OWNER=board (l'une sans l'autre est refusée avant écriture)
```
- **Contrôles** : `ids | diff` vide ; `claim` ; dans les 60 s : `docker compose logs --since <T0> board | grep 'trash-purge switch'` → `side=board … active=yes`, et `api` → `active=no` ; `api … --status` : inactif ; preuve d'amont T5 (suppression définitive d'un élément de recette de la corbeille, G-R : 204 par board, outbox `StorageKeysReleased` livrée à `/internal/storage/release`, `PENDING` → 0 ; `api` ne journalise **pas** une libération réussie : la preuve est le message `DELIVERED` et l'absence de l'objet) ; **5 à 6 min après T0** : exactement **un** `trash-purge pass … outcome=executed` côté board et aucun côté api (SC-TRASH-012) ; `verify_check t5` code 0 ; `check-t2.sh t5 <T0>` à T0+15 min, T+1 h, T+4 h ; puis **une fenêtre de 6 h** (passe suivante) : toujours un seul exécutant.
- **Réussite** : sondes 0 × 5xx, ≤ 5 sans réponse ; `show` cohérent ; un seul exécutant par passe ; `FAILED=0`. **Arrêt** : deux exécutants dans une même fenêtre, `outcome=failed`, `FAILED` ≥ 1, un 5xx, V1/V2 > 0 (`verify` s'arrête à V8) : retour arrière.
- **Retour arrière (une commande, aucun conteneur touché)** : `set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api` ; `amonts` ; `attente_outbox 300` (messages `StorageKeysReleased` livrés à Symfony) ; `verify_check t5`. Option d'urgence : `TRASH_PURGE_OWNER=none` suspend les deux purges (accepté si la route est sur `api:80`). `.env` : réaligner **les deux clés ensemble** (G-ENV-T5), `TRASH_PURGE_ENABLED` et `BOARD_PURGE_ENABLED` restent `on`.
- Après le retour arrière, la première passe de Symfony a lieu 5 à 6 min après la réactivation ; elle purge les éléments échus.
- **Durée** : commande 0,4 à 0,6 s ; première passe +5 à 6 min ; surveillance 4 h (+ passe de 6 h à constater).

## 8. Retour arrière : règle LIFO

T5 → T4 → T3 → T2 → (T1 en dernier) ; image `api` : retour d'image seulement si T5 est revenue sur `api:80` ; image `board` : voir T2–T4 PC.6 (T1 d'abord sur `api:80`). Urgence, tout sauf T1, en un seul rechargement : `set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api BOARD_T4_UPSTREAM=api:80 BOARD_T3_UPSTREAM=api:80 BOARD_T2_UPSTREAM=api:80` (cohérence T5/purge imposée par l'outil). Jamais par `.env` puis `up -d web`.

## 9. Points ouverts et décisions proposées à Paul

1. **Dérogation à D-SURV-PC** : un contrôle unique rétrospectif à la place de T0+15 min/T+1 h/T+4 h (§3).
2. **P4-T5** : répétition du 23/12 consignée ([compte rendu](../reviews/2026-12-23-board-t5-rehearsal.md)) ; porte à prononcer par Paul avant T5-1.
3. **Déploiement d'`api` (T5-0)** : go préalable de T5, avec ses propres contrôles T+1 h et T+4 h.
4. **D-T3-1 à D-T3-5** : non consignées dans `decisions.md` (écart documentaire connu).
5. **Q7** : critère de 24 h appliqué par `precontrole.sh` ; cause des redémarrages : arrêts brutaux de la machine (§1.1), à traiter côté matériel (secteur, veille).
6. **Marqueurs encore non levés** : preuve d'amont de T2 côté Symfony (`GET /api/cards/abc`), métrique d'interblocages illisible (repli : comptage des `WARN` « Transaction abandonnée », présent dans `check-t2.sh`), durées d'exploitation (dump, `healthy`, build d'`api`) à consigner au go.
7. **Images** `avant-fix-401`, `avant-notif-t0`, `avant-n2`, `avant-bascule-identity` : suppression par go de nettoyage (go-list), pas avant la fin de la surveillance de la dernière tranche qui peut exiger un retour d'image.
