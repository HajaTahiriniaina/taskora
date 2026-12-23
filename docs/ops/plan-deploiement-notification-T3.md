# Plan : bascule de notification T3 (création interne et envoi push) et retour arrière

> **Surveillance (D-SURV-ESSAI, 23/12/2026)** : les échéances T+1 h, T+4 h et 48 h ci-dessous ne s'appliquent plus. Tranche conforme = contrôles à chaud verts, essai réel après la bascule, puis `check` complet vert. Sans essai, pas de tranche suivante.

Auteur : Manuel, 23/12/2026. Statut : **plan, rien n'est lancé**, ni la bascule ni la répétition. Références : [ordre de travail T3](../specs/phase-5-notification-workorder-t3.md) (§2.3, §8, SC-NOTIF-039), [décisions](../specs/decisions.md) (T3-1 à T3-7), [demande CI](../ci/requests/notification-t3.md), [revue](../reviews/2026-12-22-notification-t3.md). Un go de l'utilisateur est requis au moment de chaque étape ; en mode automatique refusé, l'utilisateur lance lui-même les commutations.

## 0. Ce que la bascule change

- `board` envoie ses notifications à l'adresse fixe `http://web:8088/internal/notifications` avec un secret dédié ; nginx les relaie vers `api:80` (Symfony) ou `notification:8080` selon `NOTIFICATION_T3_UPSTREAM`.
- La bascule et le retour sont un rechargement de nginx. Aucune migration de base, aucun `GRANT`.
- Risque principal : un 401 (secret mal posé) est **définitif** pour l'outbox de `board` (`FAILED`, notification perdue). D'où les sondes de l'étape 4, **avant** de recréer `board`.

## 1. Prérequis (tous requis)

1. Notification T1 et T2 basculées et conformes (T2 : voir la question de surveillance, §7). Aucune autre tranche en surveillance (D-NOTIF-9).
2. PR #77 dans le commit déployé ; CI de `main` verte, dont la passe `A3-VAPID`.
3. **Répétition SC-NOTIF-039 réussie** sur pile jetable, hors de toute bascule et surveillance (elle charge le Mac) : `docs/ops/scripts/rehearsal-notification-t3.sh` (environ 30 min hors construction des images ; code 0, mesures consignées dans `docs/reviews/<date>-notification-t3-rehearsal.md`).
4. Surcouche egress attachée à `notification` ; clés VAPID posées, `GET /api/push` rend `configured: true`.
5. `bash docs/ops/scripts/precontrole.sh` vert ; sauvegarde ; compte de recette (deux comptes, un appareil abonné).
6. Attachment T4 prête ou non (décision T3-2) : si oui, la recréation de `board` est commune.

## 2. Variables à poser par l'utilisateur (noms seulement, `.env` racine)

Aucun agent ne lit ni ne modifie un `.env`.

| Variable | Quand | Remarque |
|---|---|---|
| `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` | avant l'étape 2 (déjà exigée par `notification` depuis T0) | au moins 32 caractères, distincte de tous les autres secrets, jamais la valeur d'exemple : **à vérifier avant de recréer `api`**, qui n'en contrôle rien. Si la valeur change, recréer aussi `notification` (surcouche egress) avant l'étape 2 |
| `NOTIFICATION_INTERNAL_URL` (`http://web:8088`) | juste avant l'étape 5, pas avant | posée plus tôt, toute recréation de `board` la prend |
| `NOTIFICATION_VAPID_PUBLIC_KEY`, `NOTIFICATION_VAPID_PRIVATE_KEY`, `NOTIFICATION_VAPID_SUBJECT` | déjà posées pour T2 | ne jamais les retirer tant que la file n'est pas vide : les lignes passeraient `FAILED` |
| `NOTIFICATION_T3_UPSTREAM` | après la bascule (et après un retour) | alignement seulement : le fichier d'amonts persistant fait foi |
| `NOTIFICATION_PUSH_RELAY_ENABLED` | jamais, sauf abandon de la file (§6) | défaut `true` |

`BOARD_GRANT_COMMENT_FILES` et les autres variables de la pile restent inchangées.

## 3. Ce qui recrée un conteneur de production

| Étape | Conteneur | Effet visible (à mesurer en répétition) | Image à construire |
|---|---|---|---|
| 1 | `notification` | routes T1 et T2 (`/api/notifications*`, `/api/push*`) en 502 pendant le démarrage | oui |
| 2 | `api` | routes servies par Symfony indisponibles pendant le démarrage ; l'outbox rejoue. L'entrée du conteneur lance `doctrine:migrations:migrate` : **vérifier qu'aucune migration non voulue n'est en attente** | oui (second secret) |
| 3 | `web` | **tout le site** coupé quelques secondes ; amonts conservés (volume `web_upstreams`) | oui (emplacement 8088) |
| 5 | `board` | 502 sur les routes de board (acceptés, T3-3) | oui (nouvelle configuration) |
| 7 et retour | aucun | rechargement de nginx | non |

Les images sont reconstruites depuis `main` : elles embarquent **tout** ce qui a été fusionné depuis les images en service (relire `git log` avant le go). Toujours `up -d --no-deps <service>` : sans `--no-deps`, d'autres services sont recréés.

## 4. Commandes

Depuis `/Users/macos/Sites/TrelloScoplan`, shell préparé par `source docs/ops/scripts/session.sh`.

```bash
NC="docker compose -f docker-compose.yml -f docker-compose.notification-egress.yml --profile notification"
SHOW=1 bash docs/ops/scripts/precontrole.sh
dump avant-notification-t3; ids > "$D/n3-ids-avant.txt"; amonts > "$D/n3-amonts-avant.txt"; outbox
for s in api web board notification; do
  docker tag "$(docker inspect taskora-$s-1 --format '{{.Image}}')" "taskora-$s:avant-notif-t3"
done
git fetch origin && git checkout --detach <commit de main à déployer>
# construction sous le verrou Docker partagé
docker compose --profile board --profile notification build api web board notification

# 1. notification (pas encore appelée par board)
$NC up -d --no-deps notification
# 2. api avec le second secret
docker compose up -d --no-deps api
# 3. web avec l'emplacement 8088 ; l'amont T3 doit rester à api:80
docker compose up -d --no-deps web
amonts | grep '^NOTIFICATION_'
# 4. sondes SANS écriture (le secret reste dans le conteneur)
for base in http://api:80 http://notification:8080 http://web:8088; do
  docker compose exec -T api sh -c 'curl -s -m 10 -w " %{http_code}\n" -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_NOTIFICATION" -d "{}" "$1/internal/notifications"' sh "$base"
done
#    attendu trois fois : « Le champ "eventId" est obligatoire. » 400. 401 ou 404 : ARRÊT, board non recréé.
# 5. l'utilisateur pose NOTIFICATION_INTERNAL_URL, puis recréation unique de board
docker compose --profile board up -d --no-deps board
# 6. une action réelle de recette (commentaire sur une carte assignée au second compte)
outbox
# 7. référence V-N, puis bascule
mkdir -p -m 700 "$D/verify-notif-t3"; chmod 777 "$D/verify-notif-t3"
$NC run --rm --no-deps -T -v "$D/verify-notif-t3:/verify" notification --notification.verify=baseline --notification.verify.baseline-file=/verify/baseline.json
sonde_start n3 /api/health /api/boards /api/notifications/unread-count
date -u +%Y-%m-%dT%H:%M:%SZ   # T0
time docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=notification:8080
amonts
```

## 5. Contrôles

| Après | Attendu | Sinon |
|---|---|---|
| 1 à 3 | `healthy`, seul le service visé a changé (`ids`), `NOTIFICATION_T3_UPSTREAM=api:80` | corriger ou revenir à l'image `avant-notif-t3` |
| 4 | trois fois 400 | arrêt |
| 5, 6 | `board` `healthy` ; notification visible ; `outbox` : `PENDING = 0`, `FAILED` sans hausse | retour complet (§6) |
| 7, T0+1 min | action réelle : notification visible et bannière reçue ; journal de `web` : `POST /internal/notifications` en 200 vers le port 8080 ; 0 × 5xx ; `verify=check` code 0 ; `sonde_stop; sonde_bilan n3` | retour de l'amont (§6) |
| surveillance | `verify=check` (V-N5, V-N6), `FAILED` de l'outbox, 401/403 des services push dans les journaux de `notification` (`push refusé status=`) | retour de l'amont ; une hausse des échecs push seule n'impose pas le retour (T3-7), sauf 401/403 ou échecs sur plusieurs hôtes |

`verify=check` : même commande que la référence, avec `--notification.verify=check`.

## 6. Retour arrière

**Bascule (cas normal)** : une commande, rien d'autre. `board` n'est pas recréé, `notification` reste en marche et son relais vide la file (quelques secondes pour les lignes dues, 21 min au plus pour les nouveaux essais).

```bash
docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80
amonts
```

**File** (seulement si le service doit s'arrêter ou si les bannières en attente sont fautives, T3-5) ; jamais par `exec` :

```bash
$NC run --rm --no-deps -T notification --notification.push-drain=send
# abandon : relais arrêté AVANT (stop du service)
$NC stop notification && $NC run --rm --no-deps -T notification --notification.push-drain=abandon
```

**Interdits tant que `board` utilise le nouveau secret** : remettre une image d'`api` ou de `web` antérieure aux étapes 2 et 3 (perte par 401, blocage par 404) ; recréer `notification` sans la surcouche egress.

**Retour complet** (seulement si l'étape 5 ou 6 échoue), dans cet ordre : amont T3 à `api:80` ; l'utilisateur retire `NOTIFICATION_INTERNAL_URL` ; `board` recréé (image `avant-notif-t3` si l'image est en cause) ; **ensuite seulement** `web` ou `api`. T3 se retire avant T2.

## 7. Questions ouvertes

1. **Surveillance** : pour board, une heure d'éveil plus un essai de l'utilisateur est décidé. La même règle vaut-elle pour notification T3 (au lieu de T0+1 min, T+1 h, T+4 h du §8 de l'ordre de travail) ? Recommandation : oui, avec `verify=check` à la fin de l'heure.
2. Seuil de la coupure de `board` en répétition : 30 s est une proposition de Manuel, non décidée.

## 8. Limites de la répétition

- Aucun service push n'y est joignable : elle prouve que le relais reprend et vide la file, **pas** la réception d'une bannière (couverte par `PushDeliveryIT` avec simulateur, puis par l'action réelle de l'étape 7).
- La surcouche egress n'y est pas attachée, volontairement.
- Elle part d'images construites depuis le même commit : elle ne rejoue pas le retour aux images `avant-notif-t3`.
