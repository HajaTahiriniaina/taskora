# Déploiement des correctifs identity (401) et board (LegacyClock) — plan et compte rendu (Manuel, 15/12/2026)

Cible : pile locale `taskora`, checkout `/Users/macos/Sites/TrelloScoplan`. Commit déployé : `a2b018a` (`origin/main`, fusion de la PR #50). Accord explicite de l'utilisateur le 15/12/2026 : checkout amené sur `a2b018a`, recréation de `identity` et de `board` (brefs 502 acceptés). Rien d'autre n'est couvert. Aucun secret dans ce document.

Contenu : PR #47 (TK-1 : en-têtes du 401 d'identity et de board alignés sur Symfony, D-TK1-1 et D-TK1-2) et PR #50 (`LegacyClock` de board, heure ambiguë d'octobre, D-BOARD-OCT-1). Modèle : [déploiement de notification T0](2026-12-15-notification-t0-deploiement.md).

## 1. Plan

1. Relevé, dump complet, étiquetage `taskora-identity:avant-fix-401` et `taskora-board:avant-fix-401`.
2. `git fetch`, checkout détaché sur `a2b018a` (seul mouvement du checkout).
3. Construction de `identity` et `board` sous le verrou `docker-build.lock`.
4. Recréation d'`identity` puis de `board`, un à la fois, `--no-deps --no-build`, avec attente de `healthy`.
5. Vérifications : santé 200, conteneurs `healthy`, 0 ERROR, 0 5xx, amonts identiques, 401 anonymes (8080 contre 8081), `check-n2.sh`.
6. Retour arrière au moindre écart : ré-étiqueter `avant-fix-401`, recréer `identity` et `board`, checkout sur `e800cc2`.

Hors périmètre : `notification` (arrêté, VAPID à corriger par l'utilisateur), `api`, `database`, `web`, `converter`, tout `taskora-upstream set`.

## 2. Compte rendu d'exécution (15/12/2026, 13:38 à 13:39 UTC)

État de départ (`~/taskora-backups/identity-board-fixes-2026-12-15/avant.txt`) : checkout `e800cc2`, arbre propre ; `taskora-identity` `90fcf5c984a8`, `taskora-board` `92c4286b314a`, tous `healthy`, 0 redémarrage ; santé 200. Dump `dump-all.sql` (6,2 Mo, 76 389 lignes, terminé par `-- Dump completed`), dossier 0700, fichiers 0600.

Fait :
- Checkout détaché sur `a2b018a`. Images construites : `identity` `81ec77bcffd1`, `board` `c01d47f39312`.
- `identity` recréée (healthy en 15 s), puis `board` (healthy en 9 s). Aucun retour arrière.

Mesures :
- Santé `http://127.0.0.1:8080/api/health` : 200 ; `identity`, `board`, `api`, `database` healthy, `web` et `converter` Up ; 0 redémarrage.
- 0 ligne ERROR dans les journaux d'identity et de board.
- 0 réponse 5xx dans `web` depuis la recréation.
- `taskora-upstream show` identique à l'avant ; aucun `set`.
- `GET /api/me` et `GET /api/boards` anonymes : port 8080 (Java) et port 8081 (Symfony) rendent 401, corps `{"code":401,"message":"JWT Token not found"}`, `Content-Type: application/json` sans charset, `Cache-Control: no-cache, private`, `WWW-Authenticate: Bearer` (la casse de l'en-tête et la ligne de statut diffèrent, sans effet : HTTP/1.1 sans phrase de raison côté Tomcat).
- `check-n2.sh` : 5xx 0, ERROR 0, outbox sans FAILED, `verify=check` code 0, V1 à V8 = 0, `verify.regressed=0`. Les 3 entrées `HELD` de chacun des outbox de board et d'identity sont antérieures et sans lien.
- `api`, `database`, `web`, `converter` non recréés ; `notification` non touché.

## 3. Retour arrière (non utilisé)

Ré-étiqueter `taskora-identity:avant-fix-401` et `taskora-board:avant-fix-401` en `latest`, `docker compose up -d --no-deps --no-build identity` puis `board`, `git checkout --detach e800cc2`. Le dump n'est restauré qu'avec l'accord de l'utilisateur ; le volume `taskora_db_data` n'est jamais supprimé.

## 4. Reste à faire

- Utilisateur : clés VAPID du `.env`, puis recréation du seul `notification`.
- Divergences acceptées (405, 404, 400 non ASCII, 401 « Unable to find key », 404 d'un tableau inexistant) : voir D-TK1-1 et D-TK1-2.
- Surveillance habituelle de la pile ; images `avant-fix-401` à supprimer après la période d'observation.
