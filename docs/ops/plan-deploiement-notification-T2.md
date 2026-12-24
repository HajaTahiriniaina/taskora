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
- **Ce que la surcouche ouvre (votre accord est demandé)** : elle donne au conteneur `notification` un réseau non interne, donc **tout Internet, et sans doute ce Mac et votre réseau local**. Docker ne filtre pas les destinations par nom. La liste blanche des services push (et le filtre d'adresses) est faite par **l'application** elle-même (N-ADR-5) : c'est la seule restriction. La préparation affiche ce point avant d'agir et attend que vous tapiez `OUI`.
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

**Effet de cette ligne : il porte sur toutes les commandes `docker compose` lancées dans ce dossier**, pas seulement sur `notification`.

- Chaque commande (`up`, `run`, `build`, `ps`, `logs`, les scripts de go) lit ces fichiers : toute recréation de `notification` garde la sortie.
- Les autres services ne sont pas modifiés par la surcouche.
- La liste **remplace** le chargement automatique : un `docker-compose.override.yml` ne serait plus lu. S'il y en a un, ajoutez-le à la liste.
- Si un fichier listé manque (autre commit extrait dans ce dossier, fichier renommé), **toutes** les commandes compose du dossier échouent : retirez-le alors de la ligne.
- Une variable `COMPOSE_FILE` du terminal, ou l'option `-f`, prend le pas sur le `.env`.

## 3. Préparation (VAPID et sortie réseau)

```
DRY=1 bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/prep-notification-t2.sh
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/prep-notification-t2.sh
```
- **Portes** : pré-contrôle ; T1 sur `notification:8080`, T2 et T3 sur `api:80` ; porte « T1 conforme » (ci-dessous) ; VAPID valide et identique à Symfony ; image inchangée ; la simulation ne touche que `notification` ; votre `OUI` à l'ouverture réseau.
- **Terminal** : lancez la commande dans un terminal. En `DRY=1` aucune question n'est posée (le script dit ce qui sera demandé) ; sans terminal, il s'arrête à la première question.
- **Déjà préparée** : si la sortie est attachée et que le conteneur porte les clés et le sujet du `.env`, le script écrit `PREPARATION T2 DEJA FAITE` et ne recrée rien.
- **Effet** : seul `notification` est recréé, même image. Pendant environ 1 min, les routes de notifications (T1) répondent 502 : le compteur de la cloche ne se met pas à jour. Aucune clé d'amont n'est changée.
- **Contrôles** : santé, seul conteneur changé, réseau de sortie attaché, ouverture TCP vers `fcm.googleapis.com:443` (aucune donnée envoyée), clé du conteneur, T1 toujours servie par `notification`, 0 `ERROR`.
- **Après la préparation**, ne relancez pas `check-notification.sh` (T1) : il compte depuis la bascule de T1 et verrait ces 502 comme des erreurs. Le contrôle de T2 (§5) prend le relais.
- **Retour automatique** au premier rouge ou à toute interruption : configuration d'avant, **relevée sur le conteneur en service** (fichiers compose qui l'ont créé, réseau de sortie attaché ou non, clés absentes ou celles du `.env`). Le script refuse de partir d'un conteneur qui porte d'autres valeurs VAPID, qu'il ne saurait pas rétablir. Un Ctrl-C pendant la recréation elle-même prend effet quand elle est finie (quelques secondes). Si la santé ne revient pas, T1 est renvoyée sur `api:80`.

### La porte « T1 conforme »

Elle juge l'état présent, **pas toute la période depuis la bascule de T1**. La préparation et la bascule l'exigent :

1. T1 routée vers `notification:8080` et servie par `notification-service`.
2. Les traces de l'essai de T1 depuis son T0 dans le journal de `web` (marquer lue, tout lire, supprimer). Si le journal ne remonte plus jusqu'à la bascule (conteneur `web` recréé, rotation), le script demande de taper `OUI` pour confirmer que **vous** avez vu `CONTROLE essai : CONFORME`.
3. Sur la dernière heure (sans remonter avant la bascule de T1 ni avant la recréation faite par la préparation) : 0 réponse 5xx et 0 `ERROR`.
4. `verify=check` de `notification` sans erreur, contre la référence de T1. Si seuls `V-N4` ou `V-N5` montent, la hausse est affichée et demande `OUI`. Toute autre hausse arrête.

Un arrêt de cette porte ne demande **pas** de revenir sur T1 : transmettez la sortie du script. La bascule exige en plus `V-N4` à 0 dans sa propre référence (§4) : une hausse de `V-N4` acceptée ici arrêtera la bascule, avant toute commutation.

## 4. Bascule T2

```
DRY=1 bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/go-notification-t2.sh
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/go-notification-t2.sh
```
- **Portes** : pré-contrôle, amonts exacts, porte « T1 conforme » (§3, avec les mêmes questions `OUI` le cas échéant), répétition de T2 (`REPETITION_T2=REUSSIE`), image avec T2, droits, sortie ouverte, clés identiques à Symfony (comparées par empreintes), board conforme (`check-t2.sh t5`) sur la dernière heure.
- **Bascule** : dump horodaté, référence `verify` (V-N1, N2, N3, N4, N6 à 0), sondes, une seule clé.
- **Contrôles à chaud** (environ 1 min) : amonts et conteneurs inchangés par ailleurs, `401` sans jeton, « Ressource introuvable. » sur un chemin inconnu, sondes, 0 × 5xx, 0 `ERROR`, `FAILED=0`, aucun refus 401/403 d'un service push, `verify` code 0. Rouge ou interruption : retour sur `api:80`, qu'un second Ctrl-C ou la fermeture du terminal n'interrompent pas.
- **`.env` racine** (vous seul) : `NOTIFICATION_T2_UPSTREAM=notification:8080` après la bascule.

## 5. Essai réel (environ 5 min, un compte, deux navigateurs)

Utilisez Chrome sur ce Mac, sur `http://localhost:8080` ou `http://127.0.0.1:8080` (ailleurs en `http`, le navigateur interdit les notifications). Pour le second « appareil » : un autre navigateur (Firefox) ou un second profil Chrome, connecté au même compte. Pas de fenêtre privée. macOS doit autoriser les notifications du navigateur (Réglages Système, Notifications).

1. Dans le premier navigateur, ouvrez **Profil**, partie « Notifications du navigateur ». Cliquez **Activer les notifications** et acceptez. Si elles sont déjà actives, cliquez d'abord **Désactiver**, puis **Activer les notifications**.
2. Cliquez **Envoyer un test**. Une bannière « Les notifications sont activées sur cet appareil » apparaît.
3. Dans le second navigateur, ouvrez **Profil** et activez aussi les notifications. La liste « Appareils qui reçoivent vos notifications » montre deux appareils.
4. **Fermez d'abord le second navigateur** (quittez-le, pas seulement l'onglet). Puis revenez au premier, rechargez la page, et sur la ligne de **l'autre** appareil cliquez l'icône « Ne plus notifier cet appareil ». La ligne disparaît. (La même icône sur « cet appareil » revient à désactiver.) Un navigateur qui a activé les notifications **se réabonne de lui-même** quand on le recharge ou le rouvre : s'il reste ouvert, son appareil peut réapparaître. Ce n'est pas une panne. Pour l'arrêter sur ce navigateur, on y clique **Désactiver**.
5. Cliquez **Désactiver**. L'appareil disparaît de la liste.
6. Cliquez **Activer les notifications** pour rester abonné.

**Notez au compte rendu de la bascule** que vous avez vu la bannière de test (heure, navigateur) : aucun journal ne le montre, c'est votre observation qui fait foi.

Puis :
```
bash /Users/macos/Sites/wt-notif-t2/docs/ops/scripts/check-notification-t2.sh essai
```
Il exige depuis la bascule : une activation, un test réussi, une désactivation et le retrait d'un autre appareil. S'il manque un geste : `ESSAI INCOMPLET` (code 2, sans commande de retour).

**Arrêt et retour arrière** : message « Le service de notification du navigateur a refusé le message », bannière absente alors que le test a réussi avec les notifications macOS autorisées, appareil retiré qui réapparaît alors que son navigateur est resté fermé, ou `NON CONFORME`.

**Ce que T2 permet de voir avant T3** : la liste des appareils, l'activation, la désactivation, le retrait et **la bannière de test**, seule bannière envoyée par `notification-service`. Les bannières d'événements réels (assignation, commentaire, ajout à un tableau) restent envoyées par Symfony jusqu'à T3 : en recevoir une après la bascule (il faut un second compte) montre que Symfony relit les abonnements écrits par le nouveau service, rien de plus sur celui-ci.

**Hausse de V-N5** (`doublons_5s`) : les notifications sont encore créées par Symfony ; deux actions identiques à moins de 5 s la font monter. Si seul ce compteur monte et que tout le reste est vert, c'est de l'usage : le noter au compte rendu et décider avec Paul.

## 6. Retour arrière

L'ordre est imposé : **T2 avant T1**.

```
cd /Users/macos/Sites/TrelloScoplan && docker compose exec -T web taskora-upstream set NOTIFICATION_T2_UPSTREAM=api:80
```
Puis, dans le `.env` racine (vous seul) : `NOTIFICATION_T2_UPSTREAM=api:80`.

**Sortie réseau perdue après la bascule** (test d'envoi refusé, `réseau de sortie non attaché à notification` au contrôle) : `notification` a été recréé sans la surcouche. La préparation ne se relance pas avec T2 basculée. Rendre la sortie (même image, clés du `.env`, 502 d'environ 1 min sur les notifications) :
```
cd /Users/macos/Sites/TrelloScoplan && COMPOSE_FILE=docker-compose.yml:docker-compose.notification-egress.yml docker compose --profile notification up -d --no-deps --no-build notification
```
Puis vérifiez la ligne `COMPOSE_FILE` du `.env` (§2), sinon la prochaine recréation la retire de nouveau.

Retirer aussi la préparation (facultatif, seulement avec T2 sur `api:80` ; 502 d'environ 1 min sur les notifications) : retirer d'abord `NOTIFICATION_VAPID_*` et la surcouche de `COMPOSE_FILE` du `.env`, puis
```
cd /Users/macos/Sites/TrelloScoplan && COMPOSE_FILE=docker-compose.yml docker compose --profile notification up -d --no-deps --no-build notification
```

## 7. Répétition

[rehearsal-notification-t2.sh](scripts/rehearsal-notification-t2.sh), en CI (`rehearsal-notification-t2.yml`), service push simulé. Compte rendu : [24/12/2026](../reviews/2026-12-24-repetition-notification-t2.md).

## 8. Passes `compat` de T2 (D-NOTIF-T2-5)

Condition de bascule tenue : les passes NT1-T2 sont dans `notification-compat.yml` (PR #72) et vertes sur la dernière PR qui a changé les tests du service (#86, commit `14504e0`, run `51349236197`). Aucun fichier de `services/` n'est modifié par ce plan.
