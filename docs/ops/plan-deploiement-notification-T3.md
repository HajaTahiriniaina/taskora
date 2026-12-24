# Plan : bascule de notification T3 (création interne et envoi push) et retour arrière

Auteur : Manuel, 24/12/2026. Statut : **plan, rien n'est lancé en production**. Références : [ordre de travail T3](../specs/phase-5-notification-workorder-t3.md) (§2.3, §8, SC-NOTIF-039), [enchaînement des bascules](plan-enchainement-bascules.md), [décisions](../specs/decisions.md) (T3-1 à T3-7, D-SURV-ESSAI), [plan T2](plan-deploiement-notification-T2.md). Un go de l'utilisateur est requis ; en mode automatique refusé, il lance lui-même le script.

**Tranche conforme** (D-SURV-ESSAI) : contrôles à chaud verts, essai réel, puis `check` complet vert. Aucune attente fixe.

## 0. Ce que la bascule change

- `board` envoie ses notifications à l'adresse fixe `http://web:8088/internal/notifications` avec un secret dédié ; nginx les relaie vers `api:80` (Symfony) ou `notification:8080` selon `NOTIFICATION_T3_UPSTREAM`.
- La bascule et le retour sont un rechargement de nginx. Aucune migration de base, aucun `GRANT`, aucun conteneur recréé : tout ce qui recrée est dans le déploiement commun.
- Risque principal : un 401 (secret mal posé) est **définitif** pour l'outbox de `board` (`FAILED`, notification perdue). D'où les sondes, **avant** de recréer `board`, puis de nouveau dans les portes du script.

## Besoins du déploiement commun

DC pose tout ce qui suit, **sans rien router** (`NOTIFICATION_T3_UPSTREAM=api:80`).

**Images** (commit gelé de `main`, étiquettes de retour avant) : `api` (second secret accepté sur `/internal/notifications`), `web` (emplacement 8088 `location = /internal/notifications`), `board` (`NOTIFICATION_INTERNAL_URL`, limite de 1024 Mio déployée avec l'image), `notification` (création interne et relais des bannières). `converter`, `database`, `identity` : rien pour T3. `jwt-public` et `db-init` : rien de nouveau pour T3 (droits de `notification` posés depuis T0, contrôlés par le script).

**Variables du `.env` racine** (l'utilisateur seul ; à poser avant DC) :

| Variable | Valeur | Remarque |
|---|---|---|
| `INTERNAL_SECRET_BOARD_TO_NOTIFICATION` | secret (commande ci-dessous) | au moins 32 caractères, distinct de tous les autres, jamais la valeur d'exemple ; la même pour `api`, `board`, `notification` |
| `NOTIFICATION_INTERNAL_URL` | `http://web:8088` | sans elle, `board` appelle Symfony directement et la bascule n'a aucun effet. Elle ne prend effet qu'à la recréation de `board` : toujours `--no-deps`, et `board` en dernier |
| `COMPOSE_FILE` | inchangé depuis T2 | doit contenir `docker-compose.notification-egress.yml` |
| `NOTIFICATION_VAPID_PUBLIC_KEY`, `_PRIVATE_KEY`, `_SUBJECT` | inchangées depuis T2 | ne jamais les retirer tant que la file n'est pas vide |
| `NOTIFICATION_PUSH_RELAY_ENABLED` | absente | défaut `true` |

Générer le secret **sans l'afficher** (ne fait rien s'il est déjà posé) :

```bash
cd /Users/macos/Sites/TrelloScoplan && if grep -q '^INTERNAL_SECRET_BOARD_TO_NOTIFICATION=.' .env; then echo "déjà posé"; else (umask 077; printf '\nINTERNAL_SECRET_BOARD_TO_NOTIFICATION=%s\n' "$(openssl rand -hex 32)" >> .env) && echo "posé"; fi
```

S'il était déjà posé avec la valeur d'exemple, `go-notification-t3.sh` le refuse (comparaison d'empreintes) : remplacer la ligne à la main avant DC.

**Ordre et sondes sans écriture** (§8, étapes 1 à 6 ; `NC="docker compose --profile board --profile notification"`, `COMPOSE_FILE` du `.env`) :

1. `$NC up -d --no-deps notification` (surcouche egress ; pas encore appelée).
2. `$NC up -d --no-deps api`. L'entrée du conteneur lance `doctrine:migrations:migrate` : vérifier qu'aucune migration non voulue n'est en attente.
3. `$NC up -d --no-deps web` (tout le site coupé quelques secondes ; amonts conservés) ; `taskora-upstream show` : `NOTIFICATION_T3_UPSTREAM=api:80`.
4. **Emplacements 8088 et sondes** : `POST {}` avec le nouveau secret, depuis `api`, vers les trois adresses. Trois fois **400** « Le champ "eventId" est obligatoire. » ; 401 (secret) ou 404 (image, emplacement) : **arrêt, `board` non recréé**.

```bash
for base in http://api:80 http://notification:8080 http://web:8088; do
  docker compose exec -T api sh -c 'curl -s -m 10 -w " %{http_code}\n" -H "Content-Type: application/json" -H "X-Internal-Secret: $INTERNAL_SECRET_BOARD_TO_NOTIFICATION" -d "{}" "$1/internal/notifications"' sh "$base"
done
```

5. `$NC up -d --no-deps board`, une seule fois ; l'outbox garde les messages pendant la coupure.
6. Une action réelle : commentaire sur une carte assignée à un autre compte ; notification visible ; outbox `PENDING = 0`, `FAILED` sans hausse.

**À écrire par le script de DC** : l'instant de fin dans `~/taskora-backups/bascule-notification/dc-fin.txt` (`date -u +%Y-%m-%dT%H:%M:%SZ`). La porte « 0 × 5xx » de T3 part de là, pour ne pas compter les 502 des recréations (sans le fichier : dernier démarrage de `web`, `api`, `board`, `notification` plus 90 s).

**Interdits après DC** (tant que `board` utilise le nouveau secret) : une image d'`api` ou de `web` antérieure (perte par 401, blocage par 404) ; `notification` sans la surcouche egress.

## 1. Prérequis

DC fait ; T2 basculée et essayée ; aucune autre tranche en cours de bascule (D-NOTIF-9) ; compte rendu de répétition `REPETITION_T3=REUSSIE` dans `docs/reviews/` ; deux comptes A et B, B avec les notifications de son navigateur activées, un tableau de recette.

## 2. Commandes de l'utilisateur

Depuis `/Users/macos/Sites/TrelloScoplan`, à jour du commit déployé :

```bash
DRY=1 bash docs/ops/scripts/go-notification-t3.sh   # portes seulement
bash docs/ops/scripts/go-notification-t3.sh         # bascule (environ 5 min)
# puis NOTIFICATION_T3_UPSTREAM=notification:8080 dans le .env, essai, et :
bash docs/ops/scripts/check-notification-t3.sh essai
```

Le script peut demander `OUI` : DC recrée `web`, dont le journal ne garde plus les traces de l'essai de T2.

## 3. Ce que fait `go-notification-t3.sh`

Portes (arrêt sans rien commuter) : pré-contrôle ; amonts attendus ; T2 servie et essayée ; compte rendu (dispense explicite `SANS_REPETITION=1`) ; droits du compte, secret identique dans `api`, `board`, `notification`, adresse de `board`, relais actif, trois sondes 400 ; sortie réseau et clés VAPID ; au moins un appel de `board` servi par `api` via 8088 depuis DC (sinon : faire l'action de l'étape 6) ; outbox 0/0, 0 × 5xx et 0 `ERROR`, état de board (`check-t2.sh t5`). Puis sauvegarde, relevés, référence `verify=baseline`, bascule, 60 s de sondes, contrôles à chaud : seul cet amont a changé, aucun conteneur changé, sonde 400 par 8088 servie par `notification`, `check-notification-t3.sh chaud`. Un rouge ou une interruption (Ctrl-C, terminal fermé) remet `api:80`.

**Aucune perte, aucun doublon** : l'outbox rejoue un message avec le même `eventId`, que Symfony et `notification` notent dans la même table `internal_event_receipt`.

## 4. Essai

A assigne B à une carte où il ne l'est pas encore, la commente, puis la déplace dans une autre liste. B voit les trois notifications et reçoit les bannières. `check-notification-t3.sh essai` contrôle : les trois gestes dans le journal de `web`, au moins trois appels de `board` servis par `notification`, les trois types créés depuis T0, au moins un envoi terminé et un appareil servi par un service push. Code 0 : conforme ; 2 : essai incomplet (finir et relancer) ; 1 : rouge.

## 5. Retour arrière

Une commande, rien d'autre ; `board` n'est pas recréé, `notification` reste en marche et son relais vide la file (quelques secondes pour les lignes dues, 21 min au plus pour les nouveaux essais) :

```bash
docker compose exec -T web taskora-upstream set NOTIFICATION_T3_UPSTREAM=api:80
```

Puis `NOTIFICATION_T3_UPSTREAM=api:80` dans le `.env`. T3 se retire avant T2 et T1. Refus d'un service push : pas de retour en soi (D-NOTIF-T3-7), sauf 401/403 ou échecs sur plusieurs hôtes.

**File** (seulement si le service doit s'arrêter ou si les bannières en attente sont fautives, T3-5), jamais par `exec` :

```bash
docker compose --profile notification run --rm --no-deps -T notification --notification.push-drain=send
# abandon : relais arrêté AVANT
docker compose --profile notification stop notification && docker compose --profile notification run --rm --no-deps -T notification --notification.push-drain=abandon
```

**Retour complet** (seulement si DC échoue à l'étape 5 ou 6), dans cet ordre : amont T3 à `api:80` ; l'utilisateur retire `NOTIFICATION_INTERNAL_URL` ; `board` recréé ; ensuite seulement `web` ou `api`.

## 6. Répétition (SC-NOTIF-039)

`docs/ops/scripts/rehearsal-notification-t3.sh`, en CI seulement (workflow `rehearsal-notification-t3`, trois passages) : pile d'avant T3, étapes de DC, vrais scripts de bascule et de contrôle, une action par seconde, panne du service push simulé, retour, seconde bascule, Ctrl-C, `notification` arrêtée, rejeu de tous les événements sur les deux serveurs.

Limites : service push simulé ; pile partant des images du commit joué (le passage des images en production aux nouvelles relève de la répétition de DC).

## 7. SC-NOTIF-003 (catalogue des déclencheurs)

Tests existants qui le couvrent sans porter l'identifiant (board-service, message écrit dans l'outbox) :

| Type | Test |
|---|---|
| `board_invite`, `member_joined` | `NotificationOutboxIT#addMemberNotifications` |
| `board_invite` (inscription d'un invité) | `ClaimInvitationsIT#notifications` |
| `member_removed` | `RemoveMemberIT#notification` |
| `card_assigned`, `card_moved`, `card_due` | `CardNotificationOutboxIT#assignMoveDue` |
| `card_comment` | `CommentNotificationOutboxIT#recipientsInContractOrder` ; `T4MirrorCompatibilityTest` |

Côté notification-service : `CreateNotificationsIT`, `T3MirrorCompatibilityTest` et `T3MirrorScopeTest` (création par `/internal/notifications`).

**Manque** : un test nommé SC-NOTIF-003 qui, pour chacun des sept types, va de l'action à la notification lue (type, destinataires, message, `boardId`, `cardId`) ; le délai « moins de 2 s » par type (la répétition ne le mesure que sur `card_comment`, au p95). À écrire par BackTesteur ; `services/` non modifié ici.
