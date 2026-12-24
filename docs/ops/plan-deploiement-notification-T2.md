# Plan notification-service : préparation, bascule de T2 (appareils push) et retour arrière

Auteur : Manuel (DevOps), 24/12/2026. Statut : **plan, rien n'est lancé** ; répétition réussie. Références : [ordre de travail T2](../specs/phase-5-notification-workorder-t2.md) §6, [cadrage](../specs/phase-5-notification-cadrage.md) §5, §7, [architecture](../architecture/notification-migration.md) §3, [demande CI](../ci/requests/notification-t2.md), [plan T1](plan-deploiement-notification-T1.md), D-SURV-ESSAI dans [decisions.md](../specs/decisions.md).

## 0. Ordre

T1 basculée, essayée et conforme → variables VAPID (§2) → préparation (§3) → bascule (§4) → essai réel puis contrôle (§5). T3 ne part qu'après.

## 1. Faits (lus dans le dépôt au 24/12/2026 ; la production n'a pas été interrogée)

- **Routes** : les 5 de `^/api/push(/.*)?$` (`GET /api/push`, `POST` et `DELETE /api/push/subscriptions`, `DELETE /api/push/devices/{id}`, `POST /api/push/test`), une clé : `NOTIFICATION_T2_UPSTREAM`. Le `web` de `a2b018a` les route déjà : rien à reconstruire ni recréer de ce côté.
- **Écritures** : la table partagée `taskora.push_subscription` seulement (ajout, rattachement à un autre compte, mise à jour des clés et du nom, date du dernier succès, suppression). Pas de `push_delivery` (T3). Aucune migration.
- **Retour arrière** : Symfony relit la même table. Les appareils ajoutés ou modifiés restent, ceux qui ont été retirés (par l'utilisateur, ou sur un 404/410 du service push pendant un test) restent retirés. Rien à convertir ni à restaurer. La préparation (clés et sortie) reste en place, sans effet tant que T2 est sur Symfony.
- **Droits en base** : aucun à ajouter. Le compte `notification` a depuis T0 `SELECT, INSERT, DELETE` sur `push_subscription` et `UPDATE (user_id, p256dh, auth, device, last_success_at)` ; `go-notification-t2.sh` le vérifie exactement. S'il manque : relancer l'étape d'initialisation existante (`docker compose --profile notification run --rm db-init`), après accord.
- **Image** : `go-notification-n2.sh` construit `services/` de `origin/main`, qui contient T1, T2 et T3. Aucune construction pour T2. La porte vérifie `401` sur `/api/push` (une image sans T2 ne sert pas ce chemin).
- **VAPID** : T2 en a besoin (clé publique servie par `GET /api/push`, envoi du test), pour `notification` seulement ; Symfony les a déjà par `backend/.env`. T3 les réutilise.
- **Sortie réseau** : nécessaire **dès T2** (`POST /api/push/test` appelle le service push du navigateur). Sans la surcouche `docker-compose.notification-egress.yml`, le service est sur un réseau interne et le test est refusé (400).
- **Board** (T1 à T5 sur `board:8080`) et les autres services : aucun changement.

## 2. Variables à poser (vous seul ; aucun agent ne lit de `.env`)

Dans le `.env` **racine** de `/Users/macos/Sites/TrelloScoplan`, avec **exactement** les valeurs `VAPID_*` de `backend/.env` :

```
NOTIFICATION_VAPID_PUBLIC_KEY=
NOTIFICATION_VAPID_PRIVATE_KEY=
NOTIFICATION_VAPID_SUBJECT=
```

Ne générez pas de nouvelles clés : tous les navigateurs abonnés deviendraient muets. La préparation refuse, sans rien toucher, une paire incohérente, une clé publique ou un sujet différents de ceux de Symfony. Elle compare des empreintes, sans afficher de valeur et sans jeton (elle remplace le `curl` avec un compte de recette de l'ordre de travail §6).

Si `api` n'a pas `VAPID_PUBLIC_KEY` dans son environnement, la préparation s'arrête : Web Push n'est sans doute pas configuré aujourd'hui (Q-N1), à trancher avant de continuer. Si `VAPID_SUBJECT` est vide des deux côtés, le sujet par défaut est envoyé et Apple peut le refuser (Q-N3).

Après la préparation, pour que la sortie survive à toute recréation de `notification`, ajoutez aussi au `.env` racine (si `COMPOSE_FILE` existe déjà, ajoutez seulement le second fichier) :

```
COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml
```

## 3. Préparation (VAPID et sortie réseau)

```
DRY=1 bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/prep-notification-t2.sh
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/prep-notification-t2.sh
```
- **Portes** : pré-contrôle ; T1 sur `notification:8080`, T2 et T3 sur `api:80` ; contrôle « essai » de T1 conforme ; VAPID valide et identique à Symfony ; image inchangée ; la simulation ne touche que `notification`.
- **Effet** : seul `notification` est recréé, même image. Pendant environ 1 min, les routes de notifications (T1) répondent 502 : le compteur de la cloche ne se met pas à jour. Aucune clé d'amont n'est changée.
- **Contrôles** : santé, seul conteneur changé, réseau de sortie attaché, ouverture TCP vers `fcm.googleapis.com:443` (aucune donnée envoyée), clé du conteneur, T1 toujours servie par `notification`, 0 `ERROR`.
- **Après la préparation**, ne relancez pas `check-notification.sh` (T1) : il compte depuis la bascule de T1 et verrait ces 502 comme des erreurs. Le contrôle de T2 (§5) prend le relais.
- **Retour automatique** au premier rouge ou à toute interruption : configuration d'avant (sans sortie ni clés). Si la santé ne revient pas, T1 est renvoyée sur `api:80`.

### La porte « T1 conforme »

`check-notification.sh` n'écrit aucune trace de son verdict. La préparation (ou la bascule) le lance donc elle-même et note le succès avec l'instant de la bascule T1 dans `~/taskora-backups/bascule-notification/t1-essai-conforme.txt`. La trace ne vaut que pour cette bascule. Si le contrôle n'est pas conforme : terminer l'essai de T1 ou traiter l'erreur. Une hausse de V-N4 ou V-N5 due à l'usage se lit comme au plan T1 §4.

## 4. Bascule T2

```
DRY=1 bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/go-notification-t2.sh
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/go-notification-t2.sh
```
- **Portes** : pré-contrôle, amonts exacts, T1 conforme, répétition de T2 (`REPETITION_T2=REUSSIE`), image avec T2, droits, sortie ouverte, clés identiques à Symfony, board conforme (`check-t2.sh t5`) sur la dernière heure, à partir de la dernière recréation de `notification`.
- **Bascule** : dump horodaté, référence `verify` (V-N1, N2, N3, N4, N6 à 0), sondes, une seule clé.
- **Contrôles à chaud** (environ 1 min) : amonts et conteneurs inchangés par ailleurs, `401` sans jeton, « Ressource introuvable. » sur un chemin inconnu, sondes, 0 × 5xx, 0 `ERROR`, `FAILED=0`, aucun refus 401/403 d'un service push, `verify` code 0. Rouge ou interruption : retour sur `api:80`, qu'un second Ctrl-C ou la fermeture du terminal n'interrompent pas.
- **`.env` racine** (vous seul) : `NOTIFICATION_T2_UPSTREAM=notification:8080` après la bascule.

## 5. Essai réel (environ 5 min, un compte, deux navigateurs)

Utilisez Chrome sur ce Mac, sur `http://localhost:8080` ou `http://127.0.0.1:8080` (ailleurs en `http`, le navigateur interdit les notifications). Pour le second « appareil » : un autre navigateur (Firefox) ou un second profil Chrome, connecté au même compte. Pas de fenêtre privée. macOS doit autoriser les notifications du navigateur (Réglages Système, Notifications).

1. Dans le premier navigateur, ouvrez **Profil**, partie « Notifications du navigateur ». Cliquez **Activer les notifications** et acceptez. Si elles sont déjà actives, cliquez d'abord **Désactiver**, puis **Activer les notifications**.
2. Cliquez **Envoyer un test**. Une bannière « Les notifications sont activées sur cet appareil » apparaît.
3. Dans le second navigateur, ouvrez **Profil** et activez aussi les notifications. La liste « Appareils qui reçoivent vos notifications » montre deux appareils.
4. Revenez au premier navigateur, rechargez la page, et sur la ligne de **l'autre** appareil cliquez l'icône « Ne plus notifier cet appareil ». La ligne disparaît. (La même icône sur « cet appareil » revient à désactiver.)
5. Cliquez **Désactiver**. L'appareil disparaît de la liste.
6. Cliquez **Activer les notifications** pour rester abonné.

Puis :
```
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/check-notification-t2.sh essai
```
Il exige depuis la bascule : une activation, un test réussi, une désactivation et le retrait d'un autre appareil. S'il manque un geste : `ESSAI INCOMPLET` (code 2, sans commande de retour).

**Arrêt et retour arrière** : message « Le service de notification du navigateur a refusé le message », bannière absente alors que le test a réussi avec les notifications macOS autorisées, appareil qui réapparaît, ou `NON CONFORME`.

**Ce que T2 permet de voir avant T3** : la liste des appareils, l'activation, la désactivation, le retrait et **la bannière de test**, seule bannière envoyée par `notification-service`. Les bannières d'événements réels (assignation, commentaire, ajout à un tableau) restent envoyées par Symfony jusqu'à T3 : en recevoir une après la bascule (il faut un second compte) montre que Symfony relit les abonnements écrits par le nouveau service, rien de plus sur celui-ci.

**Hausse de V-N5** (`doublons_5s`) : les notifications sont encore créées par Symfony ; deux actions identiques à moins de 5 s la font monter. Si seul ce compteur monte et que tout le reste est vert, c'est de l'usage : le noter au compte rendu et décider avec Paul.

## 6. Retour arrière

L'ordre est imposé : **T2 avant T1**.

```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=api:80
```
Puis, dans le `.env` racine (vous seul) : `NOTIFICATION_T2_UPSTREAM=api:80`.

Retirer aussi la préparation (facultatif, seulement avec T2 sur `api:80` ; 502 d'environ 1 min sur les notifications) : retirer d'abord `NOTIFICATION_VAPID_*` et la surcouche de `COMPOSE_FILE` du `.env`, puis
```
cd /Users/macos/Sites/TrelloScoplan && COMPOSE_FILE=docker-compose.yml docker compose --profile notification up -d --no-deps --no-build notification
```

## 7. Répétition

[rehearsal-notification-t2.sh](scripts/rehearsal-notification-t2.sh), en CI (`rehearsal-notification-t2.yml`), service push simulé. Compte rendu : [24/12/2026](../reviews/2026-12-24-repetition-notification-t2.md), trois passages verts sur `88b0320`.

## 8. Passes `compat` de T2 (D-NOTIF-T2-5)

Condition de bascule tenue : les passes NT1-T2 sont dans `notification-compat.yml` (PR #72) et vertes sur la dernière PR qui a changé les tests du service (#86, commit `14504e0`, run `51349236197`). Aucun fichier de `services/` n'est modifié par ce plan.
