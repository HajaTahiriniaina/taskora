# Répétition RB0–RB9 de T5 de board (porte P4-T5, SC-TRASH-012) : images de la production (`a2b018a`)

- Date : 23/12/2026, 11:10 à 12:10 UTC. Exécution : Manuel. Verdict de porte : à prononcer par Paul.
- Script : [rehearsal-board-t5.sh](../ops/scripts/rehearsal-board-t5.sh) ; pile jetable `-p taskora-t5-rehearsal` (ports 19580, 19581, 19507), secrets synthétiques, `--env-file /dev/null`, stockage local, données `@exemple.test`.
- Images `t5reh/*` : `web`, `identity`, `board`, `api` T5 depuis `a2b018a` ; `api` d'avant T5 **reconstruite** depuis `9ed2c0a` (dernier commit avant la construction de l'image en service, le 09/12). Aucune image `taskora-*` utilisée, créée ou supprimée.
- État de départ : T1 à T4 sur `board:8080` (T2 à T4 commutées pendant la répétition, droit `INSERT` accordé), T5 sur `api:80`, `TRASH_PURGE_OWNER=api`, `api` sans le volume des interrupteurs.
- Une [répétition antérieure](2026-12-17-repetition-t5.md) (16/12, depuis `910f58c`) existe ; celle-ci ajoute les images du commit en production, les e2e C1, C5 et C4, le retour d'image d'`api`, la libération en attente et les fenêtres de purge répétées.

## 1. Verdict

**Réussie pour T5** : aucun défaut de T5. Le script a compté 6 échecs, aucun sur la route T5 ni sur la purge :

| Échecs | Cause | Suite |
|---|---|---|
| 4 (une sonde par route Symfony, première recréation d'`api`) | 1 requête sans réponse en 2 s par route ; le script exigeait 0, le seuil du runbook est ≤ 5 | seuil du script corrigé |
| 1 (e2e C1 : 80/81) | **500 de Symfony** sur `POST /api/cards/{id}/move` : MariaDB 1020 « Record has changed since last read » (image d'avant T5, T2 encore sur Symfony, 2 exécutants Playwright) | hors T5 ; voir §4 |
| 1 (journal de libération absent d'`api`) | contrôle erroné : une libération réussie n'est pas journalisée (`fingers_crossed`) ; preuve par `DELIVERED` et objets absents | contrôle retiré |

Ces corrections du script (et l'affichage du `dry-run`) sont postérieures au passage : **le script corrigé n'a pas été rejoué en entier** (`bash -n` et ShellCheck passent).

## 2. RB0 à RB9

| Étape | Résultat |
|---|---|
| RB0 | pile neuve, 5 services sains ; jeux de données par l'API |
| RB1 | `verify=baseline` code 0, V1–V8 = 0 ; e2e C1 80/81 (§1) ; T2, T3, T4 : `set` 0,44 / 0,45 / 0,66 s, 0 × 5xx, aucun conteneur recréé |
| T5-0 | §3 |
| RB2 (T5-1) | garde T1–T4 = 4 ; route seule et propriétaire seul **refusés**, amonts inchangés ; `set` des deux clés **0,39 s** ; 7 routes × ~470 sondes en 70 s, **0 × 5xx**, 0 sans réponse ; `board` `active=yes`, `api` `active=no` (journaux et `--status`) |
| Preuve d'amont | suppression définitive : 204, `X-Taskora-Backend: board` ; message `symfony-storage` `DELIVERED`, `PENDING=0` en 1,3 s, objet absent |
| RB3 | e2e C5 **81/81**. Première passe de `board` à **T0 + 5 min 58 s** : `boards=1 lists=1 cards=1 keys=3 failed=0` ; `board` 1 exécutée, `api` 0 ; éléments à 31 j supprimés (base et 3 objets), éléments à 29 j conservés (5 lignes contrôlées, 3 objets) ; `verify` code 0, `regressed=0` |
| RB4 | suppression faite `api` suspendu : message `PENDING=1` ; puis reprise d'`api` et `set` inverse **0,59 s**, 0 × 5xx, 0 sans réponse ; 13 messages `DELIVERED`, `FAILED=0`, objet absent (instant de livraison par rapport au `set` non relevé) ; `api` `active=yes`, `board` `active=no` |
| RB5 | e2e C4 **81/81** (purges par les routes de Symfony, éléments écrits par `board`) ; boucle de Symfony à +5 min : `executed cards=1`, `board` 0 ; objet absent |
| RB6 | `PENDING=0`, `FAILED=0`, `verify` code 0, V1–V8 = 0 |
| RB7 | `set` 0,40 s, 0 × 5xx ; e2e T5 en C5 7/7 ; `verify` code 0 |
| Passes répétées | cadence réduite (tic 5 s, intervalle 60 s), `api` et `board` recréés, état persistant : propriétaire `board`, 190 s : **3 exécutées / 0** ; propriétaire `api` : **3 / 0** ; `none` : 0 / 0 ; `web` redémarré : amonts inchangés |
| RB8 | 0 secret, 0 jeton, 0 e-mail en `INFO`, 0 `t5-secret-` dans `board` ; `ERROR` board 0, identity 0 ; `web` : 26 080 requêtes, 5xx = 113 × 502 (les 3 recréations d'`api`) et 1 × 500 (§1) ; identity inchangé, `restarts=0` |
| RB9 | `down -v` : 0 conteneur, 0 volume, 0 réseau ; 7 images `t5reh/*` supprimées ; mêmes conteneurs et images `taskora-*` avant et après |

## 3. Mesures

| Mesure | Valeur |
|---|---|
| GO-T5-0, `healthy` (3 recréations : T5, retour, T5) | 7,4 / 8,1 / 8,9 s |
| Fenêtre de 502 sur les routes Symfony | 2,9 à 3,6 s ; aucun sur `/api/boards` ni `/api/me` |
| `release` | avant T5-0 : 404 ; après : 401 sans secret, 400 liste vide ; après retour d'image : 404 |
| Montages d'`api` | avant : `jwt`, `uploads` ; après : plus `/run/taskora-switches` en lecture seule |
| Première passe de Symfony après T5-0 | +5 min, `executed cards=1` (carte témoin antidatée), `board` 0 |
| Constructions, cache vide | `api` 234 s ; `web` 120 s ; `identity` 140 s ; `board` 36 s (cache Maven d'`identity`) ; `api` T5 avec cache 3 s |
| `verify` | 3,6 à 13,7 s |
| Ressources | mémoire disponible de la VM 4,0 à 5,1 Gio ; disque libre ≥ 33 Gio |

L'écart avec le 16/12 (502 « < 0,2 s ») vient probablement de la charge de la machine ; prévoir quelques secondes.

## 4. À suivre (hors P4-T5)

- **Symfony, erreur 1020 → 500** sous écritures concurrentes (déplacement de carte). Sans effet tant que T2 reste sur `board` ; réapparaît après un retour arrière de T2. Pour BackAli.
- `check-t2.sh` compte les refus 400 de Symfony comme `ERROR api` (20 lignes ici, dont 1 vraie exception).

## 5. Non vérifié

Intervalle réel de 6 h (cadence réduite) ; stockage S3 (pilote local ici) ; volume réel de la corbeille et SC-TRASH-014 (mesure F12 non faite) ; surveillance T+15 min, T+1 h, T+4 h et `check-t2.sh` (codé pour `taskora`) ; identité binaire entre l'image `api` reconstruite et celle en service ; `.env` de production ; marqueur `BOARD_ROUTING_MARKER=on` ici, `off` en production.
