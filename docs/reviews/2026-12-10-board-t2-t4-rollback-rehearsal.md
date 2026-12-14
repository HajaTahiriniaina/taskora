# Répétition T2–T4 sur pile neuve `taskora-rehearsal` : ARRÊTÉE en RB2 (V1 > 0), décision U9-a attendue

- Date : 10/12/2026, environ 19 h 45 – 20 h 15 (heure de Paris). Exécution : Manuel.
- Commit répété : `8ec276d` (code en production : T2, T3, T4, N1, N2 + m1, `/internal/storage/inspect`). Contrôle D-T2-F1 : `git merge-base --is-ancestor ac469a7 8ec276d` = oui (code retour 0).
- Procédure : [board-migration.md](../architecture/board-migration.md) §5.2, §6, §7 ; [ordre de travail T2](../specs/phase-3-board-workorder-t2.md) §1.3 point 12, §6.2 point 5, §9.
- Ce compte rendu ne contient que des nombres et des statuts : aucun secret, jeton, mot de passe ni e-mail.

## 1. Verdict

| Tranche | Verdict |
|---|---|
| Mesure de la coupure N2 (≥ 5 commutations) | **TENU** : 10 commutations de `web` mesurées (9 séries), 0 × 5xx, 0 sonde sans réponse, sur chaque route |
| Recréation de `board` avec T1 dessus | **TENU** : 10,9 s de fenêtre, 0 × 5xx, 0 sonde sans réponse, `web` et identity inchangés |
| T2 RB0, RB1 | tenus |
| T2 **RB2** | **ÉCHEC (V1 = 2 > 0) : arrêt, remontée à l'utilisateur (U9-a)** |
| T2 RB3 → RB8 | **non joués** (arrêt demandé si V1 ou V2 > 0) |
| T3 RB2–RB8 | **non joué** |
| T4 RB2–RB8 | **non joué** ; seuls les prérequis de l'init SQL et de `/internal/storage/inspect` sont exercés (hors procédure, §6) |
| Retour LIFO et RB9 | faits ; 0 ressource `taskora-rehearsal` ; production inchangée |

**Constat central (RB2).** Après la bascule de T2 sous charge d'écriture concurrente, `verify=check` donne `V1.open_card_positions = 2` (référence : 0), `V2 = 0`, code de sortie 2. Les deux listes en cause sont **les deux listes de la charge**, avec respectivement 606 cartes ouvertes pour 595 positions distinctes et 615 pour 609 (doublons de positions de 0 à 9). Les expériences complémentaires du §4 indiquent que ces doublons viennent de la phase **Symfony sans verrou** de la charge (environ 9 s avant la commutation, 4 écrivains), et non de board-service ni de la commutation. C'est la décision U9-a qui reste à prendre ; je ne la préjuge pas.

**Suite (11/12/2026)** : analyse confirmée (charge, pas de défaut de T2) et répétition rejouée à 8 op/s : voir [compte rendu du 11/12](2026-12-11-board-t2-rehearsal-rb2-replay.md).

## 2. Environnement

| Élément | Valeur |
|---|---|
| Hôte | Apple Silicon, 8 CPU, 16 Go, Docker 29.9.3. Charge moyenne sur 1 min relevée à chaque commutation : 2,5 à 5,7 |
| Projet | `docker compose -p taskora-rehearsal --env-file <fichier de secrets hors dépôt, mode 600> -f docker-compose.yml --profile identity --profile board`, depuis un worktree détaché sur `8ec276d` (retiré en fin) |
| Ports (127.0.0.1, vérifiés libres) | web 38080, api 38081, base 33307 |
| Images | `api`, `web`, `identity`, `board` construites depuis `8ec276d` sous verrou (api 3 min 25 s, web 38 s, identity 1 min 33 s, board 15 s grâce au cache). Image `board` de départ construite depuis `fe15fd5` (8 s), pour que la recréation parte de l'image « de production » |
| Secrets | 9 valeurs `openssl rand -hex 32`, toutes distinctes ; fichier 600 hors dépôt, jamais affiché, supprimé. Aucun `.env` présent ni lu |
| Réglages | `IDENTITY_UPSTREAM=identity:8080`, `BOARD_ROUTING_MARKER=on`, `BOARD_GRANT_COMMENT_FILES=off` au départ, T1 à T5 sur `api:80` au départ |
| Démarrage | `api` (avec `database`), puis `web`, puis `db-init`, `identity` et `board`, puis `converter`. Sain en environ 2 min (converter : téléchargement de l'image) |
| Stockage de l'API | pilote local (volume `uploads`), pas de S3 |
| Ajustement | `ALTER TABLE identity.user_account AUTO_INCREMENT = 1000000` avant tout compte (comme la CI) |
| e2e | Playwright 1.65.1 (`mcr.microsoft.com/playwright:v1.65.1-noble`) sur le réseau de la pile, `http://web`, `@playwright/test` 1.65.1 installé seul dans `node:24-alpine` (voir écart E5) |

## 3. Mesures de coupure (nginx rechargé, sans recréation de `web`)

Sondes à 10 requêtes/s, de 3 s avant la commande à 15 s après : `GET /api/boards` (T1), `GET /api/me` (identity), `GET /api/health`, `GET /api/lists/{id}/cards` (T2, voir écart E3). Environ 164 à 294 sondes par route et par commutation.

| # | Commutation | Commande | Charge 1 min | 5xx (4 routes) | Sans réponse (4 routes) | Série | Changement d'amont vu |
|---|---|---|---|---|---|---|---|
| N2-1 | T1 → board | 0,26 s | 3,58 | 0 | 0 | 0 s | 0,27 s |
| N2-2 | T1 → api | 0,28 s | 3,81 | 0 | 0 | 0 s | 0,27 s |
| N2-3 | T1 → board | 0,28 s | 2,96 | 0 | 0 | 0 s | 0,28 s |
| N2-4 | T1 → api | 0,27 s | 2,77 | 0 | 0 | 0 s | 0,28 s |
| N2-5 | T1 → board | 0,27 s | 3,48 | 0 | 0 | 0 s | 0,27 s |
| RB2 | T2 → board, sous charge d'écriture | 0,37 s | 5,72 | 0 | 0 | 0 s | 0,38 s |
| RB4 | T2 → api, sous charge d'écriture | 0,33 s | 2,50 | 0 | 0 | 0 s | 0,38 s |
| EXP2 | T2 → board, charge courte (§4) | 0,35 s | 2,59 | 0 | 0 | 0 s | 0,38 s |
| Recréation | T1 → api, puis → board (§5) | 0,41 s et 0,30 s | 2,73 | 0 | 0 | 0 s | — |

- Total : 9 séries de commutation, soit 10 commutations de `web`, **0 × 5xx et 0 sonde sans réponse** sur les 4 routes de toutes les séries. `web` et identity gardent le même `Id` et `StartedAt`.
- Comparaison : la 2ᵉ répétition de T1 (recréation de `web`) donnait 1,0 à 3,0 s (10 à 29 sondes) ; le rechargement de nginx supprime la coupure mesurable.
- **Seuil proposé** : 0 × 5xx et ≤ 5 sondes sans réponse par route (0,5 s) pour une commutation de tranche. **Les mesures le tiennent avec une marge totale** (0 sonde observée contre 5 admises, sur 10 commutations). Remarque : la précision de la mesure est de 0,1 s (10 req/s) ; la durée de la commande (0,26 à 0,41 s) est un majorant du temps de rechargement.
- Le claim par `web:8088` (≈ 10 appels/s depuis `api`, secret lu dans le conteneur) pendant RB2 : 210 appels, tous 404 `Utilisateur introuvable.` (réponse conforme, servie par board), 0 × 5xx, 0 sans réponse.

## 4. RB0 à RB4 de T2 (arrêt en RB2)

| # | Attendu | Obtenu | Verdict |
|---|---|---|---|
| RB0 | Pile saine ; jeu de référence ; T1 sur board (C1) | Pile saine ; `show` : T1 `board:8080`, T2–T5 `api:80` ; marqueurs 6/6 conformes (T1 board, T2, T3, T4 et voisines Symfony). Jeu : 5 comptes dont 1 compte de test, 4 tableaux ouverts et 1 dans la corbeille, 18 listes ouvertes, 1 archivée, 1 dans la corbeille, 22 cartes ouvertes, 1 archivée, 1 en corbeille, 9 échéances, 9 assignés, 2 étiquettes de cartes, adhésions owner 5, admin 2, member 3, 2 invitations dont 1 sur le tableau en corbeille, outbox board 0 | ✅ |
| RB1 | `verify=baseline` consigné | exit 0 ; 12 compteurs à 0 ; Flyway « validated 2 migrations » (aucune migration entre `fe15fd5` et `8ec276d`). e2e `@board` en C1 : **73 / 73**, 0 échec, 0 ignoré, 0 flaky, 186 s | ✅ |
| RB2 | Routage conforme, coupure au seuil, 0 × 5xx, identity inchangé ; **V1 = V2 = 0 après la charge** | Commutation 0,37 s, 0 × 5xx et 0 sonde sans réponse sur les sondes, `web` et identity inchangés. Charge : 4 865 opérations, dont **70 réponses 500 de l'API (voir ci-dessous)** et 3 réponses 4xx. `verify=check` : **V1 = 2**, V2 = 0, V3 = V4 = V5 = V6 = V7 = V8 = 0, `verify.regressed = 1`, exit 2 | ❌ **V1 > 0 : arrêt (U9-a)** |
| RB4 (partiel) | Retour de T2 seule sous charge | Commutation 0,33 s, 0 × 5xx et 0 sans réponse sur les sondes ; charge : 301 + 36 + 40 + 38 = 415 réponses 500 de l'API (Symfony, voir ci-dessous) ; V1 = 4 après (les 2 nouvelles listes de la charge) ; outbox board 0 `PENDING`, 0 `FAILED` après | joué en retour LIFO, pas comme critère |
| RB3, RB5, RB6, RB7, RB8 | — | **non joués** | — |

### 4.1 Origine des 500 et des positions en double

La charge d'écriture est de 4 écrivains en parallèle (création, déplacement, archivage puis restauration, corbeille puis restauration) sur deux listes, à environ 450 opérations/s au total, ce qui est largement au-dessus du trafic réel.

| Phase | Opérations | 500 | Cause | Positions |
|---|---|---|---|---|
| RB2, avant et pendant la commutation | 4 865 | 70 (création 16, déplacement 47, archivage 4, corbeille 3) | **70 `DeadlockException` (SQLSTATE 40001, erreur 1213) dans le journal de l'API Symfony**, de 18:05:59 à 18:06:08 ; la commutation a lieu à environ 18:06:07,9. Journal de board : 0 ERROR | listes de la charge : doublons (11 et 6 positions en double) |
| EXP1, T2 sur board seule, 20 s, 4 écrivains, 2 nouvelles listes | 2 891 | **0** | — | `verify` : V1 inchangé (2), nouvelles listes contiguës (369 cartes, 369 positions distinctes, maximum 368 ; 357 / 357 / 356) |
| RB4, T2 → Symfony, 4 écrivains, 2 nouvelles listes | 4 645 | 415 | Symfony, interblocages | doublons (961 cartes, 913 positions distinctes ; 918 cartes, 884 positions) ; V1 passe à 4 |
| EXP2, charge courte (2 écrivains démarrant 1,6 s avant la commutation sur Symfony, puis 10 s sur board) | 2 020 | 1 (avant la commutation) | Symfony | **contiguës** (260 cartes, 260 positions distinctes, maximum 259 ; 277 / 277 / 276) ; V1 inchangé |

Lecture (à confirmer par BackAli, je ne tranche pas) :
- board-service ne produit ni 500 ni doublon de position sous 4 écrivains pendant 20 s (EXP1) ;
- Symfony, sans verrou, produit les interblocages et les doublons dès qu'il est seul sous la même charge (RB2 avant la commutation, RB4 après le retour) ;
- une bascule précédée d'une courte phase Symfony à faible concurrence (EXP2) ne laisse aucun doublon ;
- le V1 de RB2 a donc très probablement été créé par la charge sur Symfony avant la commutation, **et non par les requêtes en vol au moment de la commutation**. Mon test de charge ne permet pas de les distinguer en RB2 : la charge doit être revue (écrivains moins nombreux, ou listes dédiées à chaque phase) avant de rejouer RB2.
- Cela ne dispense pas de la décision U9-a : en exploitation, Symfony tourne sans verrou jusqu'à la bascule, et tout doublon qu'il laisse est ensuite vu par `verify`.

## 5. Procédure de recréation de `board` avec T1 dessus (prérequis de la production de T2)

Départ : conteneur `board` sur l'image construite depuis `fe15fd5`, T1 sur `board:8080`. Pour simuler la reconstruction, l'étiquette `latest` a été déplacée sur l'image `8ec276d` avant la fenêtre (le conteneur garde l'ancienne image). Un `verify=baseline` avec la nouvelle image a été pris avant la fenêtre (3,7 s, exit 0, 12 compteurs à 0).

| Étape | Commande | Durée | Cumul |
|---|---|---|---|
| (a) | `docker compose exec -T web taskora-upstream set BOARD_T1_UPSTREAM=api:80` | 0,41 s | 0,41 s |
| (b) | attente outbox : board `PENDING`+`FAILED` = 0 et identity (`symfony-invitations`) `PENDING`+`FAILED` = 0 | 0,14 s (déjà à 0) | 0,55 s |
| (c) | contrôle `--dry-run` : **1** ligne « Recreate », 0 autre service ; puis `up -d --no-deps --no-build --force-recreate board` | 0,23 s + 0,81 s | 1,59 s |
| (d) | attente `healthy` (sonde de santé de compose) | **5,57 s** | 7,16 s |
| (e) | `run --rm --no-deps -T board --board.verify=check` | 3,45 s | 10,61 s |
| (f) | `taskora-upstream set BOARD_T1_UPSTREAM=board:8080` | 0,30 s | **10,91 s** |

- Fenêtre pendant laquelle T1 est servie par Symfony : de la fin de (a) à la fin de (f), **10,5 s**. `board` est arrêté ou en démarrage de (c) à (d), soit 6,4 s ; aucune requête n'y est routée pendant ce temps.
- Contrôles : **0 × 5xx et 0 sonde sans réponse** sur les 4 routes (294 sondes par route, de 3 s avant à 15 s après). `web` et identity : mêmes `Id`, `StartedAt` et `RestartCount` = 0 avant et après. L'image de `board` passe de `2b5701bf7fcf` (`fe15fd5`) à `85032716e3d3` (`8ec276d`).
- Claim par `web:8088` (318 appels, sondes 400 liées à un défaut du corps de sonde, corrigé ensuite et sans effet sur la conclusion) : phase avant (T1 sur board) servie par board ; phase de (a) à (f) : 87 / 87 servis par Symfony ; phase après : servie par board ; 0 × 5xx, 0 sans réponse. Après correction du corps de sonde : 18 / 18 en 404 `Utilisateur introuvable.` par board.
- Après recréation : `verify=check` exit 0, 12 compteurs à 0, Flyway « validated 2 migrations ».
- Écart de méthode : recréation forcée (`--force-recreate`) alors que l'image avait déjà changé (sans le forçage, `up` recrée de toute façon : même ligne unique).

## 6. Prérequis de T4 (exercés hors procédure, T2 à nouveau sur `api:80`)

Rejeu de l'init SQL sans recréer la base, commande exacte qui a marché :

```
docker compose -p taskora-rehearsal --env-file <env> -f docker-compose.yml --profile identity --profile board \
  run --rm --no-deps -T -e BOARD_GRANT_COMMENT_FILES=on db-init
```

- Durée : **0,44 s**. Sortie : `taskora-init: OK (schéma board, compte board, droits sur taskora selon board-migration.md §3, fichiers de commentaire : on)`.
- Le conteneur `database` garde le même `Id`, `StartedAt` et `RestartCount` (non recréé, non redémarré).
- Droits de `'board'@'%'` (`information_schema`), avant → après :
  - `TABLE_PRIVILEGES` : 54 → **55** (la seule différence est `taskora.attachment` : `SELECT` → `INSERT,SELECT`) ;
  - `COLUMN_PRIVILEGES` : 5 → 5 ; `SCHEMA_PRIVILEGES` : 8 → 8 ; `USER_PRIVILEGES` : 1 → 1 ;
  - aucun autre droit nouveau.
- `/internal/storage/inspect` sur `api` (corps `{"keys":["…"]}`, secrets lus dans le conteneur) : **401** sans secret, **401** avec `INTERNAL_API_SECRET`, **200** avec `INTERNAL_SECRET_BOARD_TO_SYMFONY` (`{"objects":{"…":null}}`).
- Note pour la production : `BOARD_GRANT_COMMENT_FILES` ne doit pas être oublié dans l'environnement de `db-init` (valeur `on` fournie ici par `-e`). Le service `database` lit aussi cette variable, mais seulement à la création du volume.

## 7. e2e `@board`

| Passage | Configuration | Réussis / total | Échecs | Ignorés | Durée |
|---|---|---|---|---|---|
| P1 (RB1) | C1 (T1 board, T2 Symfony) | **73 / 73** | 0 | 0 | 186 s |
| RB3, RB5, RB7 | — | non joués | — | — | — |

Le nombre réel de tests `@board` à `8ec276d` est **73** (pas 59 : T3 et T4 ajoutés), identique au total listé par Playwright et à celui de la CI.

## 8. Journaux et fin de la répétition (relevés partiels)

- Jetons (forme `eyJ….eyJ…`) dans les journaux de board, identity, api et web : 0, 0, 0, 0.
- E-mails en `INFO` : board 0, identity 0 (api et web non analysés : RB8 non joué).
- 5xx dans les sondes : 0 (9 séries). 5xx de la charge d'écriture : 70 (RB2) et 415 (RB4), tous côté Symfony (§4.1).
- `board_tx_retry_exhausted_total` : **non lu**. Le port de gestion répond 401 sur `/actuator/prometheus` et je n'ai pas de justificatif de gestion à fournir ; à relever en RB8 d'une prochaine répétition.
- Retour LIFO réalisé : T2 sur `api:80` (T1 restant sur board, T3 et T4 jamais commutés). Marqueurs 6/6 conformes ; outbox board : 38 `DELIVERED`, 133 `HELD` (`broker`, attendu), 0 `PENDING`, 0 `FAILED` ; `verify=check` : V3 = V4 = V5 = V6 = V7 = V8 = 0, V1 = 4 (les 4 listes de charge créées par Symfony), V2 = 0.
- Données en fin de répétition : 115 comptes, 91 tableaux ouverts, 5 dans la corbeille, 4 759 cartes ouvertes.

## 9. Écarts et décisions à prendre

| # | Écart | Effet |
|---|---|---|
| **E1** | **RB2 : V1 = 2 après la commutation sous charge. Arrêt demandé par la consigne.** | **Décision U9-a (utilisateur)**, après analyse de BackAli ; voir §4.1 pour la piste (charge trop dure sur Symfony avant la commutation) |
| E2 | Arrêt à RB2 : RB3 à RB8 de T2, T3 (RB2–RB8) et T4 (RB2–RB8) **non joués** ; retour LIFO réduit à T2 (seule tranche commutée) | À rejouer après la décision |
| E3 | Route T2 des sondes : `GET /api/lists/{id}/cards`. `GET /api/boards/{id}/lists` n'existe pas (405 `Allow: POST`) sur Symfony | Sans effet : route T2 effectivement commutée (marqueur) |
| E4 | La charge d'écriture dépasse largement le trafic réel (4 écrivains, ≈ 450 opérations/s) et crée des interblocages et doublons côté Symfony avant même la commutation | Rend V1 de RB2 non concluant ; charge à réduire pour rejouer |
| E5 | e2e : Playwright installé seul (`@playwright/test` 1.65.1) au lieu de `npm ci` sur tout le projet ; image, version, scripts et specs identiques | Sans effet attendu ; 73 / 73 |
| E6 | Recréation de `board` : image « de production » construite depuis `fe15fd5`, puis `latest` déplacée sur `8ec276d` (la reconstruction est simulée par le déplacement d'étiquette) ; recréation forcée | Conforme à la fidélité demandée |
| E7 | Les prérequis de T4 sont exercés alors que la répétition est arrêtée en RB2 | Hors procédure, sans effet sur les autres tranches |
| E8 | Le corps des sondes de claim a d'abord été invalide (400 côté board, `eventId` mal formé) ; corrigé, 404 conformes ensuite | Sans effet sur la conclusion (0 × 5xx) |
| E9 | `board_tx_retry_exhausted_total` non lu (401 sur le port de gestion) | À relever lors d'une prochaine répétition |

## 10. Commandes qui ont marché (sans valeur secrète)

Toutes avec `C="docker compose -p taskora-rehearsal --env-file <env> -f docker-compose.yml --profile identity --profile board"`, depuis le worktree du commit répété.

| Usage | Commande |
|---|---|
| Image de départ (production simulée) | `docker build -t taskora-rehearsal-board:fe15fd5 -f services/board-service/Dockerfile services` depuis `git archive fe15fd5 services`, puis `docker tag … taskora-rehearsal-board:latest` |
| Démarrage | `$C up -d --no-build api` ; `$C up -d --no-build web` ; `$C up -d --no-build db-init identity board` ; `$C up -d --no-build converter` (jamais `up -d` sans service) |
| Commutation | `$C exec -T web taskora-upstream set BOARD_T2_UPSTREAM=board:8080` (retour : `api:80`) ; relecture : `$C exec -T web taskora-upstream show` |
| Contrôle avant recréation | `$C up -d --no-deps --no-build --force-recreate --dry-run board` : une seule ligne « Container …-board-1 Recreate » |
| Recréation | `$C up -d --no-deps --no-build --force-recreate board` |
| verify | `$C run --rm --no-deps -T -v <dossier hors dépôt, 0777>:/baseline board --board.verify=baseline|check --board.verify.baseline-file=/baseline/<fichier>.json` |
| Outbox | `SELECT status, COUNT(*) FROM board.outbox_message GROUP BY status` ; claims : `identity.outbox_message` (destination `symfony-invitations`) ; via `$C exec -T database sh -c 'mariadb -uroot -p"$MARIADB_ROOT_PASSWORD" …'` |
| Rejeu de l'init T4 | `$C run --rm --no-deps -T -e BOARD_GRANT_COMMENT_FILES=on db-init` |
| Droits de `board` | `SELECT … FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE="'board'@'%'"` (et `COLUMN_`, `SCHEMA_`, `USER_PRIVILEGES`) |
| Inspection du stockage | depuis le conteneur `api` : `curl -X POST -H 'X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_SYMFONY' --data '{"keys":["…"]}' http://127.0.0.1/internal/storage/inspect` |
| e2e | `docker run --rm --network taskora-rehearsal_default -v <frontend>:/w -v <état>:/state -w /w -e E2E_BASE_URL=http://web -e E2E_BOARD_CONFIG=C1 -e E2E_BOARD_BACKEND=board -e E2E_BOARD_T2_BACKEND=symfony -e E2E_BOARD_T3_BACKEND=symfony -e E2E_BOARD_T4_BACKEND=symfony -e E2E_BOARD_STATE_DIR=/state -e CI=true mcr.microsoft.com/playwright:v1.65.1-noble npx playwright test --grep @board --project=chromium` |
| Nettoyage | `$C down -v --remove-orphans --rmi local`, puis `docker rmi` de l'étiquette `fe15fd5`, `git worktree remove` |

## 11. État final

- Ressources `taskora-rehearsal` restantes : 0 conteneur, 0 volume, 0 réseau, 0 image. Fichier de secrets, fichier d'identifiants de test, dossiers d'état e2e et dossier de baseline supprimés. Verrou Docker libéré. Worktree `taskora-wt-rehearsal-8ec276d` retiré. L'image `mcr.microsoft.com/playwright:v1.65.1-noble` (2,56 Go) reste en cache local (hors projet).
- Production : les 6 conteneurs `taskora-*-1` ont les mêmes `Id`, `StartedAt` et `RestartCount` (0) qu'au début. Aucune commande de modification n'a visé la production.
- Aucun commit, aucune modification du dépôt (ce fichier excepté).
