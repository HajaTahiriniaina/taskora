# Répétition de T5 (RB0-RB9) et validation des scripts de recette : pile jetable

Auteur : Manuel, 16/12/2026 (fichier daté 17/12 par ordre de Paul). Pile : projet compose `taskora-rep-t5` (ports 28080/28081/23307, secrets générés dans un fichier jetable hors dépôt), construite depuis `origin/main` (`910f58c`) + branche `ops/recette-trousseau`. Aucun conteneur, volume ou image de production touché ; pile, volumes, images `taskora-rep-t5-*` et entrée de trousseau `taskora-recette-rep` supprimés à la fin.

## 1. Scripts de la PR #70

| Point | Constat | Correction |
|---|---|---|
| Paramétrage | nom de service du trousseau codé en dur | `RECETTE_SERVICE` / `RECETTE_SERVICE_2` (défauts inchangés) ; la base d'URL était déjà `BASE` |
| Idempotence de `recette-prepare.sh` | **fausse** : la carte était cherchée dans `GET /api/boards/{id}`, qui ne contient pas les cartes ; une carte `RECETTE-carte` (avec commentaire et image) était créée à chaque passe | recherche par `GET /api/boards/{id}/cards?lists={liste}&limit=100` ; 3e et 4e passes : mêmes identifiants |
| Autres formes de requête et de réponse | création tableau, liste, carte, étiquette, champ, checklist, upload + commentaire, corbeille : conformes (201/204, `labelIds`, `customValues`, `attachments[0]`, `trash.cards[0].purgeAt`) | aucune |
| `recette-nettoie.sh` | corbeille 204 puis suppression 204 ; second passage : « aucun tableau RECETTE- » | aucune |

Compte de test jetable créé par `POST /api/auth/register` (via identity, comme en production) ; mot de passe généré, déposé dans le trousseau sous `taskora-recette-rep`, jamais affiché.

## 2. Répétition de T5

État de départ identique à la production : `api` = image du 09/12 (`cbe04895d6f2`, sans T5), `IDENTITY_UPSTREAM=identity:8080`, `BOARD_T1=board:8080`, T2 à T5 = `api:80`, `TRASH_PURGE_OWNER=api`, `board` recréé avec l'interrupteur (volume `web_upstreams` en lecture seule).

| Étape | Résultat |
|---|---|
| T2, T3, T4 (dump, baseline, sondes 10/s, `set`) | `set` 0,33 / 0,35 / 0,37 s ; 0 x 5xx, 0 sans réponse sur toutes les routes ; `ids` identiques ; `verify=check` code 0, V1..V8 = 0 ; preuves d'amont : `dueDate` en `+00:00` (T2), `Couleur invalide.` 400 pour 20 caractères (T3), `DELETE /api/comments/abc` 404 et commentaire avec image 201 (T4) ; outbox `PENDING=0`, `FAILED=0` |
| GO-T5-0 : recréation d'`api` (image avec T5) | une seule ligne `Recreate` ; **`healthy` en ~6 s (7 s réelles)** ; **502 : 1 requête sur 78 pour `/api/health` et 1 sur 79 pour `/uploads/absent.pdf` (les deux routes servies par Symfony), soit une fenêtre < 0,2 s** ; aucun sur `/api/boards` (board) ni `/api/me` (identity) ; montage `/run/taskora-switches rw=false` ; `TRASH_PURGE_OWNER=api` ; `--status` : `side=api … owner=api active=yes` ; `release` : 401 sans secret, 400 avec secret et liste vide |
| GO-T5-1 : `set BOARD_T5_UPSTREAM=board:8080 TRASH_PURGE_OWNER=board` | `set` 0,33 s ; garde T1..T4 = 4 ; `ids` identiques ; dans les 60 s : board `owner=board active=yes`, api `owner=board active=no` ; 0 x 5xx sur 6 routes (~2 980 requêtes chacune, 0 sans réponse), 0 x 5xx de `web` depuis T0 |
| Preuve d'amont T5 | carte avec image supprimée définitivement : 204 (board), message `symfony-storage` livré (DELIVERED=1), fichier 404 après purge |
| Première passe (carte de recette échue, `deleted_at` reculé de 40 jours en base jetable) | **T0+5 min 07 s : un seul `trash-purge pass side=board outcome=executed … cards=1 failed=0`** ; côté api : `outcome=skipped reason=switch-off owner=board` (aucun `executed`) ; la carte échue est bien supprimée |
| Retour arrière `set BOARD_T5_UPSTREAM=api:80 TRASH_PURGE_OWNER=api` | 0,32 s ; `show` conforme ; `ids` identiques ; outbox vidée immédiatement (0 s) ; `verify_check t5` code 0, V1..V8 = 0, `regressed=0` ; au tick suivant : api `active=yes`, board `active=no` ; 0 `ERROR` board et identity |

Verdict : **conforme**, RB0 à RB9 couverts (pile, T2-T4, api T5, route et purge, preuve d'amont, première passe, retour arrière, outbox, `verify`).

## 3. Écarts et limites

1. Idempotence de `recette-prepare.sh` corrigée (§1).
2. Les adaptations de `session.sh` à la pile jetable (projet compose, noms de conteneurs, port) ont été faites par `sed` dans le scratchpad ; `check-t2.sh` (codé en dur sur `taskora`) n'a pas été rejoué : ses comptages de purge sont remplacés ici par la lecture directe des journaux.
3. La surveillance T0+15 min, T+1 h et T+4 h n'est pas répétée (D-SURV-PC) ; durée de la répétition de T5 : ~8 min entre `set` et retour arrière.
4. Le 502 d'`api` mesuré (1 requête par route Symfony, `healthy` en ~6 s) vaut pour une pile quasi vide ; la production, plus chargée et sur une machine occupée, peut être plus lente (build PHP non mesuré ici : couches en cache, 23 s).
5. Pas de service `notification` dans la pile : les messages d'erreur « no such object » du script `ids` pour `notification` sont attendus et sans effet.
6. Le label de recette de T3 doit faire **plus de 20 caractères** (le runbook dit 21 ; `#` + 20 chiffres = 21, validé).
