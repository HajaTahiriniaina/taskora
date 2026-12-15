# notification-service : étape 0 de BackAli (phase 5, tranche T0)

Auteur : BackAli, 14/12/2026. Branche : `feat/notification-t0` (depuis `origin/main` `a13659d`).
Ce document complète le [cadrage de Paul](../specs/phase-5-notification-cadrage.md), qui reste dans `docs/specs/` et n'est **pas** modifié ici. Il contient : la vérification des faits NF1–NF26 et des écarts EN1–EN8 (§1), le résultat de la lecture d'EN1 et sa reproduction (§2), les droits exacts du compte MariaDB `notification` (§3), la liste fermée de l'oracle PHP (§4) et la liste des divergences voulues que les tests doivent porter (§5).
ADR : [backend-hexagonal.md](backend-hexagonal.md) §12 (N-ADR-1 à N-ADR-8). Contrats : [notification-service.yaml](../contracts/openapi/notification-service.yaml), [notification-service.internal.yaml](../contracts/openapi/notification-service.internal.yaml). CI : [backend.md](../ci/requests/backend.md), section « notification-service ». Ordre de travail : [phase-5-notification-workorder-t0.md](../specs/phase-5-notification-workorder-t0.md).
Décisions appliquées : D-NOTIF-1 à 6 = a ; D-NOTIF-7 = a (EN1 à EN7 corrigés dans notification-service ; EN1 et EN2 corrigés aussi dans Symfony au déploiement d'`api`, **hors T0**) ; D-NOTIF-8 à 10 ouvertes ([decisions.md](../specs/decisions.md), section du 11/12/2026).
Aucun secret, aucune valeur de `.env`, aucune donnée personnelle. Aucune clé VAPID réelle : les seules clés citées sont générées par les tests ou par l'oracle.

## 1. Vérification des faits (NF1–NF26, EN1–EN8)

### 1.1 Méthode
- Lecture du code de `main` (`a13659d`) : `backend/src` (contrôleurs, entités, services, abonné, commande), `backend/migrations`, `backend/config/services.yaml`, `backend/composer.lock`, `docker-compose.yml`, `frontend/src/app/core/notification.service.ts`.
- Lecture **dans l'image** `taskora-api:latest` (ID `cbe04895d6f2`), en lecture seule, par des conteneurs jetables `--network none` sans variable d'environnement, sous le verrou Docker :
  - code de `minishlink/web-push` v11.0.0 (`/app/vendor/minishlink/web-push/src/*.php`), `spomky-labs/base64url`, `guzzlehttp/guzzle` (`Client::sendRequest`) et `symfony/http-kernel` (`RequestAttributeValueResolver`) ;
  - sha256 des 11 sources gardées : **identiques** à `backend/` du worktree (`Notifier.php`, `PushSender.php`, `PushController.php`, `NotificationController.php`, `InternalNotificationController.php`, `Presenter.php`, `ApiController.php`, `Entity/Notification.php`, `Entity/PushSubscription.php`, `composer.lock`, `Trash.php`) ; PHP 8.4.28, `date.timezone = Europe/Paris`.
- Quelques sondes exécutées avec le **vrai** code de l'image (`PushSender::isAllowedEndpoint`, `parse_url`, conversion Doctrine des `DATETIME`) pour trancher les points de lecture douteux. Ce ne sont pas des sorties d'oracle : l'oracle reste à produire par BackTesteur (§4).
- Ni base, ni pile `taskora` ou `taskora-e2e`, ni service push appelés.

### 1.2 Faits confirmés tels quels
NF1, NF2, NF5, NF7, NF8, NF11, NF14, NF15, NF16, NF20, NF25 et NF26 sont confirmés. NF4, NF9 et NF12 ne se vérifient pas dans `backend/` (mesure, board-service) : ils sont repris sans changement.

### 1.3 Corrections et compléments (signalés à Paul ; le cadrage n'est pas modifié)

| Réf. | Nature | Constat (source) | Effet |
|---|---|---|---|
| C-NF3 | complément | `received_at` est écrit par `new \DateTimeImmutable()`, donc à l'heure murale de Paris (`InternalEventReceipt::__construct`) | notification-service écrit `received_at` par `LegacyClock` (N-ADR-8) |
| C-NF10 | complément | (a) les présences sont contrôlées dans l'ordre `eventId`, `type`, `actorId`, `recipientIds`, `message`, puis les validités dans l'ordre `eventId`, `type`, `actorId`, `recipientIds`, `message`, `boardId`, `cardId` ; la première erreur l'emporte. (b) `recipientIds` objet JSON → invalide (`json_decode` sans tableau associatif donne un `stdClass`). (c) Le décompte de 500 se fait **avant** le dédoublonnage. (d) `actorId` d'un compte inexistant → `actor_id` NULL, et l'exclusion de l'acteur ne s'applique plus (sans effet, ce compte n'existe pas). (e) `created` = nombre de destinataires retenus (inconnus, acteur et doublons retirés). (f) Le reçu n'est inséré qu'au `flush` final ; la recherche préalable n'est pas verrouillante, la course est absorbée par la clé primaire (1062) ou par 1020 | règles d'entrée de `NotificationRequestedRules` (SC-NOTIF-015) ; ordre exact des messages |
| C-NF10-EN9 | **nouvel écart proposé (EN9)** | l'expression UUID se termine par `$` : un `eventId` suivi de `\n` est accepté, mis en minuscules, puis l'insertion dans `CHAR(36)` échoue en mode strict (1406, non transitoire) → **500**. board-service n'envoie jamais un tel identifiant | notification-service : ancrage strict `\z` → 400 `Le champ "eventId" est invalide.` Proposé dans la famille EN6 (D-NOTIF-7 = a) ; à confirmer par Paul |
| C-NF13 (EN4) | **correction** | `{id}` non numérique : Symfony 8.1.12 (`RequestAttributeValueResolver`) convertit la valeur comme PHP et répond **404** `{"error":"The value for the \"id\" route parameter is invalid."}` (pas 500) ; `"06"` → 6, `" 6"` → 6, `"-1"` et `"0"` → recherche puis 404 `Ressource introuvable.` ; un dépassement d'entier → 404 avec le même message anglais. Un `%2F` dans `{id}` ne correspond à aucune route : 404 `No route found for "…"`, avant même l'authentification | divergence EN4 inchangée (404 `Ressource introuvable.` pour tout id non entier positif) ; le miroir de T1 compare le message |
| C-NF17 | complément, **réponse à Q-T0-2** | `created_at` lu par Doctrine (`DateTimeImmutable::createFromFormat`, fuseau Paris) : heure ambiguë d'octobre `2026-10-25 02:30:00` → `2026-10-25T02:30:00+01:00` (**décalage le plus récent**, heure d'hiver) ; heure inexistante de mars `2026-03-29 02:30:00` → `2026-03-29T03:30:00+02:00` (décalée en avant). Sonde sur l'image, confirmée pour 02:00:00 et 02:59:59 | N-ADR-8 : `withLaterOffsetAtOverlap()`, comme `AttachmentView` d'attachment-service (oracle O12 d'attachment). **Signalé à Paul** : B-ADR-11 point 1 écrit « `withEarlierOffsetAtOverlap()` (comportement de PHP) » et `LegacyClockTest#ambiguousOctoberHour` de board attend `+02:00` : c'est l'inverse de PHP. Hors T0 de notification (board-service intouchable) |
| C-NF18 | **correction** | `minishlink/web-push` v11.0.0 s'appuie sur **PSR-18** : le `GuzzleHttp\Client` de `PushSender` est utilisé par `sendRequest`, qui impose `allow_redirects = false` et `http_errors = false`. L'envoi est **séquentiel** (`flush()` envoie une requête après l'autre) ; `batchSize 200` ne fait que découper le chiffrement en lots. En-têtes envoyés : `Content-Type: application/octet-stream`, `Content-Encoding: aes128gcm`, `Content-Length`, `TTL: 86400`, `Urgency: normal`, `Authorization: vapid t=<JWT>, k=<clé publique>` ; ni `Topic` ni `Crypto-Key`. Remplissage automatique à **2 820 octets** de texte clair. JWT : `exp = time() + 43200` (**12 h**). Détail dans N-ADR-4 | N-ADR-3, N-ADR-4 |
| C-NF19 | complément | `VAPID::validate` décode les clés par `Base64Url::decode` (`base64_decode(strtr($k, '-_', '+/'), true)`) : la base64 **standard** (`+/=`) est donc acceptée ; seules les longueurs (65 et 32 octets) sont contrôlées. Ni la cohérence de la paire, ni le préfixe `0x04`, ni la forme du sujet ne sont vérifiés (`isset` seulement). Une clé invalide lève `ErrorException` dans `new WebPush` (`PushSender::client`), **hors** du `try` : à `kernel.terminate`, l'exception remonte (bannières perdues, journal de Symfony) ; dans `sendNow`, `POST /api/push/test` répond **500**. `GET /api/push` continue d'afficher `configured: true` | divergences voulues N-DV-4 et N-DV-5 (§5) ; SC-NOTIF-016 |
| C-NF21 | complément | (a) carte sans tableau (`cardId` sans `boardId`) → `url` `/boards`, `tag` `card-{c}` ; (b) `title` = `$board?->getTitle() ?? 'Taskora'` : un titre vide resterait vide ; (c) `JSON_UNESCAPED_UNICODE` laisse PHP échapper U+2028 et U+2029 (` `, ` `) ; (d) `member_removed` est envoyé par board-service **sans** `boardId` (board-service.internal.yaml) : titre `Taskora`, URL `/boards` | jeu **P** (§4.3) |
| C-NF22 | **correction** | (a) Avec PSR-18, une erreur de transport (délai, connexion refusée, TLS) ne lève **pas** d'exception : elle donne un rapport en échec dont la raison est le message de Guzzle, qui contient l'**URL complète** de l'endpoint, journalisé en `WARN` `Web Push refusé : …`. Une réponse ≥ 400 donne pour raison la phrase de statut (`Gone`, `Too Many Requests`), sans URL. (b) Le journal `ERROR` `Web Push impossible : …` ne concerne que les exceptions sorties du générateur `flush()` : clé d'abonnement indécodable, URI refusée par PSR-7 (`Unable to parse URI: <endpoint>`, qui contient l'endpoint), erreur de base au `flush` de Doctrine. (c) Une exception levée par `prepare()` interrompt **tout le lot** : un seul abonnement corrompu fait perdre les bannières restantes du même envoi. (d) Le rapport est rattaché à l'abonnement par `$report->getEndpoint()`, c'est-à-dire l'URI **normalisée** par PSR-7 (hôte en minuscules notamment) : pour un endpoint dont l'écriture change à la normalisation (hôte en majuscules), `last_success_at` n'est jamais mis à jour et un 404/410 ne supprime pas l'abonnement (journal `WARN` à la place) | EN8 précisé ; nouveaux écarts proposés EN10 (lot interrompu) et EN11 (rapport non rattaché), corrigés sans effet visible (§5) |
| C-NF23 (EN6) | **correction** | Mesuré sur l'image : `parse_url` remplace les caractères de contrôle par `_` dans chaque composant. Un `\n` (ou une tabulation, ou un octet nul) **juste après l'hôte** donne l'hôte `fcm.googleapis.com_`, refusé : le `$` permissif de l'expression d'hôte n'est **jamais** atteint. Un `\n` final **dans le chemin** est accepté (`https://fcm.googleapis.com/x\n` → vrai). Sont aussi acceptés : port `:0` (`empty(0)`), utilisateur vide ou `"0"`, informations d'utilisateur avec mot de passe (`https://:pw@fcm.googleapis.com/x`, `https://@fcm…`), hôte en majuscules, `.push.apple.com`, `a..push.apple.com`, `https://fcm.googleapis.com` sans chemin. Refusés : `:443`, `HTTPS://`, `https:///…`, hôte suivi d'un point final, `%2e` dans l'hôte, IPv6 littérale, `evil.test\@fcm…` (utilisateur `evil.test\`), `evil.test#@fcm…` et `evil.test?@fcm…` (hôte `evil.test`) | EN6 reformulé pour l'hôte ; divergences N-DV-1 à N-DV-3 (§5), toutes **plus strictes** que Symfony |
| C-NF24 (EN5) | **correction** | (a) `keys` chaîne : `$data['keys']['p256dh'] ?? ''` suit la sémantique d'`isset`, sans erreur → `''` → 400 `Clés de notification invalides.` (pas de 500). (b) En production (`kernel.debug` faux, avertissements non convertis en exceptions) : un tableau devient `"Array"` avec un avertissement journalisé → 400 pour `endpoint` et les clés, mais `device: []` est **stocké** `Array` ; `device: true` → `1` ; un nombre devient du texte (`"p256dh": -1234567890123456789` fait 20 caractères et passe l'expression). En développement, l'avertissement devient une exception → 500. (c) Corps JSON tableau (`[]`, `["a"]`) : accepté comme objet vide → 400 du champ `endpoint` ; corps scalaire ou `null` → 400 `JSON invalide.` | EN5 précisé : valeur non chaîne → message 400 existant du champ ; `device` non chaîne → `null` (N-DV-6) |
| C-NF25 | complément | `GET /api/push` : `endpointHash` est **recalculé** depuis `endpoint` à chaque lecture (`PushSubscription::hash($s->getEndpoint())`), pas lu dans la colonne | parité ; V-N3 détecte une colonne fausse |
| C-EN1 | **confirmé par lecture** | voir §2 | Paul le remonte à l'utilisateur (incident en exploitation) |
| C-EN2 | confirmé | `NotFoundHttpException()` sans message → `{"error":"Erreur"}` (`ApiExceptionListener` : `$message ?: 'Erreur'`). Atteint seulement pour une notification **avec carte** d'un autre utilisateur ; sans carte, EN1 répond 500 avant | divergence EN2 |
| C-EN3 | confirmé | `Trash::isTrashed(card)` est évalué dans `find`, **avant** le contrôle du destinataire | divergence EN3 |
| C-EN7 | confirmé | pas d'écriture conditionnelle : deux `persist` concurrents du même endpoint → violation de `uniq_push_endpoint` → 500 pour le second | divergence EN7 |

## 2. EN1 : confirmé par lecture du code

### 2.1 Chemin d'exécution
1. `POST /api/notifications/{id}/read` → `NotificationController::read(int $id)` (l. 31) ; `DELETE /api/notifications/{id}` → `NotificationController::delete(int $id)` (l. 50). Les deux appellent `$this->find(Notification::class, $id)` **avant** de comparer le destinataire.
2. `ApiController::find` (l. 55–62) : `$o = $this->em->find(Notification::class, $id)`, puis `Trash::isTrashed($o)`.
3. `Trash::isTrashed(object $o)` (l. 34–43) : `match (true)`. `Notification` n'est ni `Board`, ni `BoardList`, ni `Card`, mais `method_exists($o, 'getCard')` est vrai (`Notification::getCard(): ?Card`, l. 60) : la branche appelle `self::isTrashed($o->getCard())`.
4. Pour une notification **sans carte** (`card_id` NULL), `getCard()` renvoie `null`. Passer `null` à un paramètre `object` non nullable d'une fonction PHP lève toujours une `TypeError` (`Argument #1 ($o) must be of type object, null given`), quel que soit `strict_types`.
5. `TypeError` n'est pas une `HttpExceptionInterface` : `ApiExceptionListener` répond **500**, et en production (`kernel.debug` faux) remplace le message : `{"error":"Erreur interne du serveur."}`. En développement (`APP_DEBUG=1`), le message de la `TypeError` est renvoyé.
6. Le contrôle du destinataire n'est jamais atteint : **tout** appelant authentifié reçoit 500, y compris pour la notification sans carte d'un autre compte.

Sont touchés tous les types créés sans carte : `board_invite`, `member_joined` (`BoardController::addMember`, `InvitationClaimer::claim`, et depuis T1 de board, board-service), `member_removed` (sans tableau non plus). Les notifications `card_*` (avec carte) ne sont pas touchées. Le front étant optimiste (`notification.service.ts`, l. 66–86, `subscribe()` sans gestion d'erreur), l'utilisateur ne voit rien ; la notification redevient non lue, ou réapparaît, au rechargement.
Les sources de l'image `taskora-api:latest` locale (ID `cbe04895d6f2`) sont identiques au worktree (§1.1). La lecture ne dit pas quelle image tourne dans la pile d'exploitation : la mesure de Manuel sur pile jetable le confirme sur l'image construite.

### 2.2 Reproduction minimale (pile jetable `-p taskora-notif-t0-en1`, Symfony seul)
Données minimales :
- deux comptes `@exemple.test`, Bob (destinataire) et Carla (autre compte), créés par l'API d'inscription ;
- une ligne `notification` pour Bob **sans carte**. Soit par l'API (Alice crée un tableau puis ajoute Bob : `POST /api/boards/{boardId}/members` avec `{"email":"bob@exemple.test"}` crée un `board_invite` pour Bob), soit directement dans la base **jetable** :
  ```sql
  INSERT INTO notification (recipient_id, actor_id, type, message, is_read, created_at, board_id, card_id)
  VALUES (<id de Bob>, NULL, 'board_invite', 'Test EN1', 0, NOW(), NULL, NULL);
  ```
- pour le témoin : une notification de Bob **avec carte** (`card_assigned`, `card_id` d'une carte existante, non dans la corbeille).

Requêtes (écoute 80, jeton de Bob, corps vide) :
```http
POST /api/notifications/<idSansCarte>/read HTTP/1.1
Authorization: Bearer <JWT de Bob>
```
Attendu (bogue) : `500` `{"error":"Erreur interne du serveur."}`, et la ligne reste `is_read = 0`.
```http
DELETE /api/notifications/<idSansCarte> HTTP/1.1
Authorization: Bearer <JWT de Bob>
```
Attendu (bogue) : `500` `{"error":"Erreur interne du serveur."}`, et la ligne existe toujours.
Contrôles : (1) même `POST …/read` avec le jeton de **Carla** → 500 aussi (le crash précède le contrôle du destinataire) ; (2) témoin `POST /api/notifications/<idAvecCarte>/read` (Bob) → 200 avec `"read": true` ; (3) `POST /api/notifications/read-all` (Bob) → 200 `{"unread":0}`, qui ne passe pas par `find` et marque aussi la notification sans carte (contournement existant pour l'utilisateur).

## 3. Compte MariaDB `notification` : droits exacts (transmis à Manuel et à BackTesteur)

Ils remplacent la proposition du cadrage §4.2, en cohérence avec D-NOTIF-1 = a, D-NOTIF-3 = a, D-NOTIF-5 = a et D-NOTIF-7 = a (EN3 corrigé : la corbeille n'est jamais lue). Deux ajustements par rapport au cadrage : `UPDATE` sur `push_subscription` **sans** `endpoint` ni `endpoint_hash` (l'abonnement d'un endpoint connu ne change jamais ces deux colonnes : même hachage, donc même chaîne), et `card.board_id` en lecture pour l'invariant V-N2 de `--notification.verify` (T1), afin de ne pas retoucher l'init en T1.
Le bloc va dans `docker/mariadb/initdb.d/10-taskora-init.sh`, avec la mécanique des blocs `board` et `attachment` : mot de passe facultatif (vide = schéma et compte ni créés ni modifiés), échappé par `sql_escape`, transmis par l'environnement seulement ; droits sur `taskora` émis seulement si les 6 tables et les 14 colonnes listées existent (sinon « OK partiel »).
```sql
CREATE DATABASE IF NOT EXISTS notification CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'notification'@'%' IDENTIFIED BY '<NOTIFICATION_DB_PASSWORD>';
ALTER USER 'notification'@'%' IDENTIFIED BY '<NOTIFICATION_DB_PASSWORD>';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'notification'@'%';
-- Schéma technique (Flyway : push_delivery, scheduler_lock)
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON notification.* TO 'notification'@'%';
-- Notifications (D-NOTIF-1 = a) : création, lecture, suppression ; mise à jour de is_read seulement
GRANT SELECT, INSERT, DELETE ON taskora.notification TO 'notification'@'%';
GRANT UPDATE (is_read) ON taskora.notification TO 'notification'@'%';
-- Appareils : création (INSERT simple, jamais ON DUPLICATE KEY UPDATE : voir ci-dessous), lecture, suppression ; rattachement, clés, libellé, succès
GRANT SELECT, INSERT, DELETE ON taskora.push_subscription TO 'notification'@'%';
GRANT UPDATE (user_id, p256dh, auth, device, last_success_at) ON taskora.push_subscription TO 'notification'@'%';
-- Idempotence partagée avec Symfony (D-NOTIF-3 = a)
GRANT SELECT, INSERT ON taskora.internal_event_receipt TO 'notification'@'%';
-- Lectures croisées, colonnes utiles seulement ; jamais password ni roles
GRANT SELECT (id, title)                     ON taskora.board  TO 'notification'@'%';
GRANT SELECT (id, board_id)                  ON taskora.card   TO 'notification'@'%';
GRANT SELECT (id, email, name, avatar_color) ON taskora.`user` TO 'notification'@'%';
FLUSH PRIVILEGES;
```
- **Tables et colonnes à contrôler avant d'émettre les droits sur `taskora`** (`information_schema`) : tables `notification`, `push_subscription`, `internal_event_receipt`, `board`, `card`, `user` ; colonnes `notification.is_read`, `push_subscription.(user_id, p256dh, auth, device, last_success_at)`, `board.(id, title)`, `card.(id, board_id)`, `user.(id, email, name, avatar_color)`. Toutes existent dans les migrations de `main` (`Version20261125070204`, `…083230`, `…165023`, `Version20261128000100`), vérifié le 14/12/2026.
- **Ensemble exact attendu** (`NotificationDbPrivilegesIT`, égalité stricte des listes, source `information_schema`) :
  - `USER_PRIVILEGES` : `USAGE` seul ;
  - `SCHEMA_PRIVILEGES` : sur `notification`, `SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES` (8 lignes) ; aucune sur `taskora` ;
  - `TABLE_PRIVILEGES` (8 lignes) : `taskora.notification` → `SELECT, INSERT, DELETE` ; `taskora.push_subscription` → `SELECT, INSERT, DELETE` ; `taskora.internal_event_receipt` → `SELECT, INSERT` ;
  - `COLUMN_PRIVILEGES` (14 lignes) : `notification` → `UPDATE (is_read)` ; `push_subscription` → `UPDATE (user_id, p256dh, auth, device, last_success_at)` ; `board` → `SELECT (id, title)` ; `card` → `SELECT (id, board_id)` ; `user` → `SELECT (id, email, name, avatar_color)`.
- **Refus à prouver** (code MariaDB attendu) :
  - `UPDATE taskora.notification SET message = …`, `SET recipient_id = …`, `SET created_at = …` (1143) ;
  - `UPDATE taskora.push_subscription SET kind = …`, `SET created_at = …`, `SET endpoint = …`, `SET endpoint_hash = …` (1143) ;
  - `UPDATE taskora.internal_event_receipt …`, `DELETE FROM taskora.internal_event_receipt …` (1142) ;
  - `SELECT password FROM taskora.user`, `SELECT roles FROM taskora.user` (1143) ; `SELECT deleted_at FROM taskora.card`, `SELECT list_id FROM taskora.card` (1143) ; `SELECT deleted_at FROM taskora.board`, `SELECT description FROM taskora.board` (1143) ;
  - toute requête sur `board_member`, `board_list`, `comment`, `attachment`, `activity`, `invitation` (1142) ; `INSERT INTO taskora.board …`, `UPDATE taskora.card …`, `DELETE FROM taskora.user …` (1142) ;
  - DDL sur `taskora` : `CREATE TABLE taskora.x …`, `ALTER TABLE taskora.notification ADD …`, `CREATE INDEX … ON taskora.notification …`, `DROP TABLE taskora.notification`, `TRUNCATE taskora.notification` (1142) ; `CREATE DATABASE x` (1044) ;
  - `DROP TABLE notification.push_delivery` (1142 : pas de `DROP`, Flyway avec `clean-disabled` n'en a pas besoin).
- **Effets à prouver** (sans droit sur les tables parentes) :
  - `INSERT INTO taskora.notification (recipient_id, actor_id, type, message, is_read, created_at, board_id, card_id)` réussit (clés étrangères vérifiées sans droit sur `user`, `board`, `card`) ;
  - `UPDATE taskora.notification SET is_read = 1 WHERE recipient_id = ?` réussit ;
  - appareil (EN7, N-ADR-2) : `INSERT INTO taskora.push_subscription (…) VALUES (…)` réussit ; un second `INSERT` du même `endpoint_hash` échoue en 1062 **sans annuler la transaction** ; dans la même transaction, `UPDATE taskora.push_subscription SET user_id = ?, p256dh = ?, auth = ?, device = ? WHERE endpoint_hash = ?` touche 1 ligne ; après validation, une seule ligne, `kind`, `endpoint`, `created_at` et `id` inchangés ; `UPDATE … SET last_success_at = ? WHERE id = ?` réussit ;
  - **constat épinglé** : `INSERT … ON DUPLICATE KEY UPDATE` sur `taskora.push_subscription` est refusé en 1143 (MariaDB 11.8.9 exige `UPDATE` sur les colonnes insérées, ici `kind`, même sans collision). Le code ne l'emploie donc jamais (N-ADR-2).
- **Arbitrage du 14/12/2026 (upsert, EN7)** : mesure de BackTesteur ci-dessus. Deux options : (a) `UPDATE` au niveau de la table, qui rendrait l'ODKU possible mais donnerait `kind`, `endpoint`, `endpoint_hash` et `created_at` en écriture ; (b) écriture en deux temps avec les droits par colonne inchangés. **Retenu : (b)**, droits **inchangés** (aucune modification de l'init de Manuel ni de l'ensemble exact attendu). Raison : moindre privilège (l'empreinte et l'endpoint d'un abonnement ne doivent jamais être réécrits, ce qui garantit que `endpoint_hash = sha256(endpoint)` reste vrai sans contrôle applicatif) ; le coût est une requête de plus au pire cas et un rejeu borné, déjà prévu pour 1213/1020 (B-ADR-4 point 4). Séquence exacte et preuve de concurrence : N-ADR-2 point 2 (abonnement).
  - `INSERT INTO taskora.internal_event_receipt (event_id, type, received_at)` réussit, un second avec le même `event_id` échoue en 1062 ;
  - **cascades**, faites par un autre compte (root ou `board`) : suppression d'un `board` ou d'une `card` → notifications liées supprimées ; suppression d'un `user` → ses notifications et ses abonnements supprimés, `actor_id` des autres mis à NULL.
- Mot de passe : `NOTIFICATION_DB_PASSWORD` (jamais affiché) ; valeur factice dans `.env.example`.

## 4. Oracle PHP de T0 : liste fermée des fonctions et des entrées

Ordre de travail T0, §2 point 4. **BackTesteur écrit le script ; il n'ajoute ni ne retire de fonction sans l'accord écrit de BackAli.** Il peut **ajouter** des entrées, jamais en retirer. Méthode : celle d'attachment ([attachment-migration.md](attachment-migration.md) §12.1).

### 4.1 Exécution
- Emplacement : `services/notification-service/src/test/resources/php-oracle/` : `generate.sh`, `t0-oracle.php`, `t0-cases.json` (entrées), sorties `t0-<fonction>.json` versionnées.
- Conteneur jetable de l'image `taskora-api:latest`, **seulement lue** : `docker run --rm --network none --read-only --tmpfs /tmp:size=64m --cap-drop ALL --security-opt no-new-privileges --entrypoint php -v <php-oracle>:/oracle:ro -v <sortie>:/out` ; **ni `-e` ni `--env-file`**, ni base, ni volume de la pile ; `--user 65534:65534` si les sources sont lisibles (sinon retirer l'option et le justifier). Sous le verrou Docker partagé.
- **Garde des sources** avant génération : sha256 dans l'image comparé à `backend/` du worktree pour `src/Service/Notifier.php`, `src/Service/PushSender.php`, `src/Controller/PushController.php`, `src/Controller/NotificationController.php`, `src/Controller/InternalNotificationController.php`, `src/Service/Presenter.php`, `src/Controller/ApiController.php`, `src/Entity/Notification.php`, `src/Entity/PushSubscription.php`, `src/Entity/User.php`, `src/Entity/Board.php`, `src/Entity/Card.php`, `composer.lock`. Un écart arrête le script (code 1) ; dans ce cas, construire `taskora-notif-t0-oracle-api:local` depuis `backend/` du worktree (`docker build`, sous le verrou, jamais `compose up`) et relancer avec `ORACLE_IMAGE`. Le script vérifie aussi `date_default_timezone_get() === 'Europe/Paris'` (sinon code 1).
- **En-tête de chaque JSON** : générateur, ID de l'image, `PHP_VERSION`, `OPENSSL_VERSION_TEXT`, versions de `minishlink/web-push`, `spomky-labs/base64url`, `web-token/jwt-library`, `guzzlehttp/guzzle`, `guzzlehttp/psr7`, `doctrine/dbal` lues dans `composer.lock`, `date_default_timezone_get()`, et les sha256 des sources gardées. La CI ne relance **jamais** PHP ; le job `notification-compat` recalcule seulement les sha256 (garde de dérive).
- **Vrai code seulement** : chaque fonction est **exécutée** depuis `/app/src` et `/app/vendor` (autoload de Composer). Méthodes privées ou protégées appelées par réflexion ; entités créées par `ReflectionClass::newInstanceWithoutConstructor` et remplies par réflexion ; dates lues par `Doctrine\DBAL\Types\DateTimeImmutableType::convertToPHPValue` (chemin réel de Doctrine). Une instruction non isolable est **extraite du fichier source de l'image** par `token_get_all` (bornes citées dans le script) puis évaluée avec les variables liées. **Aucune règle recopiée à la main.** Si une extraction échoue, BackTesteur s'arrête et le signale à BackAli.
- Avertissements PHP enregistrés (`set_error_handler`) **sans** être convertis en exceptions : c'est le comportement de production (`kernel.debug` faux). Exceptions capturées : `{"exception": "<classe>", "message": "<message>"}`.
- Entrées et sorties non UTF-8 ou binaires : base64 (`{"b64": "…"}`).
- **Aucune clé réelle** : les paires VAPID et « navigateur » d'O6 sont générées dans le conteneur à chaque génération, versionnées dans `t0-webpush.json` sous des noms explicites (`syntheticVapidPrivateKey`, `syntheticBrowserPrivateKey`) avec la mention « clé de test générée par l'oracle, sans usage ». Aucun appel réseau : `--network none`, et O6 n'appelle jamais `flush()`.

### 4.2 Fonctions (liste fermée)
| Réf. | Fonction (code réel) | Entrées | Sortie enregistrée | Test Java (SC) |
|---|---|---|---|---|
| O1 | `PushSender::isAllowedEndpoint(string)` ; et, pour la même entrée, `parse_url($e)` brut (composants `scheme`, `user`, `pass`, `host`, `port`, `path`, `query`, `fragment`, ou `false`) | jeu **E** | booléen ; composants | `EndpointAllowlistOracleTest` (012) ; `PhpParseUrlOracleTest` (012) |
| O2 | Règles d'entrée de `PushController::subscribe` : `ApiController::body($request)` (réflexion, `Request::create` avec le corps brut), puis les instructions de `subscribe` de `$endpoint = (string)` à `$device = mb_substr(…) ?: null;` inclus (extraction), évaluées avec `$data` ; plus `PushController::unsubscribe` et `test` réduits à l'extraction de l'endpoint (`(string) ($this->body($request)['endpoint'] ?? '')`) | jeu **K** (corps bruts) | `{endpoint, p256dh, auth, device}` retenus, ou `{exception, message}` ; avertissements | `SubscriptionRulesOracleTest` (015) |
| O3 | `Notifier::notify` avec un `EntityManager` bouchon (enregistre les `persist`) et un **vrai** `PushSender` construit par réflexion avec des clés factices non vides (aucun envoi) ; file lue par réflexion (`$queue`), puis chaque charge utile encodée par l'expression `json_encode($item['payload'], …)` **extraite** de `PushSender::flush` ; notification de test : tableau littéral **extrait** de `PushController::test` (`['title' => 'Taskora', …]`), encodé par l'expression `json_encode($payload, …)` **extraite** de `PushSender::sendNow` | jeu **P** | octets JSON exacts (base64 et texte) ; notifications persistées `{recipient, actor, type, message, board, card}` | `PushPayloadOracleTest` (011) |
| O4 | `Presenter::notification(Notification)` (Presenter réel, dépendances bouchonnées si nécessaire), sorti par `(new JsonResponse($data))->getContent()` | jeu **R** | JSON | `NotificationViewOracleTest` (010) |
| O5 | `PushSubscription::hash(string)` | endpoints du jeu **E** (bruts, y compris non UTF-8) | hexadécimal | `EndpointHashOracleTest` (012) |
| O6 | `minishlink/web-push` tel que configuré par `PushSender` : `PushSender::client()` appelé par réflexion sur un `PushSender` construit avec une paire VAPID **générée dans le conteneur** (`VAPID::createVapidKeys()`) et le sujet du cas ; `queueNotification(new Subscription(<endpoint>, <p256dh>, <auth>, 'aes128gcm'), <payload>)` ; puis la méthode protégée `prepare()` appelée par réflexion sur les notifications en file (requêtes PSR-7 construites, **jamais envoyées**). Le script **déchiffre** chaque corps avec la clé privée du navigateur simulé (`openssl_pkey_derive`, HKDF et AES-128-GCM écrits dans le script, RFC 8291) et vérifie la signature du JWT avec la clé publique VAPID | jeu **W** | en-têtes (`Authorization`, `TTL`, `Urgency`, `Content-Encoding`, `Content-Type`, `Content-Length`, absence de `Topic` et `Crypto-Key`) ; en-tête et revendications du JWT décodés, `exp − time()` au moment de l'appel, signature valide ; corps (base64) ; sel, `rs`, `idlen`, clé éphémère ; texte clair déchiffré (base64), longueur du remplissage, octet délimiteur ; exceptions | `WebPushOracleInteropTest` (013) |

### 4.3 Jeux d'entrées
- **E (endpoints, au moins 100)** : le corpus de SC-PUSH-002 ; un endpoint valide par famille (FCM `/fcm/send/…` et `/wp/…`, `android.googleapis.com`, `updates.push.services.mozilla.com/wpush/v2/…`, `push.services.mozilla.com`, `web.push.apple.com/…`, `wns2-par02p.notify.windows.com/w/?token=…`) ; hôtes en majuscules et casse mixte ; `HTTPS://` ; `https:fcm.googleapis.com/x`, `https:/fcm.googleapis.com/x`, `https:///fcm.googleapis.com/x`, `//fcm.googleapis.com/x` ; ports `:0`, `:00`, `:443`, `:00443`, `:` vide, `:65536`, `:x` ; utilisateur et mot de passe (`@`, `:@`, `0@`, `:pw@`, `u:p@`, `evil.test\@`, `evil.test#@`, `evil.test?@`, deux `@`) ; `.push.apple.com` sans préfixe, `a..push.apple.com`, `-.push.apple.com`, `_x.push.apple.com` ; `a.b.notify.windows.com`, `x.notify.windows.com.evil.test`, `notify.windows.com` seul ; `fcm.googleapis.com.evil.test`, `evil-fcm.googleapis.com`, `xfcm.googleapis.com`, `fcm.googleapis.com.` (point final) ; IPv4 et IPv6 littérales (`[::1]`, `[::ffff:127.0.0.1]`, `127.0.0.1`, `169.254.169.254`) ; IDN brut UTF-8 (`fcm.googleapís.com`) et punycode (`xn--…notify.windows.com`) ; `%2e` et `%2E` dans l'hôte, `%0A` dans le chemin ; `\n`, `\r\n`, `\t`, espace et octet nul **après l'hôte**, **dans le chemin** et **en fin de chaîne** ; caractère DEL ; `#fragment`, `?requête` sans chemin ; `https://fcm.googleapis.com` sans chemin et avec `/` seul ; octets non UTF-8 dans le chemin ; longueurs de 1 999, 2 000 et 2 001 octets, et chaînes de caractères de 2 et 3 octets placées de part et d'autre de la borne de 2 000 octets.
- **K (corps de `POST /api/push/subscriptions`, au moins 60)** : corps vide, `{}`, `[]`, `["a"]`, `null`, `1`, `"x"`, JSON invalide ; `endpoint` absent, `null`, `""`, nombre, booléen, tableau, objet, 2 000 et 2 001 octets ; `keys` absent, `null`, chaîne, tableau, liste, objet sans `p256dh` ; `p256dh` de 19, 20, 200, 201 caractères, avec `+/`, avec `=` au milieu et à la fin, avec `\n` final, avec espace, nombre (dont `-1234567890123456789`), booléen, tableau ; `auth` de 7, 8, 100, 101, avec `\n` final, nombre ; `device` absent, `null`, `""`, `"0"`, `" 0 "`, espaces seuls, `\t` et `\n` autour, 120 et 121 points de code, emoji en 120ᵉ et 121ᵉ position, caractère combinant à la coupe, espace insécable (U+00A0, non rogné par `trim`), nombre `0`, `0.0`, `true`, `false`, tableau, objet.
- **P (charges utiles, au moins 30)** : chacun des 7 types ; avec tableau et carte, tableau seul, carte sans tableau, sans tableau ni carte ; titres de tableau avec `/`, `"`, `\`, `é`, emoji, U+2028, U+2029, `<`, `&`, `'`, 160 caractères de 3 octets ; messages avec les mêmes caractères, de 500 caractères de 1, 3 et 4 octets ; destinataires avec doublons, avec l'acteur, acteur `null`, destinataire `null` ; identifiants 1 et 2 147 483 647 ; la notification de test.
- **R (lignes pour `Presenter::notification`, au moins 25)** : chaque type ; sans tableau ; sans carte ; tableau et carte ; acteur supprimé (`null`) ; nom et adresse de l'acteur avec `é`, `/`, `"`, `<`, `&`, `'`, emoji ; titre de tableau avec les mêmes caractères ; `is_read` 0 et 1 ; `created_at` = `2026-03-29 02:00:00`, `02:30:00`, `02:59:59` (heure inexistante), `2026-10-25 01:59:59`, `02:00:00`, `02:30:00`, `02:59:59`, `03:00:00` (heure ambiguë), `2026-12-31 23:59:59`, `2026-07-01 12:00:00`, `2027-01-01 00:00:00`.
- **W (Web Push, au moins 15)** : endpoints FCM, Mozilla, Apple, Windows, hôte en majuscules, sans chemin ; sujet `mailto:admin@example.com` (repli de `?:` : sujet vide), `mailto:` explicite, `https://exemple.test/contact` ; charges utiles du jeu **P** (dont la notification de test) et charges de 1, 2 818, 2 819, 2 820, 2 821, 4 078 et 4 079 octets (cette dernière doit lever l'exception de taille) ; clés `p256dh`/`auth` invalides (longueur, base64 invalide, point non compressé `0x02…`) pour enregistrer l'exception.

### 4.4 Attentes de T0
- 0 écart sur O1 hors divergences N-DV-1 à N-DV-3 (toutes de la forme « PHP accepte, Java refuse ») ; **aucune** entrée acceptée par Java et refusée par PHP.
- 0 écart sur O2 hors EN5, EN6 et N-DV-6 ; 0 écart d'octets sur O3 ; 0 écart d'arbre JSON sur O4 (et 0 écart d'octets sur les chaînes) ; 0 écart sur O5.
- O6 : le déchiffreur Java retrouve exactement le texte clair de PHP (charge utile, délimiteur `0x02`, remplissage nul jusqu'à 2 820 octets) ; le JWT de PHP se vérifie avec la clé publique synthétique ; les en-têtes produits par Java ont la même forme (mêmes noms, mêmes valeurs hors JWT, sel et clé éphémère).
- Une entrée ajoutée qui révèle un écart non prévu est **signalée** à BackAli, jamais retirée.

## 5. Divergences voulues (liste tenue dans les tests, relue par Paul)
Les tests miroir et les tests d'oracle portent une constante par famille (`INTENTIONAL_DIVERGENCES`), chaque entrée citant sa référence.

| Réf. | Symfony | notification-service | Base | Tranche |
|---|---|---|---|---|
| EN1 | notification sans carte → 500 au marquage et à la suppression | 200 / 204 pour toute notification à soi | D-NOTIF-7 = a | T1 |
| EN2 | notification d'un autre → 404 `Erreur` | 404 `Ressource introuvable.` (même corps, mêmes en-têtes que l'inexistante) | D-NOTIF-7 = a | T1 |
| EN3 | carte dans la corbeille → 404 `Cet élément est dans la corbeille.`, avant le contrôle du destinataire | corbeille jamais lue | D-NOTIF-7 = a | T1 |
| EN4 | id non numérique → 404 `The value for the "id" route parameter is invalid.` (C-NF13) | 404 `Ressource introuvable.` pour tout id non entier positif | D-NOTIF-7 = a | T1 |
| EN5 | valeur non chaîne de `endpoint`, `keys.*` convertie par `(string)` (C-NF24) | message 400 existant du champ | D-NOTIF-7 = a | T2 |
| EN6 | `\n` final accepté dans `p256dh`, `auth` (et dans le chemin de l'endpoint) | ancrage strict `\z` ; endpoint avec caractère de contrôle refusé (N-DV-2) | D-NOTIF-7 = a | T0 (règles), T2 |
| EN7 | abonnement concurrent → 500 | `UPDATE` par empreinte, sinon `INSERT`, 1062 → `UPDATE` (N-ADR-2, sans `ON DUPLICATE KEY UPDATE`, §3) : 201 pour tous, une ligne, même id | D-NOTIF-7 = a | T2 |
| EN8 | journal avec l'URL complète de l'endpoint | code HTTP, hôte, id de l'abonnement | R-N9 | T0 (adaptateur) |
| U13 | corps JSON tableau accepté comme objet vide | 400 `JSON invalide.` | D-NOTIF-7 = a | T1, T2 |
| EN9 (proposé) | `eventId` suivi de `\n` → 500 | 400 `Le champ "eventId" est invalide.` | famille EN6, **à confirmer par Paul** | T0 (règles), T3 |
| EN10 (proposé) | un abonnement corrompu interrompt tout le lot d'envoi | chaque abonnement est envoyé indépendamment ; l'abonnement invalide est journalisé (id seul) | robustesse, sans effet visible ; **à confirmer par Paul** | T0 (adaptateur), T3 |
| EN11 (proposé) | rapport non rattaché quand l'URI normalisée diffère (C-NF22 d) | rapport rattaché par l'id de l'abonnement | idem | T0 (adaptateur), T2 |
| N-DV-1 | port `:0` ou vide, informations d'utilisateur vides, `"0"` ou avec mot de passe acceptés | toute autorité contenant `@` ou un port explicite est refusée | anti-SSRF, plus strict ; aucun navigateur ne produit ces formes | T0 |
| N-DV-2 | caractères de contrôle, espace, DEL, non-ASCII dans le chemin acceptés | endpoint refusé s'il n'est pas une URI RFC 3986 ASCII sans caractère de contrôle ni espace | idem (l'endpoint doit pouvoir être envoyé tel quel) | T0 |
| N-DV-3 | toute entrée où l'hôte vu par `parse_url` diffère de celui qu'utilise le client HTTP | refusée (aucun écart d'analyseur) | N-ADR-5 | T0 |
| N-DV-4 | clés VAPID en base64 standard (`+/=`) acceptées ; paire non contrôlée ; préfixe `0x04` non contrôlé | refus de démarrer (SC-NOTIF-016) ; la clé produite par `app:push:keys` (base64url sans remplissage) est acceptée telle quelle | N-ADR-7 ; la clé exposée reste la chaîne configurée | T0 |
| N-DV-5 | `VAPID_SUBJECT` non contrôlé | `mailto:` ou `https://` en ASCII imprimable, sinon refus de démarrer ; vide → `mailto:admin@example.com` | SC-NOTIF-016 | T0 |
| N-DV-6 | `device` non chaîne stocké (`Array`, `1`, nombre en texte) | `null` | famille EN5, sans nouveau message ; **à confirmer par Paul** | T2 |
| N-DV-7 | envoi sans nouvel essai, file en mémoire | file `notification.push_delivery`, nouveaux essais (N-ADR-6) | D-NOTIF-5 = a | T3 |
| N-DV-8 | ordre `created_at DESC` seul (notifications, appareils) | `created_at DESC, id DESC` | R-N8 | T1, T2 |
| N-DV-9 (proposé) | `POST /api/push/test` sans VAPID configuré : `new WebPush` lève hors du `try` → 500 (C-NF19) | aucun appel, 400 `Le service de notification du navigateur a refusé le message.` | **à confirmer par Paul** | T2 |
| N-DV-10 (proposé) | chemin inconnu sous `/api/notifications` ou `/api/push` → 404 `No route found for "<méthode> <URL absolue>"` ; id hors entier → 404 `The value for the "id" route parameter is invalid.` | 404 avec le message de l'opération : `Ressource introuvable.`, ou `Appareil introuvable.` pour `/api/push/devices/{id}` | famille E12, **à confirmer par Paul** | T1, T2 |

## 6. Points ouverts transmis à Paul
1. Confirmer EN9, EN10, EN11, N-DV-6, N-DV-9 et N-DV-10 comme divergences de la famille D-NOTIF-7 = a (proposition de BackAli : oui, toutes invisibles pour le front).
2. B-ADR-11 et `LegacyClockTest#ambiguousOctoberHour` de board contredisent PHP sur l'heure ambiguë (C-NF17) : à traiter côté board (hors T0 de notification).
3. EN4 : reformuler le cadrage (404 avec message anglais, pas 500).
4. EN5, EN6 : reformuler selon C-NF24 et C-NF23.
5. NF18, NF22 : reformuler selon C-NF18 et C-NF22 (PSR-18, envoi séquentiel, journaux).
6. Avis d'infrastructure de Manuel (§5 de l'ordre de travail) : non encore recueilli ; les valeurs par défaut sont dans N-ADR-7 et dans la demande CI (NT3).
